/**
 * 数据行冲突二选一弹层（P4-SPEC-CONSOLE §4.2，复用 C4 §8.3 语义——全项目冲突 UX 唯一形态）：
 * 编辑提交收到 409 REVISION_CONFLICT + currentVersion 时仅提供
 * 「覆盖（以 currentVersion 重发本地内容）/ 让步（丢弃本地编辑，加载服务端最新）」。
 * 无自动重试、无静默覆盖。弹层形态与 editor/CoEditConflictDialog 同款（AC-CN-05）。
 */
import { useEffect, useRef, useState } from 'react';
import { Dialog } from '@base-ui/react/dialog';
import { AlertTriangle, Upload } from 'lucide-react';
import { Button } from '../../ui/primitives';

export type ConflictChoice = 'overwrite' | 'yield';

export function RowConflictDialog({
  open,
  currentVersion,
  onChoice,
}: {
  open: boolean;
  currentVersion?: number;
  onChoice: (choice: ConflictChoice) => void;
}) {
  const [confirmingYield, setConfirmingYield] = useState(false);
  const primaryButton = useRef<HTMLButtonElement>(null);

  // 弹层关闭或切换确认步时复位，避免下次打开停留在丢弃确认态（与共编弹层同纪律）。
  useEffect(() => {
    if (!open) setConfirmingYield(false);
  }, [open]);

  // 冲突出现时把焦点交给首个动作按钮，键盘可直接操作（可访问性底线）。
  useEffect(() => {
    if (!open || confirmingYield) return;
    queueMicrotask(() => primaryButton.current?.focus());
  }, [open, confirmingYield]);

  return (
    <Dialog.Root open={open}>
      <Dialog.Portal>
        <Dialog.Backdrop className="material-modal-backdrop" />
        <Dialog.Popup
          className="material-modal draft-conflict-dialog co-edit-conflict-dialog"
          aria-label="数据行已被他人更新"
        >
          <header>
            <Dialog.Title>
              <AlertTriangle size={18} aria-hidden="true" />
              数据行已被他人更新
            </Dialog.Title>
            <p>他人已保存新版本。请选择处理方式，系统不会自动覆盖任何一方。</p>
          </header>
          <div className="material-modal-body">
            {confirmingYield ? (
              <p role="alert" className="co-edit-yield-confirm">
                将丢弃本地未保存的编辑，并加载服务端最新版本（
                {currentVersion === undefined ? '版本未知' : `版本 ${currentVersion}`}）。
                此操作无法撤销，确定让步吗？
              </p>
            ) : (
              <dl className="draft-conflict-hashes">
                <div>
                  <dt>服务端最新版本</dt>
                  <dd>{currentVersion === undefined ? '—' : currentVersion}</dd>
                </div>
                <div>
                  <dt>本地内容</dt>
                  <dd>尚未保存的编辑将按你的选择处理</dd>
                </div>
              </dl>
            )}
          </div>
          <footer>
            {confirmingYield ? (
              <>
                <Button
                  variant="danger"
                  aria-label="确认让步并加载最新版本"
                  onClick={() => onChoice('yield')}
                >
                  确认让步
                </Button>
                <Button
                  variant="ghost"
                  aria-label="继续编辑本地内容"
                  onClick={() => setConfirmingYield(false)}
                >
                  继续编辑
                </Button>
              </>
            ) : (
              <>
                <Button
                  ref={primaryButton}
                  variant="primary"
                  aria-label="以本地内容覆盖服务端版本"
                  onClick={() => onChoice('overwrite')}
                >
                  <Upload size={15} aria-hidden="true" />
                  覆盖
                </Button>
                <Button aria-label="让步并加载服务端最新版本" onClick={() => setConfirmingYield(true)}>
                  让步
                </Button>
              </>
            )}
          </footer>
        </Dialog.Popup>
      </Dialog.Portal>
    </Dialog.Root>
  );
}
