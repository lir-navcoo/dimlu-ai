/**
 * 分页控件（P1 分页契约 {items,total,page,limit,hasMore} 的 UI 化）：
 * 上一页/下一页由 hasMore 与 page>1 显隐，不猜总数页数。
 */
import { Button } from '../../ui/primitives';

export function Pagination({
  page,
  hasMore,
  total,
  onPageChange,
}: {
  page: number;
  hasMore: boolean;
  total: number;
  onPageChange: (page: number) => void;
}) {
  return (
    <nav className="admin-console-pager" aria-label="分页">
      <span className="admin-console-pager-total">
        共 {total} 条 · 第 {page} 页
      </span>
      <Button
        variant="ghost"
        disabled={page <= 1}
        aria-label="上一页"
        onClick={() => onPageChange(page - 1)}
      >
        上一页
      </Button>
      <Button
        variant="ghost"
        disabled={!hasMore}
        aria-label="下一页"
        onClick={() => onPageChange(page + 1)}
      >
        下一页
      </Button>
    </nav>
  );
}
