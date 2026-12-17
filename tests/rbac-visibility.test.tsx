import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import App from '../src/App';
import { ApplicationDirectory } from '../packages/editor/application-directory';
import type { ProjectStorageAdapter } from '../packages/editor/project-storage';
import type { ProjectStorage, ProjectStorageSnapshot } from '../packages/editor/project-storage';
import { purchaseManagementExample } from '../src/purchase-management-example';
import { registry } from '../src/materials';
import { ApplicationDirectoryHome } from '../src/editor/ApplicationDirectoryHome';
import { ProjectMenu } from '../src/editor/ProjectMenu';
import { EditorSessionProvider } from '../src/editor/session';
import { ForbiddenNotice } from '../src/ui/permissions';
import {
  clearAccessToken,
  notifyForbidden,
  resetAuthRoleForTests,
  setAuthRole,
} from '../src/api/auth-token';

// P4-SPEC-RBAC §9：权限可见性触点（非安全边界）——viewer 只读/无管理入口；
// role 未知（env 模式恒空）时全部 UI 零影响。403 统一兜底提示。

function memoryStorage(seed: Record<string, string> = {}) {
  const data = new Map(Object.entries(seed));
  const adapter: ProjectStorageAdapter = {
    getItem: (key) => data.get(key) ?? null,
    setItem: (key, value) => void data.set(key, value),
  };
  return adapter;
}

function fakeSnapshot(): ProjectStorageSnapshot {
  return {
    document: {} as ProjectStorageSnapshot['document'],
    status: 'saved',
    error: null,
    savedAt: null,
    protected: false,
    raw: null,
    session: 0,
    remote: { status: 'off', version: null, documentHash: null, conflict: null, error: null },
  } as unknown as ProjectStorageSnapshot;
}

function fakeProject(): ProjectStorage {
  return {
    subscribe: () => () => {},
    getSnapshot: fakeSnapshot,
    flush: vi.fn(() => true),
    retry: vi.fn(),
    reset: vi.fn(),
    confirmReplacement: vi.fn(),
  } as unknown as ProjectStorage;
}

beforeEach(() => {
  resetAuthRoleForTests();
  clearAccessToken();
});
afterEach(cleanup);

describe('应用目录 viewer 门控（§9 viewer 无管理入口）', () => {
  const noop = {
    onSelect: vi.fn(),
    onBeforeCreate: vi.fn(),
    onDuplicate: vi.fn((appId: string) => appId),
    onDelete: vi.fn(),
  };

  /** 两个应用的目录：删除按钮不受「仅剩一个应用」既有规则影响。 */
  function directoryWithTwoApps() {
    const directory = new ApplicationDirectory(memoryStorage(), registry, purchaseManagementExample);
    directory.createApplication();
    return directory;
  }

  /** 断言目录内全部同名按钮的禁用态一致（两个应用 → 复制/删除各两张）。 */
  function expectButtons(name: string, disabled: boolean) {
    for (const button of screen.getAllByRole('button', { name })) {
      expect((button as HTMLButtonElement).disabled).toBe(disabled);
    }
  }

  it('role 未知（env 模式）：新建/复制/删除全部可用，零影响', () => {
    render(<ApplicationDirectoryHome directory={directoryWithTwoApps()} {...noop} />);
    for (const name of ['新建空白应用', '复制', '删除']) expectButtons(name, false);
  });

  it('viewer：新建/复制/删除禁用（禁用态优先于隐藏），继续搭建仍可用', () => {
    setAuthRole('viewer');
    render(<ApplicationDirectoryHome directory={directoryWithTwoApps()} {...noop} />);
    for (const name of ['新建空白应用', '复制', '删除']) expectButtons(name, true);
    expect((screen.getByRole('button', { name: '继续搭建' }) as HTMLButtonElement).disabled).toBe(
      false,
    );
  });

  it('editor：目录管理入口不受限（契约仅收 viewer）', () => {
    setAuthRole('editor');
    render(<ApplicationDirectoryHome directory={directoryWithTwoApps()} {...noop} />);
    expect((screen.getByRole('button', { name: '新建空白应用' }) as HTMLButtonElement).disabled).toBe(
      false,
    );
  });
});

describe('服务端草稿入口 viewer 门控（draft:write）', () => {
  function renderMenu(props: Partial<Parameters<typeof ProjectMenu>[0]> = {}) {
    const utils = render(
      <EditorSessionProvider>
        <ProjectMenu project={fakeProject()} snapshot={fakeSnapshot()} {...props} />
      </EditorSessionProvider>,
    );
    // Base UI Menu 的弹层随开随挂：先点开「本地项目菜单」再断言菜单项。
    fireEvent.click(screen.getByRole('button', { name: '本地项目菜单' }));
    return utils;
  }

  it('role 未知：保存到服务端草稿可用（env 模式零影响）', () => {
    renderMenu({ onSaveRemoteDraft: async () => {} });
    // Base UI Menu.Item 禁用态 = aria-disabled（clipboard-ui.test 先例）。
    expect(screen.getByRole('menuitem', { name: '保存到服务端草稿' }).getAttribute('aria-disabled')).not.toBe('true');
    expect(screen.getByRole('menuitem', { name: '立即保存项目' }).getAttribute('aria-disabled')).not.toBe('true');
  });

  it('viewer：菜单入口仍在，服务端草稿写入禁用（禁用态优先于隐藏）', () => {
    setAuthRole('viewer');
    // ProjectMenu 是哑组件：门控值由 Workbench 的 useViewerReadOnly 传入（role→prop 判定已单测）。
    renderMenu({ onSaveRemoteDraft: async () => {}, remoteSaveDisabled: true });
    expect(screen.getByRole('menuitem', { name: '保存到服务端草稿' }).getAttribute('aria-disabled')).toBe('true');
    expect(screen.getByRole('menuitem', { name: '立即保存项目' }).getAttribute('aria-disabled')).not.toBe('true');
  });
});

describe('ForbiddenNotice（§6.3/§8.3 403 统一兜底）', () => {
  it('无 403 事件时不渲染；viewer 文案按契约提示只读角色', () => {
    render(<ForbiddenNotice />);
    expect(screen.queryByRole('alert')).toBeNull();
    cleanup();

    setAuthRole('viewer');
    notifyForbidden('draft:write');
    render(<ForbiddenNotice />);
    expect(screen.getByRole('alert').textContent).toContain('当前账号为只读角色');
    fireEvent.click(screen.getByRole('button', { name: '关闭无权限提示' }));
    expect(screen.queryByRole('alert')).toBeNull();
  });

  it('非 viewer：提示权限不足并指名权限点（403 体仅含权限点，不含角色）', () => {
    setAuthRole('editor');
    notifyForbidden('release:publish');
    render(<ForbiddenNotice />);
    const alert = screen.getByRole('alert');
    expect(alert.textContent).toContain('权限不足');
    expect(alert.textContent).toContain('release:publish');
    expect(alert.textContent).not.toContain('editor');
  });
});

describe('App 挂载走查（§9 编辑器只读 + 发布入口）', () => {
  /** Base UI Menu.Item 渲染 div：禁用态仅以 aria-disabled="true" 体现（clipboard-ui.test 先例）。 */
  function publishEntryDisabled(): boolean {
    const el = screen.getByRole('menuitem', { name: /发布应用/ });
    return el.getAttribute('aria-disabled') === 'true' || (el as HTMLButtonElement).disabled === true;
  }

  function openAppMenuAndAssertPublish(disabled: boolean) {
    fireEvent.click(screen.getByRole('button', { name: /当前应用菜单/ }));
    expect(publishEntryDisabled()).toBe(disabled);
  }

  it('role 未知（env 模式）：编辑与发布入口全部可用，零影响', async () => {
    render(<App />);
    await screen.findByRole('button', { name: '编辑模式' });
    expect((screen.getByRole('button', { name: '编辑模式' }) as HTMLButtonElement).disabled).toBe(false);
    openAppMenuAndAssertPublish(false);
  });

  it('viewer：编辑按钮禁用（共享稿可看不可编），发布入口禁用', async () => {
    setAuthRole('viewer');
    render(<App />);
    await screen.findByRole('button', { name: '编辑模式' });
    expect((screen.getByRole('button', { name: '编辑模式' }) as HTMLButtonElement).disabled).toBe(true);
    openAppMenuAndAssertPublish(true);
  });

  it('editor：编辑与发布可用（release:publish 裁定值放宽 editor）', async () => {
    setAuthRole('editor');
    render(<App />);
    await screen.findByRole('button', { name: '编辑模式' });
    expect((screen.getByRole('button', { name: '编辑模式' }) as HTMLButtonElement).disabled).toBe(false);
    openAppMenuAndAssertPublish(false);
  });
});
