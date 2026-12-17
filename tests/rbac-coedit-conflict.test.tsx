import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { CoEditConflictDialog } from '../src/editor/CoEditConflictDialog';
import { DraftRemoteDialogs } from '../src/editor/DraftConflictDialog';
import type { DraftConflictState } from '../packages/editor/draft-remote';
import type { ProjectStorage } from '../packages/editor/project-storage';

// P4-SPEC-RBAC §8.3：共编 PUT 409 → 二选一弹层（覆盖 / 让步），无自动行为、无对方身份、无三方合并。

const saveConflict: DraftConflictState = {
  code: 'REVISION_CONFLICT',
  currentVersion: 9,
  serverVersion: 9,
  origin: 'save',
};

afterEach(cleanup);

describe('CoEditConflictDialog（§8.3 二选一）', () => {
  it('文案基线「他人已保存新版本」，展示服务端最新版本', () => {
    render(
      <CoEditConflictDialog open currentVersion={9} onChoice={vi.fn()} />,
    );
    expect(screen.getByText(/他人已保存新版本/)).toBeTruthy();
    expect(screen.getByText('9')).toBeTruthy();
  });

  it('提供且仅提供覆盖/让步两个动作；无另存为新应用（AC-RBAC-27）', () => {
    render(
      <CoEditConflictDialog open currentVersion={9} onChoice={vi.fn()} />,
    );
    expect(screen.getByRole('button', { name: '以本地内容覆盖服务端版本' })).toBeTruthy();
    expect(screen.getByRole('button', { name: '让步并加载服务端最新版本' })).toBeTruthy();
    expect(screen.queryByRole('button', { name: '另存为新应用' })).toBeNull();
    expect(screen.getAllByRole('button').length).toBe(2);
  });

  it('覆盖直接回传 overwrite；让步先进入丢弃确认（不静默丢数据）', () => {
    const onChoice = vi.fn();
    render(<CoEditConflictDialog open currentVersion={9} onChoice={onChoice} />);
    fireEvent.click(screen.getByRole('button', { name: '以本地内容覆盖服务端版本' }));
    expect(onChoice).toHaveBeenLastCalledWith('overwrite');
    fireEvent.click(screen.getByRole('button', { name: '让步并加载服务端最新版本' }));
    expect(onChoice).toHaveBeenCalledTimes(1); // 让步未确认前不产生决策
    expect(screen.getByText(/将丢弃本地未保存的编辑/)).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: '继续编辑本地内容' }));
    expect(onChoice).toHaveBeenCalledTimes(1);
    expect(screen.queryByText(/将丢弃本地未保存的编辑/)).toBeNull();
  });

  it('确认让步后回传 yield；未提供 currentVersion 时提示版本未知', () => {
    const onChoice = vi.fn();
    const { unmount } = render(<CoEditConflictDialog open onChoice={onChoice} />);
    expect(screen.getByText('—')).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: '让步并加载服务端最新版本' }));
    fireEvent.click(screen.getByRole('button', { name: '确认让步并加载最新版本' }));
    expect(onChoice).toHaveBeenLastCalledWith('yield');
    unmount();
  });

  it('动作是原生可聚焦按钮（键盘可达）', () => {
    const onChoice = vi.fn();
    render(<CoEditConflictDialog open currentVersion={9} onChoice={onChoice} />);
    for (const name of ['以本地内容覆盖服务端版本', '让步并加载服务端最新版本']) {
      const button = screen.getByRole('button', { name }) as HTMLButtonElement;
      expect(button.tagName).toBe('BUTTON');
      expect(button.disabled).toBe(false);
      expect(button.tabIndex).toBeGreaterThanOrEqual(0);
    }
  });
});

describe('DraftRemoteDialogs 按 origin 分流', () => {
  function fakeProject(
    status: string,
    conflictState: DraftConflictState | null = null,
  ) {
    const listeners = new Set<() => void>();
    const snapshot = {
      document: {},
      status: 'saved',
      error: null,
      savedAt: null,
      protected: false,
      raw: null,
      session: 0,
      remote: {
        status,
        version: null,
        documentHash: null,
        conflict: conflictState,
        error: null,
      },
    };
    return {
      project: {
        subscribe: (listener: () => void) => {
          listeners.add(listener);
          return () => {
            listeners.delete(listener);
          };
        },
        getSnapshot: () => snapshot,
        resolveRemoteConflict: vi.fn(async () => true),
        confirmImport: vi.fn(async () => true),
        skipImport: vi.fn(),
      } as unknown as ProjectStorage,
    };
  }

  it('origin=save：共编弹层——覆盖重发（use-local），让步确认后加载最新（keep-server）', () => {
    const { project } = fakeProject('conflict', saveConflict);
    render(<DraftRemoteDialogs project={project} importKey="idem-1" />);
    expect(screen.getByText(/他人已保存新版本/)).toBeTruthy();
    expect(screen.queryByText('草稿版本冲突')).toBeNull(); // 三选一不出现
    expect(screen.queryByText('发现本地草稿')).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: '以本地内容覆盖服务端版本' }));
    expect(project.resolveRemoteConflict).toHaveBeenCalledWith('use-local');
    cleanup();

    const b = fakeProject('conflict', saveConflict);
    render(<DraftRemoteDialogs project={b.project} importKey="idem-1" />);
    fireEvent.click(screen.getByRole('button', { name: '让步并加载服务端最新版本' }));
    fireEvent.click(screen.getByRole('button', { name: '确认让步并加载最新版本' }));
    expect(b.project.resolveRemoteConflict).toHaveBeenLastCalledWith('keep-server');
  });

  it('origin=load 或缺省：既有三选一弹层行为不变（P1 §8.1 兼容）', () => {
    const loadConflict: DraftConflictState = {
      code: 'REVISION_CONFLICT',
      serverVersion: 7,
      serverHash: 'srv-hash-abc',
      localHash: 'local-hash-xyz',
    };
    const { project } = fakeProject('conflict', loadConflict);
    render(<DraftRemoteDialogs project={project} importKey="idem-1" />);
    expect(screen.getByText('草稿版本冲突')).toBeTruthy();
    expect(screen.queryByText(/他人已保存新版本/)).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: '另存为新应用' }));
    expect(project.resolveRemoteConflict).toHaveBeenCalledWith('new-app');
  });
});
