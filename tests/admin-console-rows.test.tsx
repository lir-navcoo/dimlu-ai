import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { RowsPage } from '../src/admin-console/data/RowsPage';
import { ApiClientError, versionFromETag } from '../src/api/client';
import { resetAuthRoleForTests, setAuthRole } from '../src/api/auth-token';

/**
 * 数据行管理视图（P4-SPEC-CONSOLE §4）：
 * viewer 只读显隐（AC-CN-04）、409 二选一弹层（AC-CN-05）、导出 editor+ 显隐（AC-CN-18）。
 * API 层整体 mock（契约形状见 admin-console-api.test.ts），组件行为在此验证。
 */

const MODEL = {
  id: 'orders',
  title: '订单',
  fields: [
    { id: 'name', type: 'string' as const, required: true },
    { id: 'amount', type: 'integer' as const },
    { id: 'active', type: 'boolean' as const },
  ],
};

const listRows = vi.fn();
const getRow = vi.fn();
const patchRow = vi.fn();
const createRow = vi.fn();
const deleteRow = vi.fn();

vi.mock('../src/admin-console/api', () => ({
  listRows: (...args: unknown[]) => listRows(...args),
  getRow: (...args: unknown[]) => getRow(...args),
  patchRow: (...args: unknown[]) => patchRow(...args),
  createRow: (...args: unknown[]) => createRow(...args),
  deleteRow: (...args: unknown[]) => deleteRow(...args),
  currentVersionOf: (error: unknown) =>
    error instanceof ApiClientError && error.code === 'REVISION_CONFLICT'
      ? ((error.details as { currentVersion?: number }).currentVersion ?? null)
      : null,
  issuesOf: () => [],
  // F-09：复用真实解析器（单一权威），不再用假解析器掩盖 #24→#25 CAS 链。
  rowVersionFromEtag: (etag: string | null) => versionFromETag(etag),
}));

vi.mock('../src/admin-console/shared/useReleaseDeclarations', () => ({
  useReleaseDeclarations: () => ({
    status: 'ready',
    declarations: { dataModels: { models: [MODEL] }, connections: null },
  }),
}));

function rowFixture() {
  return {
    id: 'row-1',
    data: { name: '第一单', amount: 3 },
    version: 4,
    createdAt: '2026-12-17T00:00:00Z',
    updatedAt: '2026-12-17T01:00:00Z',
  };
}

function okResult<T>(data: T) {
  return { data, etag: null, requestId: 'r', status: 200 };
}

afterEach(cleanup);

beforeEach(() => {
  resetAuthRoleForTests();
  localStorage.clear();
  listRows
    .mockReset()
    .mockResolvedValue(okResult({ items: [rowFixture()], total: 1, page: 1, limit: 20, hasMore: false }));
  getRow.mockReset();
  patchRow.mockReset();
  createRow.mockReset();
  deleteRow.mockReset();
});

describe('RowsPage', () => {
  it('渲染数据行列表与分页信息', async () => {
    render(<RowsPage appId="app-1" modelId="orders" />);
    expect(await screen.findByText('row-1')).not.toBeNull();
    expect(
      screen.getByText((_, element) => element?.textContent === '共 1 条 · 第 1 页'),
    ).not.toBeNull();
  });

  it('viewer 进入：写操作入口隐藏并呈现只读态（AC-CN-04）', async () => {
    setAuthRole('viewer');
    render(<RowsPage appId="app-1" modelId="orders" />);
    await screen.findByText('row-1');
    expect(screen.queryByRole('button', { name: '新建 orders 数据行' })).toBeNull();
    expect(screen.queryByRole('button', { name: '编辑数据行 row-1' })).toBeNull();
    expect(screen.queryByRole('button', { name: '删除数据行 row-1' })).toBeNull();
    expect(screen.getByRole('note').textContent).toContain('只读角色');
  });

  it('viewer 不可见导出按钮；editor 可见（AC-CN-18 前端显隐）', async () => {
    setAuthRole('viewer');
    const viewer = render(<RowsPage appId="app-1" modelId="orders" />);
    await screen.findByText('row-1');
    expect(screen.queryByRole('button', { name: '导出 orders 全量 CSV' })).toBeNull();
    viewer.unmount();
    resetAuthRoleForTests();
    setAuthRole('editor');
    render(<RowsPage appId="app-1" modelId="orders" />);
    expect(await screen.findByRole('button', { name: '导出 orders 全量 CSV' })).not.toBeNull();
  });

  it('编辑提交遇 409 → 二选一弹层；覆盖以 currentVersion 重发（AC-CN-05）', async () => {
    getRow.mockResolvedValue(okResult(rowFixture()));
    patchRow.mockRejectedValueOnce(
      new ApiClientError('REVISION_CONFLICT', 409, '版本冲突', 'r', { currentVersion: 7 }),
    );
    patchRow.mockResolvedValueOnce(okResult({ id: 'row-1', version: 8, updatedAt: '' }));
    render(<RowsPage appId="app-1" modelId="orders" />);
    fireEvent.click(await screen.findByRole('button', { name: '编辑数据行 row-1' }));
    await screen.findByRole('dialog', { name: /编辑数据行 row-1/ });
    fireEvent.click(screen.getByRole('button', { name: '保存' }));
    // 第一次 PATCH：If-Match v4
    await waitFor(() =>
      expect(patchRow).toHaveBeenCalledWith('app-1', 'orders', 'row-1', 4, expect.anything()),
    );
    // 409 → 二选一弹层出现（无自动重试）
    expect(await screen.findByText('数据行已被他人更新')).not.toBeNull();
    expect(patchRow).toHaveBeenCalledTimes(1);
    // 覆盖 = 以 currentVersion(7) 重发
    fireEvent.click(screen.getByRole('button', { name: '以本地内容覆盖服务端版本' }));
    await waitFor(() =>
      expect(patchRow).toHaveBeenLastCalledWith('app-1', 'orders', 'row-1', 7, expect.anything()),
    );
    expect(await screen.findByText('数据行已保存，变更即时生效。')).not.toBeNull();
  });

  it('F-09：#24 详情 ETag 优先于 body version 作为 #25 CAS 的 If-Match', async () => {
    // 列表快照 version=4，详情 ETag="v7" 与 body version=4 不一致——
    // 真契约要求用 ETag 解析出的 7，走 body version 会因陈旧版本必败 409。
    getRow.mockResolvedValue({ ...okResult(rowFixture()), etag: '"v7"' });
    patchRow.mockResolvedValueOnce(okResult({ ...rowFixture(), version: 8 }));
    render(<RowsPage appId="app-1" modelId="orders" />);
    fireEvent.click(await screen.findByRole('button', { name: '编辑数据行 row-1' }));
    await screen.findByRole('dialog', { name: /编辑数据行 row-1/ });
    fireEvent.click(screen.getByRole('button', { name: '保存' }));
    await waitFor(() =>
      expect(patchRow).toHaveBeenCalledWith('app-1', 'orders', 'row-1', 7, expect.anything()),
    );
  });

  it('409 弹层选让步：加载服务端最新进表单，不静默覆盖（AC-CN-05）', async () => {
    getRow
      .mockResolvedValueOnce(okResult(rowFixture()))
      .mockResolvedValueOnce(
        okResult({ ...rowFixture(), version: 7, data: { name: '服务端最新' } }),
      );
    patchRow.mockRejectedValueOnce(
      new ApiClientError('REVISION_CONFLICT', 409, '版本冲突', 'r', { currentVersion: 7 }),
    );
    render(<RowsPage appId="app-1" modelId="orders" />);
    fireEvent.click(await screen.findByRole('button', { name: '编辑数据行 row-1' }));
    fireEvent.click(await screen.findByRole('button', { name: '保存' }));
    await screen.findByText('数据行已被他人更新');
    fireEvent.click(screen.getByRole('button', { name: '让步并加载服务端最新版本' }));
    fireEvent.click(screen.getByRole('button', { name: '确认让步并加载最新版本' }));
    await waitFor(() => expect(getRow).toHaveBeenCalledTimes(2));
    // 让步后表单回填服务端最新（字段值进入 input），且未再自动提交
    await waitFor(() => {
      const nameInput = screen.getByLabelText('字段 name') as HTMLInputElement;
      expect(nameInput.value).toBe('服务端最新');
    });
    expect(patchRow).toHaveBeenCalledTimes(1);
  });

  it('筛选行序列化为白名单表达式并随查询发送（§4.1 不提供自由表达式）', async () => {
    render(<RowsPage appId="app-1" modelId="orders" />);
    await screen.findByText('row-1');
    fireEvent.click(screen.getByRole('button', { name: '添加筛选条件' }));
    fireEvent.change(screen.getByLabelText('筛选值 1'), { target: { value: '第一单' } });
    await waitFor(() =>
      expect(listRows).toHaveBeenLastCalledWith(
        'app-1',
        'orders',
        expect.objectContaining({ filters: ['name:eq:第一单'] }),
      ),
    );
  });
});
