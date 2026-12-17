import { useEffect, useSyncExternalStore } from 'react';
import { Dialog } from '@base-ui/react/dialog';
import { AlertTriangle, Plus, Server, Upload } from 'lucide-react';
import { Button } from '../ui/primitives';
import type { ProjectStorage } from '../../packages/editor/project-storage';
import type { ConflictChoice, DraftConflictState } from '../../packages/editor/draft-remote';
import { CoEditConflictDialog, type CoEditConflictChoice } from './CoEditConflictDialog';
import './draft-conflict.css';

/** 冲突三选一（P1-SPEC §8.1）：绝不自动覆盖，由用户显式决定。 */
export function DraftConflictDialog({
  open,
  conflict,
  onChoice,
}: {
  open: boolean;
  conflict: DraftConflictState | null;
  onChoice: (choice: ConflictChoice) => void;
}) {
  const version = conflict?.serverVersion ?? conflict?.currentVersion;
  return (
    <Dialog.Root open={open}>
      <Dialog.Portal>
        <Dialog.Backdrop className="material-modal-backdrop" />
        <Dialog.Popup
          className="material-modal draft-conflict-dialog"
          aria-label="草稿版本冲突"
        >
          <header>
            <Dialog.Title>
              <AlertTriangle size={18} aria-hidden="true" />
              草稿版本冲突
            </Dialog.Title>
            <p>服务端草稿与本地草稿不一致。请选择处理方式，系统不会自动覆盖任何一方。</p>
          </header>
          <div className="material-modal-body">
            <dl className="draft-conflict-hashes">
              <div>
                <dt>服务端版本</dt>
                <dd>{version === undefined ? '—' : version}</dd>
              </div>
              <div>
                <dt>服务端哈希</dt>
                <dd>{conflict?.serverHash ?? '—'}</dd>
              </div>
              <div>
                <dt>本地哈希</dt>
                <dd>{conflict?.localHash ?? '—'}</dd>
              </div>
            </dl>
          </div>
          <footer>
            <Button
              variant="primary"
              aria-label="用本地覆盖"
              onClick={() => onChoice('use-local')}
            >
              <Upload size={15} aria-hidden="true" />
              用本地覆盖
            </Button>
            <Button aria-label="保留服务端" onClick={() => onChoice('keep-server')}>
              <Server size={15} aria-hidden="true" />
              保留服务端
            </Button>
            <Button variant="ghost" aria-label="另存为新应用" onClick={() => onChoice('new-app')}>
              <Plus size={15} aria-hidden="true" />
              另存为新应用
            </Button>
          </footer>
        </Dialog.Popup>
      </Dialog.Portal>
    </Dialog.Root>
  );
}

/** 一次性导入提示（P1-SPEC §8.5）：本地有未迁移草稿时询问是否上传。 */
export function LocalImportDialog({
  open,
  onConfirm,
  onSkip,
}: {
  open: boolean;
  onConfirm: () => void;
  onSkip: () => void;
}) {
  return (
    <Dialog.Root open={open}>
      <Dialog.Portal>
        <Dialog.Backdrop className="material-modal-backdrop" />
        <Dialog.Popup className="material-modal" aria-label="发现本地草稿">
          <header>
            <Dialog.Title>发现本地草稿</Dialog.Title>
            <p>检测到本地草稿尚未上传到服务端，是否现在上传？本地草稿会保留为离线缓存。</p>
          </header>
          <footer>
            <Button variant="primary" aria-label="上传到服务端" onClick={onConfirm}>
              <Upload size={15} aria-hidden="true" />
              上传到服务端
            </Button>
            <Button variant="ghost" aria-label="暂不上传" onClick={onSkip}>
              暂不上传
            </Button>
          </footer>
        </Dialog.Popup>
      </Dialog.Portal>
    </Dialog.Root>
  );
}

/**
 * 会话层挂载点：订阅 ProjectStorage 快照，把 remote 状态映射到两个弹窗。
 * 所有选择都回调 storage 的决策 API；不自动覆盖（runtime-defensive §三）。
 */
export function DraftRemoteDialogs({
  project,
  importKey,
  onNewApp,
  onImportResolved,
}: {
  project: ProjectStorage;
  importKey: string;
  onNewApp?: () => void;
  onImportResolved?: () => void;
}) {
  const snapshot = useSyncExternalStore(
    project.subscribe,
    project.getSnapshot,
    project.getSnapshot,
  );
  const remote = snapshot.remote;
  const conflict = remote.status === 'conflict' ? remote.conflict : null;
  // 共编 PUT 的 409（§8.3，origin='save'）→ 二选一弹层；引导/导入的 409 → 既有三选一弹层。
  const coEditConflict = conflict?.origin === 'save' ? conflict : null;
  const importConflict = conflict && conflict.origin !== 'save' ? conflict : null;
  const importPending = remote.status === 'import-pending';

  // 冲突/导入提示出现时把焦点交给弹窗首个按钮，键盘可直接操作（可访问性底线）。
  useEffect(() => {
    if (!conflict && !importPending) return;
    queueMicrotask(() => {
      window.document
        .querySelector<HTMLElement>('.draft-conflict-dialog footer button, [aria-label="上传到服务端"]')
        ?.focus();
    });
  }, [conflict, importPending]);

  const choose = (choice: ConflictChoice) => {
    if (choice === 'new-app') {
      void project.resolveRemoteConflict('new-app');
      onNewApp?.();
      return;
    }
    void project.resolveRemoteConflict(choice);
  };

  // 二选一（§8.3）：覆盖 = 以 currentVersion 重发本地内容（显式覆盖自负其责）；
  // 让步 = 丢弃本地编辑、加载服务端最新（弹层内已含丢弃确认）。
  const chooseCoEdit = (choice: CoEditConflictChoice) => {
    void project.resolveRemoteConflict(choice === 'overwrite' ? 'use-local' : 'keep-server');
  };

  return (
    <>
      <CoEditConflictDialog
        open={!!coEditConflict}
        currentVersion={coEditConflict?.currentVersion ?? coEditConflict?.serverVersion}
        onChoice={chooseCoEdit}
      />
      <DraftConflictDialog open={!!importConflict} conflict={importConflict} onChoice={choose} />
      <LocalImportDialog
        open={importPending}
        onConfirm={() => {
          void project.confirmImport(importKey).then((saved) => {
            if (saved) onImportResolved?.();
          });
        }}
        onSkip={() => project.skipImport()}
      />
    </>
  );
}
