/**
 * C6 数据后台入口（P4-SPEC-CONSOLE §3/§7.1）：只装配（路由解析 + appKey→UUID + 导航壳），
 * 页面按需分包。整体经 App.tsx lazy 加载进 admin-console 独立 chunk（§7.2），
 * 不进运行时首屏预算；编辑器 shell 零感知。
 */
import { useEffect, useState } from 'react';
import { resolveRoute, type ResolvedRoute } from '../router';
import { AppIdentityMissingError, defaultAppIdentityStore } from '../api/app-identity';
import { useAuthRole } from '../ui/permissions';
import { ConsoleLink } from './shared/ConsoleLink';
import './admin-console.css';
import { DataModelsPage, DataQuerySection } from './data/ModelsPage';
import { RowsPage } from './data/RowsPage';
import { MembersPage } from './members/MembersPage';
import { ConnectionsPage } from './connections/ConnectionsPage';
import { FlowRunsPage } from './runs/FlowRunsPage';

const CONSOLE_ROUTE_IDS = new Set([
  'appAdmin.data',
  'appAdmin.dataModel',
  'appAdmin.members',
  'appAdmin.connections',
  'appAdmin.flowList',
  'appAdmin.flow',
]);

const NAV_ITEMS = [
  { routeId: 'appAdmin.data', path: '/admin/data', label: '数据' },
  { routeId: 'appAdmin.connections', path: '/admin/connections', label: '连接' },
  { routeId: 'appAdmin.flowList', path: '/admin/flows', label: '运行历史' },
  // 成员管理入口按租户级 admin 显隐（§3.2/§6.1）；app 级差异以 403 修正，不做第二套判定。
  { routeId: 'appAdmin.members', path: '/admin/members', label: '成员', adminOnly: true },
] as const;

export default function AdminConsoleHost() {
  const [match, setMatch] = useState<ResolvedRoute | null>(() => {
    const resolved = resolveRoute(window.location);
    return resolved.id !== 'error.notFound' && CONSOLE_ROUTE_IDS.has(resolved.id) ? resolved : null;
  });
  useEffect(() => {
    const update = () => {
      const resolved = resolveRoute(window.location);
      setMatch(resolved.id !== 'error.notFound' && CONSOLE_ROUTE_IDS.has(resolved.id) ? resolved : null);
    };
    window.addEventListener('popstate', update);
    return () => window.removeEventListener('popstate', update);
  }, []);

  if (!match) return null;
  const appKey = match.params['appId'] ?? '';
  return <ConsoleShell match={match} appKey={appKey} />;
}

function ConsoleShell({ match, appKey }: { match: ResolvedRoute; appKey: string }) {
  const role = useAuthRole();
  const [appId, setAppId] = useState<string | null>(null);
  const [identityError, setIdentityError] = useState<string | null>(null);

  // URL 使用 appKey；服务端 API 需要 UUID（AppIdentityStore 映射，与发布链同源）。
  useEffect(() => {
    try {
      setAppId(defaultAppIdentityStore.resolve(appKey));
      setIdentityError(null);
    } catch (reason) {
      setAppId(null);
      setIdentityError(
        reason instanceof AppIdentityMissingError
          ? reason.message
          : reason instanceof Error
            ? reason.message
            : String(reason),
      );
    }
  }, [appKey]);

  const activeRouteId = match.id;
  return (
    <main className="admin-console" aria-label="数据后台">
      <header className="admin-console-header">
        <h1>数据后台</h1>
        <nav className="admin-console-nav" aria-label="数据后台导航">
          {NAV_ITEMS.map((item) =>
            'adminOnly' in item && item.adminOnly && role !== null && role !== 'admin' ? null : (
              <ConsoleLink
                key={item.routeId}
                href={item.path}
                appId={appKey}
                ariaLabel={item.label === undefined ? undefined : `打开${item.label}管理页`}
              >
                <span aria-current={activeRouteId === item.routeId ? 'page' : undefined}>{item.label}</span>
              </ConsoleLink>
            ),
          )}
        </nav>
      </header>
      {identityError ? (
        <p className="admin-console-state admin-console-error" role="alert">
          {identityError}（数据后台需要服务端应用身份：请先在编辑器保存服务端草稿建立 appKey 映射。）
        </p>
      ) : (
        appId && <ConsolePage match={match} appId={appId} appKey={appKey} />
      )}
    </main>
  );
}

function ConsolePage({ match, appId, appKey }: { match: ResolvedRoute; appId: string; appKey: string }) {
  switch (match.id) {
    case 'appAdmin.data':
      return (
        <>
          <DataModelsPage appId={appId} />
          <DataQuerySection appId={appId} />
        </>
      );
    case 'appAdmin.dataModel':
      return <RowsPage appId={appId} modelId={match.params['modelId'] ?? ''} />;
    case 'appAdmin.members':
      return <MembersPage appId={appId} />;
    case 'appAdmin.connections':
      return <ConnectionsPage appId={appId} />;
    case 'appAdmin.flowList':
      return <FlowRunsPage appId={appId} />;
    case 'appAdmin.flow':
      return <FlowRunsPage appId={appId} flowIdFilter={match.params['flowId']} />;
    default:
      return null;
  }
}
