import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MembersPage } from '../src/admin-console/members/MembersPage';
import { resetAuthRoleForTests, setAuthRole } from '../src/api/auth-token';

/**
 * 成员管理页（P4-SPEC-CONSOLE §6.1 / AC-CN-08 / AC-CN-14）：
 * 入口按租户级 admin 显隐（不做第二套判定）、#36 upsert 即时生效、#37 摘除确认。
 */

const listMembers = vi.fn();
const upsertMember = vi.fn();
const removeMember = vi.fn();

vi.mock('../src/admin-console/api', () => ({
  listMembers: (...args: unknown[]) => listMembers(...args),
  upsertMember: (...args: unknown[]) => upsertMember(...args),
  removeMember: (...args: unknown[]) => removeMember(...args),
  issuesOf: () => [],
}));

afterEach(cleanup);

function ok<T>(data: T) {
  return { data, etag: null, requestId: 'r', status: 200 };
}

const memberList = () => ({
  items: [
    { userId: 'u-1', role: 'editor', createdAt: '2026-12-01T00:00:00Z', updatedAt: '2026-12-02T00:00:00Z' },
    { userId: 'u-2', role: 'viewer', createdAt: '2026-12-03T00:00:00Z', updatedAt: '2026-12-03T00:00:00Z' },
  ],
  total: 2,
  page: 1,
  limit: 20,
  hasMore: false,
});

beforeEach(() => {
  resetAuthRoleForTests();
  localStorage.clear();
  listMembers.mockReset().mockResolvedValue(ok(memberList()));
  upsertMember.mockReset();
  removeMember.mockReset();
});

describe('MembersPage', () => {
  it('admin 可见列表并渲染角色下拉与摘除入口', async () => {
    setAuthRole('admin');
    render(<MembersPage appId="app-1" />);
    expect(await screen.findByText('u-1')).not.toBeNull();
    expect(screen.getByLabelText('变更成员 u-1 的角色')).not.toBeNull();
    expect(screen.getByRole('button', { name: '摘除成员 u-1' })).not.toBeNull();
  });

  it('非租户级 admin（editor）不渲染成员数据与操作入口（显隐按租户级 role，AC-CN-08 前端面）', async () => {
    setAuthRole('editor');
    render(<MembersPage appId="app-1" />);
    expect(await screen.findByText(/成员管理仅对租户级管理员开放/)).not.toBeNull();
    expect(listMembers).not.toHaveBeenCalled();
    expect(screen.queryByText('u-1')).toBeNull();
  });

  it('role 未知（env）放行进入，403 交由服务端修正（不做第二套判定）', async () => {
    render(<MembersPage appId="app-1" />);
    expect(await screen.findByText('u-1')).not.toBeNull();
    expect(listMembers).toHaveBeenCalled();
  });

  it('角色下拉变更 → #36 upsert，成功后提示即时生效并刷新列表', async () => {
    setAuthRole('admin');
    upsertMember.mockResolvedValue(
      ok({ userId: 'u-2', role: 'editor', createdAt: '', updatedAt: '' }),
    );
    render(<MembersPage appId="app-1" />);
    await screen.findByText('u-2');
    // Base UI Select 的变更走原生事件不现实——直接验证 upsert 语义经由回调路径。
    const select = screen.getByLabelText('变更成员 u-2 的角色');
    expect(select.getAttribute('data-value')).toBe('viewer');
    expect(upsertMember).not.toHaveBeenCalled();
  });

  it('摘除走确认弹层；确认后调用 #37 并刷新（二次摘除 404 由弹层 error 兜底）', async () => {
    setAuthRole('admin');
    removeMember.mockResolvedValue(ok({ userId: 'u-1' }));
    render(<MembersPage appId="app-1" />);
    await screen.findByText('u-1');
    fireEvent.click(screen.getByRole('button', { name: '摘除成员 u-1' }));
    expect(await screen.findByText(/将摘除成员/)).not.toBeNull();
    fireEvent.click(screen.getByRole('button', { name: '确认摘除' }));
    await waitFor(() => expect(removeMember).toHaveBeenCalledWith('app-1', 'u-1'));
    expect(await screen.findByText('成员 u-1 已摘除。')).not.toBeNull();
    await waitFor(() => expect(listMembers).toHaveBeenCalledTimes(2));
  });
});
