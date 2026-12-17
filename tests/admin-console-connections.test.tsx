import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { ConnectionsPage } from '../src/admin-console/connections/ConnectionsPage';
import { ConnectionFormDialog, sourceLabel } from '../src/admin-console/connections/ConnectionFormDialog';
import { ApiClientError } from '../src/api/client';

/**
 * 连接管理页（P4-SPEC-CONSOLE §6.2 / AC-CN-09/10）：
 * #38 credentialSource 徽标、#42 reason 五分类人类可读文案、删除确认如实告知引用后果。
 */

const listConnections = vi.fn();
const createConnection = vi.fn();
const patchConnection = vi.fn();
const deleteConnection = vi.fn();
const testConnection = vi.fn();

vi.mock('../src/admin-console/api', () => ({
  listConnections: (...args: unknown[]) => listConnections(...args),
  createConnection: (...args: unknown[]) => createConnection(...args),
  patchConnection: (...args: unknown[]) => patchConnection(...args),
  deleteConnection: (...args: unknown[]) => deleteConnection(...args),
  testConnection: (...args: unknown[]) => testConnection(...args),
  issuesOf: () => [],
}));

afterEach(cleanup);

function ok<T>(data: T) {
  return { data, etag: null, requestId: 'r', status: 200 };
}

const connectionList = () => ({
  items: [
    {
      id: 'c-1',
      name: '主库',
      kind: 'postgres',
      endpoint: 'postgres://db.internal:5432/app',
      credentialSource: 'encrypted',
      createdAt: '2026-12-01T00:00:00Z',
      updatedAt: '2026-12-02T00:00:00Z',
    },
    {
      id: 'c-2',
      name: '外部API',
      kind: 'http',
      endpoint: 'https://api.example.com/v1',
      credentialSource: 'env',
      createdAt: '2026-12-03T00:00:00Z',
    },
  ],
  total: 2,
  page: 1,
  limit: 20,
  hasMore: false,
});

beforeEach(() => {
  localStorage.clear();
  listConnections.mockReset().mockResolvedValue(ok(connectionList()));
  createConnection.mockReset();
  patchConnection.mockReset();
  deleteConnection.mockReset();
  testConnection.mockReset();
});

describe('ConnectionsPage', () => {
  it('列表渲染 endpoint 与 credentialSource 徽标文案（两种来源区分但不泄露凭据）', async () => {
    render(<ConnectionsPage appId="app-1" />);
    expect(await screen.findByText('主库')).not.toBeNull();
    expect(screen.getAllByText('加密保管').length).toBeGreaterThan(0);
    expect(screen.getAllByText('env 引用').length).toBeGreaterThan(0);
    // 列表任何位置不出现凭据值
    expect(screen.queryByText('DIMLU_C2_SECRET')).toBeNull();
  });

  it('#42 测试按钮：ok:false + reason → 五分类人类可读文案（不显示 host/凭据）', async () => {
    testConnection.mockResolvedValue(ok({ ok: false, reason: 'allowlist_denied', latencyMs: 12 }));
    render(<ConnectionsPage appId="app-1" />);
    await screen.findByText('主库');
    fireEvent.click(screen.getByRole('button', { name: '测试连接 主库' }));
    const reasonLine = await screen.findByText(/目标不在访问白名单内：请求已被服务端拒绝。/);
    // reason 分类文案本身不携带 host/凭据（endpoint 在列表列展示是 #38 公开字段，与此无关）
    expect(reasonLine.textContent).not.toContain('db.internal');
  });

  it('#42 测试成功 → 连接正常 + latencyMs', async () => {
    testConnection.mockResolvedValue(ok({ ok: true, latencyMs: 87 }));
    render(<ConnectionsPage appId="app-1" />);
    await screen.findByText('主库');
    fireEvent.click(screen.getByRole('button', { name: '测试连接 主库' }));
    expect(await screen.findByText(/连接正常（87ms）/)).not.toBeNull();
  });

  it('删除确认弹层如实告知「引用它的查询/流程将在运行时报错」（无级联假承诺）', async () => {
    deleteConnection.mockResolvedValue(ok({ id: 'c-1' }));
    render(<ConnectionsPage appId="app-1" />);
    await screen.findByText('主库');
    fireEvent.click(screen.getByRole('button', { name: '删除连接 主库' }));
    expect(await screen.findByText(/引用它的查询\/流程将在运行时报错/)).not.toBeNull();
    fireEvent.click(screen.getByRole('button', { name: '确认删除' }));
    await waitFor(() => expect(deleteConnection).toHaveBeenCalledWith('app-1', 'c-1'));
  });

  it('二次删除 404 在弹层内兜底展示，不静默', async () => {
    deleteConnection.mockRejectedValue(new ApiClientError('NOT_FOUND', 404, '资源不存在', 'r', null));
    render(<ConnectionsPage appId="app-1" />);
    await screen.findByText('主库');
    fireEvent.click(screen.getByRole('button', { name: '删除连接 主库' }));
    fireEvent.click(await screen.findByRole('button', { name: '确认删除' }));
    expect(await screen.findByText('资源不存在')).not.toBeNull();
  });
});

describe('ConnectionFormDialog（凭据写后不可查看语义，AC-CN-09）', () => {
  it('新建：默认 env 引用模式；切换明文后固定文案「保存后不可查看，忘却只能重录」出现', async () => {
    render(
      <ConnectionFormDialog
        open
        editing={null}
        busy={false}
        issues={[]}
        error={null}
        onDismiss={() => {}}
        onSubmit={() => {}}
      />,
    );
    expect(screen.getByLabelText('凭据环境变量名')).not.toBeNull();
    // Base UI Select 的键盘路径：ArrowDown 打开并高亮首项，方向键走 ArrowDown，Enter 提交。
    const trigger = screen.getByRole('combobox', { name: '凭据方式' });
    fireEvent.keyDown(trigger, { key: 'ArrowDown', bubbles: true });
    fireEvent.keyDown(screen.getByRole('option', { name: '明文录入（服务端加密保管）' }), {
      key: 'Enter',
      bubbles: true,
    });
    expect(await screen.findByText('保存后不可查看，忘却只能重录。')).not.toBeNull();
    expect(screen.getByLabelText('明文凭据')).not.toBeNull();
  });

  it('编辑态：凭据默认留空（保持现有模式不变），不回显任何凭据值', async () => {
    render(
      <ConnectionFormDialog
        open
        editing={{
          id: 'c-1',
          name: '主库',
          kind: 'postgres',
          endpoint: 'postgres://db.internal:5432/app',
          credentialSource: 'encrypted',
          createdAt: '2026-12-01T00:00:00Z',
        }}
        busy={false}
        issues={[]}
        error={null}
        onDismiss={() => {}}
        onSubmit={() => {}}
      />,
    );
    expect(screen.getByText(/凭据来源：加密保管/)).not.toBeNull();
    // 默认 env 引用模式；env 输入留空 = 保持现有凭据不变（#40），且无任何凭据值回显
    const envInput = screen.getByLabelText('凭据环境变量名') as HTMLInputElement;
    expect(envInput.value).toBe('');
    const bodyText = document.body.textContent ?? '';
    expect(bodyText).not.toContain('secret-value-9');
  });

  it('sourceLabel 三值映射（未知来源不猜）', () => {
    expect(sourceLabel('env')).toBe('env 引用');
    expect(sourceLabel('encrypted')).toBe('加密保管');
    expect(sourceLabel(null)).toBe('未知来源');
  });
});
