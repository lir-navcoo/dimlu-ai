/**
 * 数据行列表表格（P4-SPEC-CONSOLE §4.1）：#23 行渲染 + 分页；
 * viewer 只读态隐藏行内写操作（AC-CN-04）。
 */
import { Button } from '../../ui/primitives';
import { Pencil, Trash2 } from 'lucide-react';
import { Pagination } from '../shared/Pagination';
import { formatTime } from '../shared/format';
import type { DataRowView } from '../types';

export function RowsTable({
  items,
  total,
  page,
  hasMore,
  viewerReadOnly,
  onPageChange,
  onDetail,
  onEdit,
  onDelete,
}: {
  items: DataRowView[];
  total: number;
  page: number;
  hasMore: boolean;
  viewerReadOnly: boolean;
  onPageChange: (page: number) => void;
  onDetail: (row: DataRowView) => void;
  onEdit: (row: DataRowView) => void;
  onDelete: (row: DataRowView) => void;
}) {
  return (
    <>
      <table className="admin-console-table">
        <thead>
          <tr>
            <th scope="col">id</th>
            <th scope="col">版本</th>
            <th scope="col">创建时间</th>
            <th scope="col">更新时间</th>
            <th scope="col">操作</th>
          </tr>
        </thead>
        <tbody>
          {items.map((row) => (
            <tr key={row.id}>
              <td>
                <code>{row.id}</code>
              </td>
              <td>{row.version}</td>
              <td>{formatTime(row.createdAt)}</td>
              <td>{formatTime(row.updatedAt)}</td>
              <td className="admin-console-row-actions">
                <Button variant="ghost" onClick={() => onDetail(row)} aria-label={`查看数据行 ${row.id}`}>
                  详情
                </Button>
                {!viewerReadOnly && (
                  <>
                    <Button variant="ghost" onClick={() => onEdit(row)} aria-label={`编辑数据行 ${row.id}`}>
                      <Pencil size={13} aria-hidden="true" />
                      编辑
                    </Button>
                    <Button variant="ghost" onClick={() => onDelete(row)} aria-label={`删除数据行 ${row.id}`}>
                      <Trash2 size={13} aria-hidden="true" />
                      删除
                    </Button>
                  </>
                )}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
      <Pagination page={page} hasMore={hasMore} total={total} onPageChange={onPageChange} />
    </>
  );
}
