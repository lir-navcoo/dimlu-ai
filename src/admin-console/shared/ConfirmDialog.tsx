/**
 * 通用确认弹层（删除/摘除共用）：Base UI Dialog，ESC/焦点陷阱由既有先例承担。
 * 文案由调用方给全（不共享占位文案），确认后不自动重试。
 */
import { useEffect, useRef } from 'react';
import { Dialog } from '@base-ui/react/dialog';
import { AlertTriangle } from 'lucide-react';
import { Button } from '../../ui/primitives';

export function ConfirmDialog({
  open,
  title,
  body,
  confirmLabel,
  busy = false,
  error,
  onConfirm,
  onCancel,
}: {
  open: boolean;
  title: string;
  body: React.ReactNode;
  confirmLabel: string;
  busy?: boolean;
  error?: string | null;
  onConfirm: () => void;
  onCancel: () => void;
}) {
  const primaryButton = useRef<HTMLButtonElement>(null);
  useEffect(() => {
    if (!open) return;
    queueMicrotask(() => primaryButton.current?.focus());
  }, [open]);
  return (
    <Dialog.Root open={open} onOpenChange={(next) => !next && onCancel()}>
      <Dialog.Portal>
        <Dialog.Backdrop className="material-modal-backdrop" />
        <Dialog.Popup className="material-modal admin-console-dialog" aria-label={title}>
          <header>
            <Dialog.Title>
              <AlertTriangle size={18} aria-hidden="true" />
              {title}
            </Dialog.Title>
          </header>
          <div className="material-modal-body">{body}</div>
          {error && (
            <p className="admin-console-dialog-error" role="alert">
              {error}
            </p>
          )}
          <footer>
            <Button ref={primaryButton} variant="danger" disabled={busy} onClick={onConfirm}>
              {busy ? '处理中…' : confirmLabel}
            </Button>
            <Button variant="ghost" disabled={busy} onClick={onCancel} aria-label="取消操作">
              取消
            </Button>
          </footer>
        </Dialog.Popup>
      </Dialog.Portal>
    </Dialog.Root>
  );
}
