/**
 * 连接管理页（P4-SPEC-CONSOLE §6.2，R2 兑现）：#38 列表（credentialSource 徽标）
 * + #39/#40 新建/编辑（凭据二选一，写后不可查看）+ #41 删除确认（引用运行期 fail-fast
 * 如实告知，无级联不做引用检查假承诺）+ #42 测试按钮（reason 五分类人类可读文案）。
 * 写/测试按钮 editor 视角隐藏走 403 修正；列表三值可见（§3.2）。
 */
import { useCallback, useEffect, useState } from 'react';
import { Button } from '../../ui/primitives';
import { Pencil, PlugZap, Plus, Trash2 } from 'lucide-react';
import {
  createConnection,
  deleteConnection,
  listConnections,
  patchConnection,
  testConnection,
  issuesOf,
} from '../api';
import { ApiClientError } from '../../api/client';
import { ConfirmDialog } from '../shared/ConfirmDialog';
import { Pagination } from '../shared/Pagination';
import { EmptyBlock, ErrorBlock, IssuesList, LoadingRows } from '../shared/Notice';
import { formatTime } from '../shared/format';
import { ConnectionFormDialog, sourceLabel } from './ConnectionFormDialog';
import type { ConnectionTestResult, ConnectionView, PageResult } from '../types';

/** #42 reason 五分类人类可读文案（C5 §5.2-3）：不显示 host/凭据（服务端本就不回）。 */
const TEST_REASONS: Record<string, string> = {
  credential_missing: '凭据缺失：连接未配置凭据或引用的环境变量不存在。',
  credential_decrypt: '凭据解密失败：加密凭据无法解密，请重新录入凭据。',
  unreachable: '无法连接目标端点：服务未响应或网络不可达。',
  allowlist_denied: '目标不在访问白名单内：请求已被服务端拒绝。',
  timeout: '连接超时：目标在预算时间内未响应。',
};

export function ConnectionsPage({ appId }: { appId: string }) {
  const [result, setResult] = useState<PageResult<ConnectionView> | null>(null);
  const [page, setPage] = useState(1);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<unknown>(null);
  const [reloadKey, setReloadKey] = useState(0);
  const refresh = useCallback(() => setReloadKey((key) => key + 1), []);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    setError(null);
    listConnections(appId, page)
      .then((outcome) => {
        if (!cancelled) setResult(outcome.data);
      })
      .catch((reason: unknown) => {
        if (!cancelled) setError(reason);
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [appId, page, reloadKey]);

  const [notice, setNotice] = useState<string | null>(null);
  const [formOpen, setFormOpen] = useState(false);
  const [editing, setEditing] = useState<ConnectionView | null>(null);
  const [busy, setBusy] = useState(false);
  const [formIssues, setFormIssues] = useState<{ path: string; code: string; message: string }[]>([]);
  const [formError, setFormError] = useState<string | null>(null);

  const submitForm = async (input: {
    name: string;
    kind: string;
    endpoint: string;
    credentialEnv?: string;
    credential?: string;
  }) => {
    setBusy(true);
    setFormError(null);
    setFormIssues([]);
    try {
      if (editing) {
        await patchConnection(appId, editing.id, input);
        setNotice(`连接 ${input.name} 已保存，凭据写后不可查看。`);
      } else {
        await createConnection(appId, input);
        setNotice(`连接 ${input.name} 已创建，凭据写后不可查看。`);
      }
      setFormOpen(false);
      setEditing(null);
      refresh();
    } catch (reason) {
      setFormIssues(issuesOf(reason));
      setFormError(reason instanceof Error ? reason.message : String(reason));
    } finally {
      setBusy(false);
    }
  };

  // #42 测试结果按连接 id 记录，行内展示。
  const [testResults, setTestResults] = useState<Record<string, ConnectionTestResult | 'busy'>>({});
  const runTest = async (connection: ConnectionView) => {
    setTestResults((current) => ({ ...current, [connection.id]: 'busy' }));
    try {
      const outcome = await testConnection(appId, connection.id);
      setTestResults((current) => ({ ...current, [connection.id]: outcome.data }));
    } catch (reason) {
      setTestResults((current) => {
        const next = { ...current };
        delete next[connection.id];
        return next;
      });
      setNotice(reason instanceof ApiClientError ? reason.message : String(reason));
    }
  };

  const [deleting, setDeleting] = useState<ConnectionView | null>(null);
  const [deleteError, setDeleteError] = useState<string | null>(null);
  const confirmDelete = async () => {
    if (!deleting) return;
    setBusy(true);
    setDeleteError(null);
    try {
      await deleteConnection(appId, deleting.id);
      setDeleting(null);
      setNotice(`连接 ${deleting.name} 已删除。`);
      refresh();
    } catch (reason) {
      // 二次删除 404 兜底展示（§6.2）。
      setDeleteError(reason instanceof ApiClientError ? reason.message : String(reason));
    } finally {
      setBusy(false);
    }
  };

  return (
    <section className="admin-console-section" aria-label="连接管理">
      <header className="admin-console-section-header">
        <h2>连接管理</h2>
        <Button
          variant="primary"
          onClick={() => {
            setFormError(null);
            setFormIssues([]);
            setEditing(null);
            setFormOpen(true);
          }}
          aria-label="新建连接"
        >
          <Plus size={14} aria-hidden="true" />
          新建连接
        </Button>
      </header>
      {notice && (
        <p className="admin-console-state" role="status">
          {notice} <Button variant="ghost" onClick={() => setNotice(null)} aria-label="关闭提示">关闭</Button>
        </p>
      )}
      {loading ? (
        <LoadingRows />
      ) : error ? (
        <ErrorBlock error={error} onRetry={refresh} />
      ) : (
        result && (
          <>
            <table className="admin-console-table">
              <thead>
                <tr>
                  <th scope="col">名称</th>
                  <th scope="col">类型</th>
                  <th scope="col">Endpoint</th>
                  <th scope="col">凭据来源</th>
                  <th scope="col">更新时间</th>
                  <th scope="col">操作</th>
                </tr>
              </thead>
              <tbody>
                {result.items.map((connection) => {
                  const testResult = testResults[connection.id];
                  return (
                    <tr key={connection.id}>
                      <td>{connection.name}</td>
                      <td>{connection.kind}</td>
                      <td>
                        <code>{connection.endpoint}</code>
                      </td>
                      <td>
                        <span className="admin-console-badge">{sourceLabel(connection.credentialSource)}</span>
                      </td>
                      <td>{formatTime(connection.updatedAt ?? connection.createdAt)}</td>
                      <td className="admin-console-row-actions">
                        <Button
                          variant="ghost"
                          disabled={testResult === 'busy'}
                          onClick={() => void runTest(connection)}
                          aria-label={`测试连接 ${connection.name}`}
                        >
                          <PlugZap size={13} aria-hidden="true" />
                          {testResult === 'busy' ? '测试中…' : '测试'}
                        </Button>
                        <Button
                          variant="ghost"
                          onClick={() => {
                            setFormError(null);
                            setFormIssues([]);
                            setEditing(connection);
                            setFormOpen(true);
                          }}
                          aria-label={`编辑连接 ${connection.name}`}
                        >
                          <Pencil size={13} aria-hidden="true" />
                          编辑
                        </Button>
                        <Button
                          variant="ghost"
                          onClick={() => {
                            setDeleteError(null);
                            setDeleting(connection);
                          }}
                          aria-label={`删除连接 ${connection.name}`}
                        >
                          <Trash2 size={13} aria-hidden="true" />
                          删除
                        </Button>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
            <Pagination page={page} hasMore={result.hasMore} total={result.total} onPageChange={setPage} />
          </>
        )
      )}
      {Object.entries(testResults).map(([connectionId, outcome]) =>
        outcome === 'busy' || outcome === undefined ? null : (
          <p key={connectionId} className={outcome.ok ? 'admin-console-state' : 'admin-console-state admin-console-error'} role="status">
            连接测试：{outcome.ok ? `连接正常（${outcome.latencyMs}ms）` : TEST_REASONS[outcome.reason ?? ''] ?? `测试失败：${outcome.reason ?? '未知原因'}`}
          </p>
        ),
      )}
      <ConnectionFormDialog
        open={formOpen}
        editing={editing}
        busy={busy}
        issues={formIssues}
        error={formError}
        onDismiss={() => {
          setFormOpen(false);
          setEditing(null);
        }}
        onSubmit={(input) => void submitForm(input)}
      />
      <ConfirmDialog
        open={deleting !== null}
        title="删除连接"
        confirmLabel="确认删除"
        busy={busy}
        error={deleteError}
        body={
          deleting ? (
            <p>
              将删除连接 <code>{deleting.name}</code>。引用它的查询/流程将在运行时报错（无级联清理）；删除为软删，重复删除会提示不存在。
            </p>
          ) : null
        }
        onConfirm={() => void confirmDelete()}
        onCancel={() => setDeleting(null)}
      />
    </section>
  );
}
