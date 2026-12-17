/**
 * 成员管理页（P4-SPEC-CONSOLE §6.1，R1 兑现）：#35 列表分页 + #36 角色下拉 upsert
 * （新建/变更/复活对用户透明）+ #37 摘除确认弹层（二次摘除 404 兜底）。
 * 防自利升级 UI 落法：入口按租户级 admin 显隐；app 级差异以 403 ForbiddenNotice 修正
 * ——前端不做第二套判定（AC-CN-08）。列表不锁定自己行（C4 §6.5-4 延伸）。
 */
import { useEffect, useState } from 'react';
import { Button, Input, Select } from '../../ui/primitives';
import { Plus, Trash2 } from 'lucide-react';
import { Dialog } from '@base-ui/react/dialog';
import { issuesOf, listMembers, removeMember, upsertMember } from '../api';
import { ApiClientError } from '../../api/client';
import { useAuthRole } from '../../ui/permissions';
import { ConfirmDialog } from '../shared/ConfirmDialog';
import { Pagination } from '../shared/Pagination';
import { EmptyBlock, ErrorBlock, IssuesList, LoadingRows } from '../shared/Notice';
import { formatTime } from '../shared/format';
import type { MemberView, PageResult } from '../types';

const ROLES = ['admin', 'editor', 'viewer'] as const;

export function MembersPage({ appId }: { appId: string }) {
  const role = useAuthRole();
  // 显隐按租户级 admin（§3.2）；role 未知（env）放行，403 由服务端修正——零新判定机制。
  const entryVisible = role === null || role === 'admin';
  const [result, setResult] = useState<PageResult<MemberView> | null>(null);
  const [page, setPage] = useState(1);
  const [limit, setLimit] = useState(20);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<unknown>(null);
  const [reloadKey, setReloadKey] = useState(0);
  const refresh = () => setReloadKey((key) => key + 1);

  useEffect(() => {
    if (!entryVisible) {
      setLoading(false);
      return;
    }
    let cancelled = false;
    setLoading(true);
    setError(null);
    listMembers(appId, page, limit)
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
  }, [appId, page, limit, reloadKey, entryVisible]);

  // ---- upsert：角色下拉即时提交（变更操作即时生效提示，§6.1）----
  const [notice, setNotice] = useState<string | null>(null);
  const [upsertIssues, setUpsertIssues] = useState<{ path: string; code: string; message: string }[]>([]);
  const [upsertError, setUpsertError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const changeRole = async (userId: string, nextRole: string) => {
    setBusy(true);
    setUpsertError(null);
    setUpsertIssues([]);
    try {
      await upsertMember(appId, userId, nextRole);
      setNotice(`成员 ${userId} 的角色已更新为 ${nextRole}，即时生效。`);
      refresh();
    } catch (reason) {
      setUpsertIssues(issuesOf(reason));
      setUpsertError(reason instanceof Error ? reason.message : String(reason));
    } finally {
      setBusy(false);
    }
  };

  // ---- 新建成员（#36 upsert 语义：PUT 即新建/变更/复活三合一）----
  const [adding, setAdding] = useState(false);
  const [newUserId, setNewUserId] = useState('');
  const [newRole, setNewRole] = useState('viewer');

  const submitAdd = async () => {
    setBusy(true);
    setUpsertError(null);
    setUpsertIssues([]);
    try {
      await upsertMember(appId, newUserId.trim(), newRole);
      setAdding(false);
      setNewUserId('');
      setNotice(`成员 ${newUserId.trim()} 已授权为 ${newRole}。`);
      setPage(1);
      refresh();
    } catch (reason) {
      setUpsertIssues(issuesOf(reason));
      setUpsertError(reason instanceof Error ? reason.message : String(reason));
    } finally {
      setBusy(false);
    }
  };

  // ---- 摘除（#37 软删；二次摘除 404 兜底展示）----
  const [removing, setRemoving] = useState<MemberView | null>(null);
  const [removeError, setRemoveError] = useState<string | null>(null);

  const confirmRemove = async () => {
    if (!removing) return;
    setBusy(true);
    setRemoveError(null);
    try {
      await removeMember(appId, removing.userId);
      setRemoving(null);
      setNotice(`成员 ${removing.userId} 已摘除。`);
      refresh();
    } catch (reason) {
      setRemoveError(reason instanceof ApiClientError ? reason.message : String(reason));
    } finally {
      setBusy(false);
    }
  };

  if (!entryVisible)
    return (
      <EmptyBlock>
        成员管理仅对租户级管理员开放。如需分配应用成员，请联系租户管理员。
      </EmptyBlock>
    );

  return (
    <section className="admin-console-section" aria-label="成员管理">
      <header className="admin-console-section-header">
        <h2>成员管理</h2>
        <Button variant="primary" onClick={() => { setUpsertError(null); setUpsertIssues([]); setAdding(true); }} aria-label="新增成员授权">
          <Plus size={14} aria-hidden="true" />
          新增成员
        </Button>
      </header>
      {notice && (
        <p className="admin-console-state" role="status">
          {notice} <Button variant="ghost" onClick={() => setNotice(null)} aria-label="关闭提示">关闭</Button>
        </p>
      )}
      {upsertError && !adding && (
        <p className="admin-console-dialog-error" role="alert">
          {upsertError}
        </p>
      )}
      <IssuesList issues={upsertIssues} />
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
                  <th scope="col">用户 ID</th>
                  <th scope="col">角色</th>
                  <th scope="col">授权时间</th>
                  <th scope="col">更新时间</th>
                  <th scope="col">操作</th>
                </tr>
              </thead>
              <tbody>
                {result.items.map((member) => (
                  <tr key={member.userId}>
                    <td>
                      <code>{member.userId}</code>
                    </td>
                    <td>
                      <Select
                        value={member.role}
                        disabled={busy}
                        aria-label={`变更成员 ${member.userId} 的角色`}
                        onValueChange={(next) => void changeRole(member.userId, next)}
                      >
                        {ROLES.map((candidate) => (
                          <option key={candidate} value={candidate}>
                            {candidate}
                          </option>
                        ))}
                      </Select>
                    </td>
                    <td>{formatTime(member.createdAt)}</td>
                    <td>{formatTime(member.updatedAt)}</td>
                    <td>
                      <Button
                        variant="ghost"
                        onClick={() => {
                          setRemoveError(null);
                          setRemoving(member);
                        }}
                        aria-label={`摘除成员 ${member.userId}`}
                      >
                        <Trash2 size={13} aria-hidden="true" />
                        摘除
                      </Button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
            <Pagination page={page} hasMore={result.hasMore} total={result.total} onPageChange={setPage} />
          </>
        )
      )}
      <Dialog.Root open={adding} onOpenChange={(next) => !next && setAdding(false)}>
        <Dialog.Portal>
          <Dialog.Backdrop className="material-modal-backdrop" />
          <Dialog.Popup className="material-modal admin-console-dialog" aria-label="新增成员授权">
            <header>
              <Dialog.Title>新增成员授权</Dialog.Title>
              <p className="admin-console-note">输入用户 ID（登录用户标识）并选择角色；已摘除成员重新授权即复活。</p>
            </header>
            <div className="material-modal-body">
              <label className="admin-console-field">
                <span>用户 ID</span>
                <Input value={newUserId} onChange={(event) => setNewUserId(event.target.value)} aria-label="用户 ID" placeholder="用户 ID" />
              </label>
              <label className="admin-console-field">
                <span>角色</span>
                <Select value={newRole} onValueChange={setNewRole} aria-label="选择角色">
                  {ROLES.map((candidate) => (
                    <option key={candidate} value={candidate}>
                      {candidate}
                    </option>
                  ))}
                </Select>
              </label>
              <IssuesList issues={upsertIssues} />
              {upsertError && (
                <p className="admin-console-dialog-error" role="alert">
                  {upsertError}
                </p>
              )}
            </div>
            <footer>
              <Button variant="primary" disabled={busy || !newUserId.trim()} onClick={() => void submitAdd()}>
                {busy ? '保存中…' : '授权'}
              </Button>
              <Button variant="ghost" disabled={busy} onClick={() => setAdding(false)} aria-label="取消新增">
                取消
              </Button>
            </footer>
          </Dialog.Popup>
        </Dialog.Portal>
      </Dialog.Root>
      <ConfirmDialog
        open={removing !== null}
        title="摘除成员"
        confirmLabel="确认摘除"
        busy={busy}
        error={removeError}
        body={
          removing ? (
            <p>
              将摘除成员 <code>{removing.userId}</code>（当前角色 {removing.role}）。摘除后该成员立即失去本应用访问权；重复摘除会提示不存在。
            </p>
          ) : null
        }
        onConfirm={() => void confirmRemove()}
        onCancel={() => setRemoving(null)}
      />
    </section>
  );
}
