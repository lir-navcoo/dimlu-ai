/**
 * #43 服务端 CSV 导出（P4-SPEC-CONSOLE §4.3，AC-CN-07/AC-CN-18）：
 * GET /apps/{appId}/data/{modelId}/export?filter&sort —— 200 流式 text/csv 下载。
 * 响应非信封（text/csv），走独立 fetch：Bearer 注入、超时 60s（流式下载余量 > 服务端 8s 预算）。
 * 前端零转义（CSV 正确性服务端单一权威）；下载完成后核对
 * X-Dimlu-Export-Total 与实际 CSV 行数，不一致提示重试——把「流式无原子性」变成可检测。
 */
import { defaultApiClient, ApiClientError } from '../../api/client';
import type { ApiErrorCode } from '../../api/client';
import type { ExportOutcome } from '../types';
import { exportDateStamp } from '../shared/format';

const EXPORT_TIMEOUT_MS = 60_000;

interface ExportFailure {
  code: ApiErrorCode | 'INTERNAL_ERROR';
  httpStatus: number;
  message: string;
  limit: number | null;
  total: number | null;
  issues: { path: string; code: string; message: string }[];
}

/** RFC 4180 感知的 CSV 行计数：引号内的换行不算新行。 */
export function countCsvRows(text: string): number {
  let rows = 0;
  let inQuotes = false;
  let sawAnyChar = false;
  for (let index = 0; index < text.length; index++) {
    const char = text[index];
    sawAnyChar = true;
    if (char === '"') {
      if (inQuotes && text[index + 1] === '"') index++; // 转义引号
      else inQuotes = !inQuotes;
    } else if (char === '\n' && !inQuotes) {
      rows += 1;
      sawAnyChar = false;
    }
  }
  if (sawAnyChar) rows += 1;
  return Math.max(0, rows - 1); // 减去表头
}

/** 解析 Content-Disposition 里的 filename（带引号或不带）；缺失回退 <modelId>-<yyyymmdd>.csv。 */
function filenameFromDisposition(header: string | null, modelId: string): string {
  if (header) {
    const match = header.match(/filename="?([^";]+)"?/);
    if (match) return match[1];
  }
  return `${modelId}-${exportDateStamp()}.csv`;
}

function envelopeNumber(data: unknown, key: string): number | null {
  if (!!data && typeof data === 'object' && !Array.isArray(data)) {
    const value = (data as Record<string, unknown>)[key];
    if (typeof value === 'number' && Number.isFinite(value)) return value;
  }
  return null;
}

/**
 * 执行导出下载。成功返回 {filename, declaredTotal, rowCount, verified}；
 * 失败抛 ExportError（code/limit/total 供 UI 分类文案：422 EXPORT_LIMIT_EXCEEDED、
 * 400 VALIDATION_FAILED、404、422 DATA_QUERY_INVALID）。
 */
export async function exportModelCsv(
  appId: string,
  modelId: string,
  filters: string[],
  sort: string | undefined,
): Promise<ExportOutcome> {
  const query = new URLSearchParams();
  for (const filter of filters) query.append('filter', filter);
  if (sort) query.set('sort', sort);
  try {
    // F-05：走统一 client 原始响应入口，复用 Bearer 注入 / 401 单飞刷新重放 /
    // 403 统一兜底 / 超时与 requestId 契约（不再单飞裸 fetch）。
    const response = await defaultApiClient.requestRaw(
      `/apps/${encodeURIComponent(appId)}/data/${encodeURIComponent(modelId)}/export?${query.toString()}`,
      { timeoutMs: EXPORT_TIMEOUT_MS, headers: { Accept: 'text/csv, */*' } },
    );
    const csv = await response.text();
    const declaredTotalHeader = response.headers?.get?.('X-Dimlu-Export-Total');
    const declaredTotal =
      declaredTotalHeader !== null && declaredTotalHeader !== '' && Number.isFinite(Number(declaredTotalHeader))
        ? Number(declaredTotalHeader)
        : null;
    const rowCount = countCsvRows(csv);
    // AC-CN-07 + F-05：仅在声明头存在且与实际行数一致时才判定 verified；
    // 头缺失/被代理剥离一律 fail-closed，不伪装成功。
    const verified = declaredTotal !== null && declaredTotal === rowCount;
    const blob = new Blob([`\uFEFF${csv}`], { type: 'text/csv;charset=utf-8' });
    const filename = filenameFromDisposition(
      response.headers?.get?.('Content-Disposition') ?? null,
      modelId,
    );
    // jsdom 等测试环境无 createObjectURL：核对逻辑照常执行，仅跳过真实下载。
    if (typeof URL.createObjectURL === 'function') {
      const url = URL.createObjectURL(blob);
      const anchor = document.createElement('a');
      anchor.href = url;
      anchor.download = filename;
      document.body.appendChild(anchor);
      anchor.click();
      anchor.remove();
      setTimeout(() => URL.revokeObjectURL(url), 10_000);
    }
    return { filename, declaredTotal, rowCount, verified };
  } catch (error) {
    if (error instanceof ExportError) throw error;
    if (error instanceof ApiClientError) {
      const details = error.details;
      const data = !!details && typeof details === 'object' && !Array.isArray(details)
        ? (details as Record<string, unknown>)
        : {};
      const rawIssues = Array.isArray(data['issues']) ? (data['issues'] as ExportFailure['issues']) : [];
      throw new ExportError({
        code: error.code,
        httpStatus: error.httpStatus,
        message: error.kind === 'timeout'
          ? '导出超时（60s），未完成下载；请缩小筛选范围后重试。'
          : error.message,
        limit: envelopeNumber(data, 'limit'),
        total: envelopeNumber(data, 'total'),
        issues: rawIssues,
      });
    }
    throw new ExportError({
      code: 'INTERNAL_ERROR',
      httpStatus: 0,
      message: error instanceof Error ? error.message : '网络请求失败',
      limit: null,
      total: null,
      issues: [],
    });
  }
}

export class ExportError extends Error {
  readonly code: ApiErrorCode | 'INTERNAL_ERROR';
  readonly httpStatus: number;
  readonly limit: number | null;
  readonly total: number | null;
  readonly issues: { path: string; code: string; message: string }[];
  constructor(failure: ExportFailure) {
    super(failure.message);
    this.name = 'ExportError';
    this.code = failure.code;
    this.httpStatus = failure.httpStatus;
    this.limit = failure.limit;
    this.total = failure.total;
    this.issues = failure.issues;
  }
}

/** 供未捕获分支归一的 ApiClientError 桥（保留给调用方做类型收窄）。 */
export const isExportError = (error: unknown): error is ExportError => error instanceof ExportError;
export const isApiClientError = (error: unknown): error is ApiClientError =>
  error instanceof ApiClientError;
