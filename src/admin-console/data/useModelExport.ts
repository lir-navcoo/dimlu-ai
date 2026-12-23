/**
 * 导出动作封装（P4-SPEC-CONSOLE §4.3 / AC-CN-07）：下载完成后核对行数一致性，
 * 分类错误文案（EXPORT_LIMIT_EXCEEDED / issues / 其他）；提示由调用方 state 承载。
 */
import { useCallback, useState } from 'react';
import { exportModelCsv, ExportError } from './exportCsv';
import type { IssueView } from '../types';

export function useModelExport(appId: string, modelId: string) {
  const [exporting, setExporting] = useState(false);
  const [exportNotice, setExportNotice] = useState<string | null>(null);
  const [exportIssues, setExportIssues] = useState<IssueView[]>([]);
  const [exportError, setExportError] = useState<unknown>(null);

  const runExport = useCallback(
    async (filters: string[], sort: string | undefined) => {
      if (exporting) return;
      setExporting(true);
      setExportNotice(null);
      setExportIssues([]);
      setExportError(null);
      try {
        const outcome = await exportModelCsv(appId, modelId, filters, sort);
        setExportNotice(
          outcome.verified
            ? `导出完成：${outcome.filename}（${outcome.rowCount} 行）。`
            : outcome.declaredTotal === null
              ? // F-05：头缺失/被代理剥离，无法核对完整性（fail-closed，不伪装成功）。
                `导出已下载，但缺少完整性声明头，无法核对是否完整（实际 ${outcome.rowCount} 行），请重试。`
              : // AC-CN-07：流式无原子性可检测——不一致即提示重试，不静默交付截断文件。
                `导出可能不完整（声明 ${outcome.declaredTotal} 行，实际 ${outcome.rowCount} 行），请重试。`,
        );
      } catch (reason) {
        if (reason instanceof ExportError && reason.code === 'EXPORT_LIMIT_EXCEEDED')
          setExportNotice(
            `导出行数超上限（上限 ${reason.limit ?? 50000}，当前 ${reason.total ?? '未知'}），请缩小筛选范围后分批导出。`,
          );
        else if (reason instanceof ExportError && reason.issues.length > 0) setExportIssues(reason.issues);
        else setExportError(reason);
      } finally {
        setExporting(false);
      }
    },
    [appId, modelId, exporting],
  );

  const clearExportNotice = useCallback(() => setExportNotice(null), []);
  // F-04（GLOBAL-REVIEW）：导出失败后错误态必须可清空，否则整页卡在 ErrorBlock。
  // 一并清空 exportIssues，避免关闭错误后残留 field 级 issue。
  const clearExportError = useCallback(() => {
    setExportError(null);
    setExportIssues([]);
  }, []);

  return {
    exporting, exportNotice, exportIssues, exportError, runExport,
    clearExportNotice, clearExportError,
  };
}
