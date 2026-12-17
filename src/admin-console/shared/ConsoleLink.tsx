/**
 * console 内部导航链接（P4-SPEC-CONSOLE §3.1 canonical 路由）：应用内相对路径拼上
 * /:appId 前缀，pushState + popstate 事件驱动 App 路由重解析——与既有 RoutedWorkspace
 * 导航方式一致，不引入路由库。
 */
import type { MouseEvent } from 'react';

export function ConsoleLink({
  href,
  appId,
  children,
  ariaLabel,
}: {
  href: string;
  appId: string;
  children: React.ReactNode;
  ariaLabel?: string;
}) {
  const target = `/${encodeURIComponent(appId)}${href}`;
  const onClick = (event: MouseEvent<HTMLAnchorElement>) => {
    if (event.metaKey || event.ctrlKey || event.shiftKey || event.altKey || event.button !== 0)
      return;
    event.preventDefault();
    window.history.pushState({}, '', target);
    window.dispatchEvent(new PopStateEvent('popstate'));
  };
  return (
    <a href={target} onClick={onClick} aria-label={ariaLabel} className="admin-console-link">
      {children}
    </a>
  );
}
