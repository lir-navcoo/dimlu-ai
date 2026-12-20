/**
 * C6 console 共享状态组件（P4-SPEC-CONSOLE §7.4/§5.2）：加载/空/错误三态齐备；
 * env 模式 404 显式提示「数据管理面需要 jwt 用户态」，不渲染假空表（AC-CN-12）。
 * 无 emoji；错误态给具体动作建议；样式复用既有 ui-* 类与 tailwind 工具类。
 */
import { Button, Select } from '../../ui/primitives';
import { ApiClientError } from '../../api/client';
import type { ReactNode } from 'react';

/** 列表加载态：骨架行，不放角落。 */
export function LoadingRows({ label = '加载中…' }: { label?: string }) {
  return (
    <div className="admin-console-state" role="status">
      {label}
    </div>
  );
}

export function EmptyBlock({ children }: { children: ReactNode }) {
  return <div className="admin-console-state">{children}</div>;
}

/**
 * 错误态：统一信封 message + issues 展示；env 模式（console 数据端点 404 守卫）
 * 显式提示需要 jwt 用户态并停止请求循环——不伪装空表（AC-CN-12）。
 */
export function ErrorBlock({
  error,
  onRetry,
  onDismiss,
  issues,
}: {
  error: unknown;
  onRetry?: () => void;
  onDismiss?: () => void;
  issues?: { path: string; code: string; message: string }[];
}) {
  const notFound = error instanceof ApiClientError && error.httpStatus === 404;
  const message = error instanceof Error ? error.message : String(error);
  return (
    <div className="admin-console-state admin-console-error" role="alert">
      <p>{notFound ? '数据管理面需要 jwt 用户态：服务端当前不可用该数据面（env 模式或资源不存在）。' : message}</p>
      {issues && issues.length > 0 && (
        <ul>
          {issues.map((issue, index) => (
            <li key={index}>
              <code>{issue.path}</code> {issue.message}
            </li>
          ))}
        </ul>
      )}
      {onRetry && (
        <Button variant="ghost" onClick={onRetry} aria-label="重试加载">
          重试
        </Button>
      )}
      {onDismiss && (
        <Button variant="ghost" onClick={onDismiss} aria-label="关闭错误提示">
          关闭
        </Button>
      )}
    </div>
  );
}

/** 422/400 issues 就地标注（AC-CN-06：不静默忽略，保留筛选行供修正）。 */
export function IssuesList({ issues }: { issues: { path: string; code: string; message: string }[] }) {
  if (!issues.length) return null;
  return (
    <ul className="admin-console-issues" role="alert">
      {issues.map((issue, index) => (
        <li key={index}>
          <code>{issue.path}</code> {issue.message}
        </li>
      ))}
    </ul>
  );
}

/** 操作结果即时提示（变更操作即时生效，§6.1）；比面板活得久的调用方负责挂载。 */
export function ActionNotice({ notice, onDismiss }: { notice: string | null; onDismiss: () => void }) {
  if (!notice) return null;
  return (
    <div className="admin-console-state" role="status">
      {notice}
      <Button variant="ghost" onClick={onDismiss} aria-label="关闭提示">
        关闭
      </Button>
    </div>
  );
}

/** viewer 只读态提示（§4.2：写入口隐藏 + 行内只读态文案）。 */
export function ReadOnlyNote() {
  return (
    <p className="admin-console-note" role="note">
      当前账号为只读角色，仅可查看。
    </p>
  );
}

/** 分页大小选择：服务端 limit≤100 约束，UI 不提供越界选项。 */
export function LimitSelect({
  value,
  onChange,
}: {
  value: number;
  onChange: (limit: number) => void;
}) {
  return (
    <Select
      value={String(value)}
      onValueChange={(next) => onChange(Number(next))}
      aria-label="每页行数"
      className="admin-console-limit"
    >
      <option value="20">20 条/页</option>
      <option value="50">50 条/页</option>
      <option value="100">100 条/页</option>
    </Select>
  );
}
