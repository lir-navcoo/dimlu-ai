/**
 * 数据行详情弹层（P4-SPEC-CONSOLE §4.2，详情 = 弹层，主理人 §12-4 拍板 A）：
 * 只读展示行元信息与 data JSON；编辑走独立表单弹层。
 */
import { Dialog } from '@base-ui/react/dialog';
import { Button } from '../../ui/primitives';
import { formatTime } from '../shared/format';
import type { DataRowView } from '../types';

export function RowDetailDialog({
  row,
  onDismiss,
}: {
  row: DataRowView | null;
  onDismiss: () => void;
}) {
  if (!row) return null;
  return (
    <Dialog.Root open onOpenChange={(next) => !next && onDismiss()}>
      <Dialog.Portal>
        <Dialog.Backdrop className="material-modal-backdrop" />
        <Dialog.Popup
          className="material-modal admin-console-dialog"
          aria-label={`数据行详情 ${row.id}`}
        >
          <header>
            <Dialog.Title>数据行详情</Dialog.Title>
            <p className="admin-console-note">
              id <code>{row.id}</code> · 版本 {row.version} · 创建 {formatTime(row.createdAt)} · 更新{' '}
              {formatTime(row.updatedAt)}
            </p>
          </header>
          <div className="material-modal-body">
            <pre className="admin-console-json-preview">{JSON.stringify(row.data, null, 2)}</pre>
          </div>
          <footer>
            <Button variant="ghost" onClick={onDismiss} aria-label="关闭详情">
              关闭
            </Button>
          </footer>
        </Dialog.Popup>
      </Dialog.Portal>
    </Dialog.Root>
  );
}
