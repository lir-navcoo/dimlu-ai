/**
 * 数据行管理视图（P4-SPEC-CONSOLE §4，契约 C3 核心）：
 * 列表 #23（筛选 = 服务端白名单表达式的 UI 化）+ 详情/新建/编辑（CAS #24/#25，
 * 409 二选一弹层）/删除 #26 + 服务端导出 #43。
 * viewer 只读：写入口隐藏 + 行内只读态；403 由 ForbiddenNotice 统一兜底（AC-CN-04）。
 */
import { useEffect, useMemo, useState } from 'react';
import { Button } from '../../ui/primitives';
import { Download, Plus } from 'lucide-react';
import {
  createRow,
  currentVersionOf,
  deleteRow,
  getRow,
  issuesOf,
  listRows,
  patchRow,
  rowVersionFromEtag,
} from '../api';
import { ApiClientError } from '../../api/client';
import { useViewerReadOnly } from '../../ui/permissions';
import { authRoleAtLeast } from '../../api/auth-token';
import { useReleaseDeclarations } from '../shared/useReleaseDeclarations';
import { ConfirmDialog } from '../shared/ConfirmDialog';
import { RowConflictDialog, type ConflictChoice } from '../shared/ConflictDialog';
import {
  EmptyBlock, ErrorBlock, IssuesList, LoadingRows, ReadOnlyNote,
} from '../shared/Notice';
import { formatTime } from '../shared/format';
import { RowDetailDialog } from './RowDetailDialog';
import { RowFilterBar, toFilterExpressions, type FilterRow } from './RowFilters';
import { RowFormDialog } from './RowFormDialog';
import { RowsTable } from './RowsTable';
import { useModelExport } from './useModelExport';
import type { DataRowView, DataModelDecl } from '../types';

export function RowsPage({ appId, modelId }: { appId: string; modelId: string }) {
  const viewerReadOnly = useViewerReadOnly();
  const canExport = authRoleAtLeast('editor');
  const declarations = useReleaseDeclarations(appId);
  const model: DataModelDecl | null = useMemo(() => {
    if (declarations.status !== 'ready') return null;
    return (
      declarations.declarations.dataModels?.models?.find((candidate) => candidate.id === modelId) ??
      null
    );
  }, [declarations, modelId]);

  const [page, setPage] = useState(1);
  const [limit, setLimit] = useState(20);
  const [sortField, setSortField] = useState('');
  const [sortDir, setSortDir] = useState<'asc' | 'desc'>('desc');
  const [filters, setFilters] = useState<FilterRow[]>([]);
  const [result, setResult] = useState<{ items: DataRowView[]; total: number; hasMore: boolean } | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<unknown>(null);
  const [issues, setIssues] = useState<{ path: string; code: string; message: string }[]>([]);
  const [reloadKey, setReloadKey] = useState(0);
  const refresh = () => setReloadKey((key) => key + 1);

  const filterStrings = useMemo(() => toFilterExpressions(filters), [filters]);
  const sort = sortField ? `${sortField}:${sortDir}` : undefined;

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    setError(null);
    setIssues([]);
    listRows(appId, modelId, { page, limit, filters: filterStrings, sort })
      .then((outcome) => {
        if (cancelled) return;
        setResult({ items: outcome.data.items, total: outcome.data.total, hasMore: outcome.data.hasMore });
      })
      .catch((reason: unknown) => {
        if (cancelled) return;
        setIssues(issuesOf(reason));
        setError(reason);
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [appId, modelId, page, limit, filterStrings, sort, reloadKey]);

  // 写操作弹层状态（无本地缓存副本；写后即时刷新列表）。
  const [creating, setCreating] = useState(false);
  const [editing, setEditing] = useState<{ row: DataRowView; version: number } | null>(null);
  const [detail, setDetail] = useState<DataRowView | null>(null);
  const [deleting, setDeleting] = useState<DataRowView | null>(null);
  const [busy, setBusy] = useState(false);
  const [formError, setFormError] = useState<string | null>(null);
  const [formIssues, setFormIssues] = useState<{ path: string; code: string; message: string }[]>([]);
  const [conflict, setConflict] = useState<{ version: number; data: Record<string, unknown> } | null>(null);
  const [deleteError, setDeleteError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const {
    exporting, exportNotice, exportIssues, exportError, runExport,
    clearExportNotice, clearExportError,
  } = useModelExport(appId, modelId);

  const openEdit = async (row: DataRowView) => {
    setFormError(null);
    setFormIssues([]);
    try {
      // #24 详情拿 ETag 版本做 #25 CAS（列表快照版本可能已陈，避免必败 If-Match）。
      const outcome = await getRow(appId, modelId, row.id);
      setEditing({ row: outcome.data, version: rowVersionFromEtag(outcome.etag) ?? outcome.data.version });
    } catch (reason) { setError(reason); }
  };

  const submit = async (version: number | null, data: Record<string, unknown>) => {
    setBusy(true);
    setFormError(null);
    setFormIssues([]);
    try {
      if (version === null) {
        await createRow(appId, modelId, data);
        setPage(1);
        setNotice('数据行已创建。');
      } else if (editing) {
        await patchRow(appId, modelId, editing.row.id, version, data);
        setNotice('数据行已保存，变更即时生效。');
      }
      setCreating(false);
      setEditing(null);
      setConflict(null);
      refresh();
    } catch (reason) {
      // 409 REVISION_CONFLICT：二选一弹层（覆盖/让步），无自动重试无静默覆盖（AC-CN-05）。
      const currentVersion = currentVersionOf(reason);
      if (currentVersion !== null) { setConflict({ version: currentVersion, data }); return; }
      setFormIssues(issuesOf(reason));
      setFormError(reason instanceof Error ? reason.message : String(reason));
    } finally {
      setBusy(false);
    }
  };

  const onConflictChoice = (choice: ConflictChoice) => {
    if (!editing || !conflict) return;
    if (choice === 'overwrite') {
      // 覆盖 = 以 currentVersion 重发本地内容（弹层语义，非静默）。
      void submit(conflict.version, conflict.data);
      return;
    }
    // 让步 = 加载服务端最新版本进表单（丢弃本地编辑）。
    void getRow(appId, modelId, editing.row.id)
      .then((outcome) => {
        setEditing({ row: outcome.data, version: rowVersionFromEtag(outcome.etag) ?? outcome.data.version });
        setConflict(null);
      })
      .catch((reason: unknown) => { setConflict(null); setEditing(null); setError(reason); });
  };

  const confirmDelete = async () => {
    if (!deleting) return;
    setBusy(true);
    setDeleteError(null);
    try {
      await deleteRow(appId, modelId, deleting.id);
      setDeleting(null);
      setNotice('数据行已删除。');
      refresh();
    } catch (reason) {
      // 重复删 404 兜底展示（§4.2）。
      setDeleteError(reason instanceof ApiClientError ? reason.message : String(reason));
    } finally {
      setBusy(false);
    }
  };

  // F-04：加载错误（error）保留重试；导出错误（exportError）可关闭清空，不卡死整页。
  const shownError = error ?? exportError;
  const isExportError = !error && exportError !== null;

  if (declarations.status === 'loading') return <LoadingRows label="正在读取模型声明…" />;
  if (declarations.status === 'no-release') return <EmptyBlock>{declarations.message}</EmptyBlock>;
  if (declarations.status === 'error') return <ErrorBlock error={declarations.error} />;
  if (!model)
    return (
      <EmptyBlock>
        模型 {modelId} 不在当前 active release 声明中（数据行写入只认已发布模型）。
      </EmptyBlock>
    );
  const filterableFields = model.fields.filter((field) =>
    ['string', 'number', 'integer', 'boolean'].includes(field.type),
  );

  return (
    <section className="admin-console-section" aria-label={`数据行 ${modelId}`}>
      <header className="admin-console-section-header">
        <h2>
          数据行 · <code>{model.id}</code>
        </h2>
        {!viewerReadOnly && (
          <Button
            variant="primary"
            onClick={() => {
              setFormError(null);
              setFormIssues([]);
              setCreating(true);
            }}
            aria-label={`新建 ${modelId} 数据行`}
          >
            <Plus size={14} aria-hidden="true" />
            新建数据行
          </Button>
        )}
        {canExport && (
          <Button variant="ghost" disabled={exporting} onClick={() => void runExport(filterStrings, sort)} aria-label={`导出 ${modelId} 全量 CSV`}>
            <Download size={14} aria-hidden="true" />
            {exporting ? '导出中…' : '导出 CSV'}
          </Button>
        )}
      </header>
      {viewerReadOnly && <ReadOnlyNote />}
      {(notice ?? exportNotice) && (
        <p className="admin-console-state" role="status">
          {notice ?? exportNotice}{' '}
          <Button variant="ghost" onClick={() => { setNotice(null); clearExportNotice(); }} aria-label="关闭提示">关闭</Button>
        </p>
      )}
      <RowFilterBar
        fields={filterableFields}
        filters={filters}
        sortField={sortField}
        sortDir={sortDir}
        onFiltersChange={setFilters}
        onSortFieldChange={(next) => {
          setSortField(next);
          setPage(1);
        }}
        onSortDirChange={(next) => {
          setSortDir(next);
          setPage(1);
        }}
      />
      {issues.length > 0 && <IssuesList issues={issues} />}
      {exportIssues.length > 0 && <IssuesList issues={exportIssues} />}
      {loading ? (
        <LoadingRows />
      ) : shownError ? (
        <ErrorBlock
          error={shownError}
          onRetry={refresh}
          onDismiss={isExportError ? clearExportError : undefined}
        />
      ) : result && result.items.length === 0 ? (
        <EmptyBlock>没有匹配的数据行。</EmptyBlock>
      ) : (
        result && (
          <RowsTable
            items={result.items}
            total={result.total}
            page={page}
            hasMore={result.hasMore}
            viewerReadOnly={viewerReadOnly}
            onPageChange={setPage}
            onDetail={setDetail}
            onEdit={(row) => void openEdit(row)}
            onDelete={(row) => {
              setDeleteError(null);
              setDeleting(row);
            }}
          />
        )
      )}
      <RowFormDialog
        open={creating || editing !== null}
        modelId={modelId}
        fields={model.fields}
        row={editing?.row ?? null}
        busy={busy}
        issues={formIssues}
        error={formError}
        onDismiss={() => {
          setCreating(false);
          setEditing(null);
          setConflict(null);
        }}
        onSubmit={(data) => void submit(editing ? editing.version : null, data)}
      />
      <RowConflictDialog open={conflict !== null} currentVersion={conflict?.version} onChoice={onConflictChoice} />
      <RowDetailDialog row={detail} onDismiss={() => setDetail(null)} />
      <ConfirmDialog
        open={deleting !== null}
        title="删除数据行"
        confirmLabel="确认删除"
        busy={busy}
        error={deleteError}
        body={
          deleting ? (
            <p>
              将删除数据行 <code>{deleting.id}</code>（创建于 {formatTime(deleting.createdAt)}）。
              删除为软删，重复删除会提示不存在。
            </p>
          ) : null
        }
        onConfirm={() => void confirmDelete()}
        onCancel={() => setDeleting(null)}
      />
    </section>
  );
}
