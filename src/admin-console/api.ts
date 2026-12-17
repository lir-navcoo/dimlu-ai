/**
 * C6 数据后台 API 调用封装（P4-SPEC-CONSOLE §7.1/§7.4）：全部走 ApiClient 既有层
 * （统一信封 {code,data,message}、401 单飞刷新、403 统一兜底、超时 E11），
 * 组件内零散落 fetch。唯一例外 = #43 导出（text/csv 非信封），收敛在 exportCsv.ts。
 * 无本地数据缓存（C2 §7 纪律延伸）：每次进页重新拉取，无跨会话持久化 state。
 */
import { defaultApiClient, ApiClientError, versionFromETag } from '../api/client';
import type { ApiResult } from '../api/client';
import type {
  ConnectionTestResult,
  ConnectionView,
  DataRowView,
  FlowRunDetail,
  FlowRunProjection,
  MemberView,
  PageResult,
  QueryResultView,
} from './types';

const DEFAULT_LIMIT = 20;

function paged(path: string, page: number, limit: number, extraQuery = '') {
  const sep = path.includes('?') ? '&' : '?';
  return defaultApiClient.request<PageResult<never>>(
    `${path}${sep}page=${page}&limit=${limit}${extraQuery}`,
  );
}

/** 统一从 422/400 的 details 里取 issues（data={issues:[...]}）；形状不合法返回空。 */
export function issuesOf(error: unknown): { path: string; code: string; message: string }[] {
  if (!(error instanceof ApiClientError)) return [];
  const data = error.details;
  if (!!data && typeof data === 'object' && !Array.isArray(data)) {
    const issues = (data as Record<string, unknown>)['issues'];
    if (Array.isArray(issues)) return issues as { path: string; code: string; message: string }[];
  }
  return [];
}

// ---- 成员管理 #35–37（user:manage，租户级 admin；403 由 ForbiddenNotice 兜底）----

export function listMembers(appId: string, page = 1, limit = DEFAULT_LIMIT) {
  return paged(`/apps/${appId}/members`, page, limit) as Promise<ApiResult<PageResult<MemberView>>>;
}

export function upsertMember(appId: string, userId: string, role: string) {
  return defaultApiClient.request<MemberView>(`/apps/${appId}/members/${encodeURIComponent(userId)}`, {
    method: 'PUT',
    body: { role },
  });
}

export function removeMember(appId: string, userId: string) {
  return defaultApiClient.request<{ userId: string }>(
    `/apps/${appId}/members/${encodeURIComponent(userId)}`,
    { method: 'DELETE' },
  );
}

// ---- 连接管理 #38–42（connection:read 三值 / connection:manage admin）----

export function listConnections(appId: string, page = 1, limit = DEFAULT_LIMIT) {
  return paged(`/apps/${appId}/connections`, page, limit) as Promise<
    ApiResult<PageResult<ConnectionView>>
  >;
}

export function createConnection(
  appId: string,
  input: { name: string; kind: string; endpoint: string; credentialEnv?: string; credential?: string },
) {
  return defaultApiClient.request<ConnectionView>(`/apps/${appId}/connections`, {
    method: 'POST',
    body: input,
  });
}

export function patchConnection(
  appId: string,
  connectionId: string,
  input: { name?: string; kind?: string; endpoint?: string; credentialEnv?: string; credential?: string },
) {
  return defaultApiClient.request<ConnectionView>(
    `/apps/${appId}/connections/${encodeURIComponent(connectionId)}`,
    { method: 'PATCH', body: input },
  );
}

export function deleteConnection(appId: string, connectionId: string) {
  return defaultApiClient.request<{ id: string }>(
    `/apps/${appId}/connections/${encodeURIComponent(connectionId)}`,
    { method: 'DELETE' },
  );
}

/** #42 只测已存连接（请求体必须为空，内联探测 422）；reason 只含分类不含 host/凭据。 */
export function testConnection(appId: string, connectionId: string) {
  return defaultApiClient.request<ConnectionTestResult>(
    `/apps/${appId}/connections/${encodeURIComponent(connectionId)}/test`,
    { method: 'POST' },
  );
}

// ---- 数据行 #22–26（data:read / data:write）----

export function listRows(
  appId: string,
  modelId: string,
  input: { page?: number; limit?: number; filters?: string[]; sort?: string },
) {
  const query = new URLSearchParams();
  query.set('page', String(input.page ?? 1));
  query.set('limit', String(input.limit ?? DEFAULT_LIMIT));
  for (const filter of input.filters ?? []) query.append('filter', filter);
  if (input.sort) query.set('sort', input.sort);
  return defaultApiClient.request<PageResult<DataRowView>>(
    `/apps/${appId}/data/${encodeURIComponent(modelId)}?${query.toString()}`,
  );
}

export function getRow(appId: string, modelId: string, rowId: string) {
  return defaultApiClient.request<DataRowView>(
    `/apps/${appId}/data/${encodeURIComponent(modelId)}/${encodeURIComponent(rowId)}`,
  );
}

export function createRow(appId: string, modelId: string, data: Record<string, unknown>) {
  return defaultApiClient.request<{ id: string; version: number; createdAt: string }>(
    `/apps/${appId}/data/${encodeURIComponent(modelId)}`,
    { method: 'POST', body: { data } },
  );
}

export interface RowPatchResult {
  id: string;
  version: number;
  updatedAt: string;
}

/** #25 If-Match CAS：version 来自 #24 ETag；409 REVISION_CONFLICT data={currentVersion}。 */
export async function patchRow(
  appId: string,
  modelId: string,
  rowId: string,
  version: number,
  data: Record<string, unknown>,
): Promise<{ result: ApiResult<RowPatchResult>; etag: string | null }> {
  const result = await defaultApiClient.request<RowPatchResult>(
    `/apps/${appId}/data/${encodeURIComponent(modelId)}/${encodeURIComponent(rowId)}`,
    { method: 'PATCH', body: { data }, headers: { 'If-Match': `v${version}` } },
  );
  return { result, etag: result.etag };
}

/** 409 data.currentVersion → number；形状不合法返回 null（不猜）。 */
export function currentVersionOf(error: unknown): number | null {
  if (!(error instanceof ApiClientError) || error.code !== 'REVISION_CONFLICT') return null;
  const data = error.details;
  if (!!data && typeof data === 'object' && !Array.isArray(data)) {
    const version = (data as Record<string, unknown>)['currentVersion'];
    if (typeof version === 'number' && Number.isFinite(version)) return version;
  }
  return null;
}

export function deleteRow(appId: string, modelId: string, rowId: string) {
  return defaultApiClient.request<{ id: string }>(
    `/apps/${appId}/data/${encodeURIComponent(modelId)}/${encodeURIComponent(rowId)}`,
    { method: 'DELETE' },
  );
}

// ---- 统一查询 #27（data:read 三值）----

export function executeQuery(
  appId: string,
  transportId: string,
  input: Record<string, unknown>,
) {
  return defaultApiClient.request<QueryResultView>(`/apps/${appId}/data/query`, {
    method: 'POST',
    body: { transportId, input },
    timeoutMs: 8000, // #27 预算 5s（服务端）+ 网络余量
  });
}

// ---- 流程运行历史 #29/#30 + 手动触发 #28 ----

export function listFlowRuns(
  appId: string,
  input: { page?: number; limit?: number; flowId?: string; status?: string },
) {
  const query = new URLSearchParams();
  query.set('page', String(input.page ?? 1));
  query.set('limit', String(input.limit ?? DEFAULT_LIMIT));
  if (input.flowId) query.set('flowId', input.flowId);
  if (input.status) query.set('status', input.status);
  return defaultApiClient.request<PageResult<FlowRunProjection>>(
    `/apps/${appId}/flow-runs?${query.toString()}`,
  );
}

export function getFlowRun(appId: string, processInstanceId: string) {
  return defaultApiClient.request<FlowRunDetail>(
    `/apps/${appId}/flow-runs/${encodeURIComponent(processInstanceId)}`,
  );
}

/** #28 手动触发：202 = run 已同步启动（执行异步），无进度假象（AC-CN-15）。 */
export function triggerFlowRun(appId: string, flowId: string) {
  return defaultApiClient.request<{ runId: string; flowId: string; status: string }>(
    `/apps/${appId}/flows/${encodeURIComponent(flowId)}/run`,
    { method: 'POST', body: {} },
  );
}

// ---- 版本号助手 ----

/** ETag "v3" → 3；用于 #24 → #25 的 CAS 链。 */
export const rowVersionFromEtag = versionFromETag;
