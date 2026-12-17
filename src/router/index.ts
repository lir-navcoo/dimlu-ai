import {
  ROUTES,
  isReservedAppId,
  type RouteDef,
  type WorkspaceShell,
  type LoaderId,
  type Mode,
} from './routes';

/**
 * 根 shell 路由分发：唯一入口，把 location 解析为 route id + 参数 + shell。
 * 只做本地计算（P95 ≤ 10ms），无副作用；守卫/loader 由调用方按返回的 id 挂载。
 */
export interface ResolvedRoute {
  id: string;
  shell: WorkspaceShell;
  mode: Mode | null;
  loader: LoaderId;
  params: Readonly<Record<string, string>>;
  search: Readonly<URLSearchParams>;
  /** true 表示匹配到 canonical 路由；false 表示编辑器当前写入的应用内路径。 */
  canonical: boolean;
}

export interface NotFoundRoute {
  id: 'error.notFound';
  shell: 'notFound';
  mode: null;
  loader: 'none';
  params: Readonly<Record<string, string>>;
  search: Readonly<URLSearchParams>;
  canonical: true;
  reason: 'malformed' | 'reserved-app-id' | 'decode-error' | 'no-match' | 'no-app-id';
}

export type RouteMatch = ResolvedRoute | NotFoundRoute;

/** decodeURIComponent 失败 → 404，不吞异常（routing-plan §6）。 */
function decodeSegment(value: string): string | null {
  try {
    return decodeURIComponent(value);
  } catch {
    return null;
  }
}

function splitPath(pathname: string): string[] {
  return pathname.split('/').filter((segment) => segment.length > 0);
}

/** 按段匹配 pattern；:token 捕获一段。段数不等即不匹配。 */
function matchSegments(
  pattern: string,
  segments: string[],
): { params: Record<string, string> } | null {
  const template = pattern.split('/').filter((segment) => segment.length > 0);
  if (template.length !== segments.length) return null;
  const params: Record<string, string> = {};
  for (let index = 0; index < template.length; index++) {
    const expected = template[index];
    const actual = segments[index];
    if (expected.startsWith(':')) {
      const decoded = decodeSegment(actual);
      if (decoded === null || decoded.includes('/')) return null;
      params[expected.slice(1)] = decoded;
    } else if (expected !== actual) {
      return null;
    }
  }
  return { params };
}

/**
 * 匹配顺序：先当前应用内路径（更具体），再 canonical，最后 app.root。
 * 避免 `/:appId` 抢占 `/editor` 这类应用内路径；保留字段永不作为 appId。
 */
const MATCH_ORDER: readonly RouteDef[] = [
  ...ROUTES.filter((route) => !route.canonical),
  ...ROUTES.filter((route) => route.canonical && route.id !== 'app.root'),
  ...ROUTES.filter((route) => route.canonical && route.id === 'app.root'),
];

function notFound(
  search: URLSearchParams,
  reason: NotFoundRoute['reason'],
  params: Record<string, string> = {},
): NotFoundRoute {
  return {
    id: 'error.notFound',
    shell: 'notFound',
    mode: null,
    loader: 'none',
    params,
    search,
    canonical: true,
    reason,
  };
}

export function resolveRoute(location: Pick<Location, 'pathname' | 'search'>): RouteMatch {
  const search = new URLSearchParams(location.search ?? '');
  const segments = splitPath(location.pathname);
  if (segments.length === 0) {
    const root = MATCH_ORDER.find((route) => route.id === 'root');
    if (root) return toResolved(root, {}, search);
    return notFound(search, 'no-match');
  }

  const first = decodeSegment(segments[0]);
  if (first === null) return notFound(search, 'decode-error');

  for (const route of MATCH_ORDER) {
    const matched = matchSegments(route.pattern, segments);
    if (!matched) continue;
    if (route.params.includes('appId')) {
      const appId = matched.params['appId'];
      if (!appId) return notFound(search, 'no-app-id');
      if (isReservedAppId(appId)) return notFound(search, 'reserved-app-id', matched.params);
    }
    return toResolved(route, matched.params, search);
  }
  return notFound(search, 'no-match');
}

function toResolved(
  route: RouteDef,
  params: Record<string, string>,
  search: URLSearchParams,
): ResolvedRoute {
  return {
    id: route.id,
    shell: route.shell,
    mode: route.mode,
    loader: route.loader,
    params: Object.freeze({ ...params }),
    search,
    canonical: route.canonical,
  };
}

/** 便于 App.tsx 判定当前是否 canonical appId 路由（深链/刷新走 loader）。 */
export function isAppRoute(match: RouteMatch): match is ResolvedRoute {
  return match.id !== 'error.notFound' && match.canonical && 'appId' in match.params;
}

export function hasPreviewToken(match: RouteMatch): boolean {
  return match.id === 'preview.page' && !!match.search.get('previewToken');
}

/** App.tsx 工作区外壳状态；由唯一路由层推导，取代手写五态 pathname 判断。 */
export type WorkspaceState =
  | 'runtime'
  | 'application'
  | 'pages'
  | 'applications'
  | 'editor'
  | 'appRoot'
  | 'adminConsole'
  | 'login';

export function workspaceState(match: RouteMatch): WorkspaceState {
  // 未知/畸形路径落回编辑器外壳，保持现有编辑器 UI 与交互不变。
  if (match.id === 'error.notFound') return 'editor';
  if (match.shell === 'login') return 'login'; // P2-SPEC-JWT §6.3 登录页占位转正
  if (match.shell === 'appRoot') return 'appRoot';
  if (match.shell === 'adminConsole') return 'adminConsole'; // C6 数据后台（P4-SPEC-CONSOLE §3.1）
  if (
    match.shell === 'runtime' ||
    match.shell === 'application' ||
    match.shell === 'pages' ||
    match.shell === 'applications'
  )
    return match.shell;
  return 'editor';
}

/** 是否 canonical workbench（Pointer 数据源）；preview 走同一渲染器但数据源不同。 */
export function isPublishedWorkbench(match: RouteMatch): boolean {
  return match.id === 'runtime.entry' || match.id === 'runtime.page';
}
