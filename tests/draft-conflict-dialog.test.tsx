import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import {
  DraftConflictDialog,
  LocalImportDialog,
  DraftRemoteDialogs,
} from '../src/editor/DraftConflictDialog';
import type { DraftConflictState } from '../packages/editor/draft-remote';
import type { ProjectStorage } from '../packages/editor/project-storage';

const conflict: DraftConflictState = {
  code: 'REVISION_CONFLICT',
  serverVersion: 7,
  serverHash: 'srv-hash-abc',
  localHash: 'local-hash-xyz',
};

afterEach(cleanup);

describe('DraftConflictDialog', () => {
  it('shows serverVersion/serverHash/localHash for the user to judge', () => {
    render(
      <DraftConflictDialog open conflict={conflict} onChoice={vi.fn()} />,
    );
    expect(screen.getByText('草稿版本冲突')).toBeTruthy();
    expect(screen.getByText('7')).toBeTruthy();
    expect(screen.getByText('srv-hash-abc')).toBeTruthy();
    expect(screen.getByText('local-hash-xyz')).toBeTruthy();
  });

  it('uses a placeholder when hashes are missing', () => {
    render(
      <DraftConflictDialog open conflict={{ code: 'REVISION_CONFLICT' }} onChoice={vi.fn()} />,
    );
    expect(screen.getAllByText('—').length).toBeGreaterThanOrEqual(3);
  });

  it('each of the three buttons triggers the matching decision API', () => {
    const onChoice = vi.fn();
    const { unmount } = render(
      <DraftConflictDialog open conflict={conflict} onChoice={onChoice} />,
    );
    fireEvent.click(screen.getByRole('button', { name: '用本地覆盖' }));
    expect(onChoice).toHaveBeenLastCalledWith('use-local');
    fireEvent.click(screen.getByRole('button', { name: '保留服务端' }));
    expect(onChoice).toHaveBeenLastCalledWith('keep-server');
    fireEvent.click(screen.getByRole('button', { name: '另存为新应用' }));
    expect(onChoice).toHaveBeenLastCalledWith('new-app');
    expect(onChoice).toHaveBeenCalledTimes(3);
    unmount();
  });

  it('is keyboard operable: choices are native focusable buttons in tab order', () => {
    const onChoice = vi.fn();
    render(<DraftConflictDialog open conflict={conflict} onChoice={onChoice} />);
    const buttons = [
      screen.getByRole('button', { name: '用本地覆盖' }),
      screen.getByRole('button', { name: '保留服务端' }),
      screen.getByRole('button', { name: '另存为新应用' }),
    ];
    // 原生 <button> 天然支持 Tab 聚焦与 Enter/Space 激活；jsdom 不合成按键点击，
    // 因此校验「真实可聚焦按钮」这一键盘可达前提，并对聚焦元素触发激活。
    for (const button of buttons) {
      expect(button.tagName).toBe('BUTTON');
      expect((button as HTMLButtonElement).disabled).toBe(false);
      expect((button as HTMLButtonElement).tabIndex).toBeGreaterThanOrEqual(0);
    }
    buttons[1].focus();
    expect(document.activeElement).toBe(buttons[1]);
    fireEvent.click(document.activeElement!);
    expect(onChoice).toHaveBeenLastCalledWith('keep-server');
  });
});

describe('LocalImportDialog', () => {
  it('prompts upload and routes confirm/skip correctly', () => {
    const onConfirm = vi.fn();
    const onSkip = vi.fn();
    render(<LocalImportDialog open onConfirm={onConfirm} onSkip={onSkip} />);
    expect(screen.getByText('发现本地草稿')).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: '上传到服务端' }));
    expect(onConfirm).toHaveBeenCalledTimes(1);
    fireEvent.click(screen.getByRole('button', { name: '暂不上传' }));
    expect(onSkip).toHaveBeenCalledTimes(1);
  });
});

describe('DraftRemoteDialogs (session mount)', () => {
  function fakeProject(status: string, conflictState: DraftConflictState | null = null) {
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
          return () => listeners.delete(listener);
        },
        getSnapshot: () => snapshot,
        resolveRemoteConflict: vi.fn(async () => true),
        confirmImport: vi.fn(async () => true),
        skipImport: vi.fn(),
      } as unknown as ProjectStorage,
      snapshot,
    };
  }

  it('opens the conflict dialog and calls resolveRemoteConflict with the chosen API', () => {
    const { project } = fakeProject('conflict', conflict);
    const onNewApp = vi.fn();
    render(
      <DraftRemoteDialogs project={project} importKey="idem-1" onNewApp={onNewApp} />,
    );
    fireEvent.click(screen.getByRole('button', { name: '用本地覆盖' }));
    expect(project.resolveRemoteConflict).toHaveBeenCalledWith('use-local');
  });

  it('opens the import prompt and calls confirmImport/skipImport', () => {
    const a = fakeProject('import-pending');
    const { unmount } = render(
      <DraftRemoteDialogs project={a.project} importKey="idem-stable" />,
    );
    fireEvent.click(screen.getByRole('button', { name: '上传到服务端' }));
    expect(a.project.confirmImport).toHaveBeenCalledWith('idem-stable');
    unmount();

    const b = fakeProject('import-pending');
    render(<DraftRemoteDialogs project={b.project} importKey="idem-stable" />);
    fireEvent.click(screen.getByRole('button', { name: '暂不上传' }));
    expect(b.project.skipImport).toHaveBeenCalledTimes(1);
  });

  it('renders nothing when remote is idle', () => {
    const { project } = fakeProject('off');
    render(<DraftRemoteDialogs project={project} importKey="idem-1" />);
    expect(screen.queryByText('草稿版本冲突')).toBeNull();
    expect(screen.queryByText('发现本地草稿')).toBeNull();
  });
});
