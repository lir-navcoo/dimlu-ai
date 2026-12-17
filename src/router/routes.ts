/**
 * 唯一路由清单（routing-plan.md §8.1）。
 * canonical=true 为 appId 前置的目标形态；canonical=false 为编辑器当前仍在写入的应用内路径。
 * 当前形态保留是为了「保持现有编辑器 UI 与交互不变」，它们就地解析，不做重定向/旧链接兼容层。
 */
export type Mode = 'editor' | 'workbench' | 'preview' | 'admin';
export type RouteKind = Mode | 'catalog' | 'error' | 'platform';
export type LoaderId = 'draft' | 'pointer' | 'preview' | 'none';
export type GuardId = 'requireSavedProject' | 'validateAppId' | 'validatePreviewToken' | 'none';
export type WorkspaceShell =
  | 'applications'
  | 'application'
  | 'pages'
  | 'editor'
  | 'runtime'
  | 'appRoot'
  | 'adminConsole'
  | 'login'
  | 'notFound';

export interface RouteDef {
  id: string;
  pattern: string;
  kind: RouteKind;
  mode: Mode | null;
  shell: WorkspaceShell;
  loader: LoaderId;
  guards: GuardId[];
  /** 路径参数名，来自 pattern 的 :token；显式声明便于契约核对与类型生成。 */
  params: readonly string[];
  canonical: boolean;
}

/** 保留字不可作为 appId（routing-plan.md §5.1 / P1-SPEC §3.3）。 */
export const RESERVED_APP_IDS = [
  'applications',
  'login',
  'auth',
  'forbidden',
  'not-found',
  'admin',
] as const;

export function isReservedAppId(value: string): boolean {
  return (RESERVED_APP_IDS as readonly string[]).includes(value);
}

export const ROUTES: readonly RouteDef[] = [
  // ---- 根 shell ----
  { id: 'root', pattern: '/', kind: 'catalog', mode: null, shell: 'applications', loader: 'none', guards: ['none'], params: [], canonical: true },
  { id: 'appCatalog', pattern: '/applications', kind: 'catalog', mode: null, shell: 'applications', loader: 'none', guards: ['none'], params: [], canonical: true },
  { id: 'login', pattern: '/login', kind: 'error', mode: null, shell: 'login', loader: 'none', guards: ['none'], params: [], canonical: true },
  { id: 'auth.callback', pattern: '/auth/callback', kind: 'error', mode: null, shell: 'notFound', loader: 'none', guards: ['none'], params: [], canonical: true },
  { id: 'error.forbidden', pattern: '/forbidden', kind: 'error', mode: null, shell: 'notFound', loader: 'none', guards: ['none'], params: [], canonical: true },
  { id: 'error.notFound', pattern: '/not-found', kind: 'error', mode: null, shell: 'notFound', loader: 'none', guards: ['none'], params: [], canonical: true },

  // ---- 应用命名空间（appId 前置）----
  { id: 'app.root', pattern: '/:appId', kind: 'catalog', mode: null, shell: 'appRoot', loader: 'none', guards: ['validateAppId'], params: ['appId'], canonical: true },
  { id: 'editor.entry', pattern: '/:appId/editor', kind: 'editor', mode: 'editor', shell: 'editor', loader: 'draft', guards: ['validateAppId', 'requireSavedProject'], params: ['appId'], canonical: true },
  { id: 'editor.page', pattern: '/:appId/editor/:pageId', kind: 'editor', mode: 'editor', shell: 'editor', loader: 'draft', guards: ['validateAppId', 'requireSavedProject'], params: ['appId', 'pageId'], canonical: true },
  { id: 'runtime.entry', pattern: '/:appId/workbench', kind: 'workbench', mode: 'workbench', shell: 'runtime', loader: 'pointer', guards: ['validateAppId'], params: ['appId'], canonical: true },
  { id: 'runtime.page', pattern: '/:appId/workbench/:pageId', kind: 'workbench', mode: 'workbench', shell: 'runtime', loader: 'pointer', guards: ['validateAppId'], params: ['appId', 'pageId'], canonical: true },
  // 预览只有页面级；无 /:appId/preview 应用级路由，也没有 run。
  { id: 'preview.page', pattern: '/:appId/preview/:pageId', kind: 'preview', mode: 'preview', shell: 'runtime', loader: 'preview', guards: ['validateAppId', 'validatePreviewToken'], params: ['appId', 'pageId'], canonical: true },
  { id: 'appAdmin.overview', pattern: '/:appId/admin', kind: 'admin', mode: 'admin', shell: 'application', loader: 'none', guards: ['validateAppId'], params: ['appId'], canonical: true },
  { id: 'appAdmin.settings', pattern: '/:appId/admin/settings', kind: 'admin', mode: 'admin', shell: 'application', loader: 'none', guards: ['validateAppId'], params: ['appId'], canonical: true },
  // C6 数据后台（P4-SPEC-CONSOLE §3.1）：四条 canonical 新增 + 流程历史占位转实页。
  // 全部 lazy 加载进 admin-console 独立 chunk（§7.2），不进运行时首屏预算。
  { id: 'appAdmin.data', pattern: '/:appId/admin/data', kind: 'admin', mode: 'admin', shell: 'adminConsole', loader: 'none', guards: ['validateAppId'], params: ['appId'], canonical: true },
  { id: 'appAdmin.dataModel', pattern: '/:appId/admin/data/:modelId', kind: 'admin', mode: 'admin', shell: 'adminConsole', loader: 'none', guards: ['validateAppId'], params: ['appId', 'modelId'], canonical: true },
  { id: 'appAdmin.members', pattern: '/:appId/admin/members', kind: 'admin', mode: 'admin', shell: 'adminConsole', loader: 'none', guards: ['validateAppId'], params: ['appId'], canonical: true },
  { id: 'appAdmin.connections', pattern: '/:appId/admin/connections', kind: 'admin', mode: 'admin', shell: 'adminConsole', loader: 'none', guards: ['validateAppId'], params: ['appId'], canonical: true },
  { id: 'appAdmin.flowList', pattern: '/:appId/admin/flows', kind: 'admin', mode: 'admin', shell: 'adminConsole', loader: 'none', guards: ['validateAppId'], params: ['appId'], canonical: true },
  { id: 'appAdmin.flow', pattern: '/:appId/admin/flows/:flowId', kind: 'admin', mode: 'admin', shell: 'adminConsole', loader: 'none', guards: ['validateAppId'], params: ['appId', 'flowId'], canonical: true },
  { id: 'appAdmin.permissions', pattern: '/:appId/admin/permissions', kind: 'admin', mode: 'admin', shell: 'notFound', loader: 'none', guards: ['validateAppId'], params: ['appId'], canonical: true },
  { id: 'appAdmin.ruleList', pattern: '/:appId/admin/rules', kind: 'admin', mode: 'admin', shell: 'notFound', loader: 'none', guards: ['validateAppId'], params: ['appId'], canonical: true },
  { id: 'appAdmin.rule', pattern: '/:appId/admin/rules/:ruleId', kind: 'admin', mode: 'admin', shell: 'notFound', loader: 'none', guards: ['validateAppId'], params: ['appId', 'ruleId'], canonical: true },
  { id: 'appAdmin.releaseList', pattern: '/:appId/admin/releases', kind: 'admin', mode: 'admin', shell: 'notFound', loader: 'none', guards: ['validateAppId'], params: ['appId'], canonical: true },
  { id: 'appAdmin.releaseNew', pattern: '/:appId/admin/releases/new', kind: 'admin', mode: 'admin', shell: 'notFound', loader: 'none', guards: ['validateAppId'], params: ['appId'], canonical: true },
  { id: 'appAdmin.release', pattern: '/:appId/admin/releases/:releaseId', kind: 'admin', mode: 'admin', shell: 'notFound', loader: 'none', guards: ['validateAppId'], params: ['appId', 'releaseId'], canonical: true },

  // ---- 平台管理（占位，P4）----
  { id: 'admin.legacyRoot', pattern: '/admin', kind: 'platform', mode: 'admin', shell: 'notFound', loader: 'none', guards: ['none'], params: [], canonical: true },
  { id: 'admin.overview', pattern: '/admin/overview', kind: 'platform', mode: 'admin', shell: 'notFound', loader: 'none', guards: ['none'], params: [], canonical: true },
  { id: 'admin.tenants', pattern: '/admin/tenants', kind: 'platform', mode: 'admin', shell: 'notFound', loader: 'none', guards: ['none'], params: [], canonical: true },
  { id: 'admin.tenant', pattern: '/admin/tenants/:tenantKey', kind: 'platform', mode: 'admin', shell: 'notFound', loader: 'none', guards: ['none'], params: ['tenantKey'], canonical: true },
  { id: 'admin.users', pattern: '/admin/users', kind: 'platform', mode: 'admin', shell: 'notFound', loader: 'none', guards: ['none'], params: [], canonical: true },
  { id: 'admin.roles', pattern: '/admin/roles', kind: 'platform', mode: 'admin', shell: 'notFound', loader: 'none', guards: ['none'], params: [], canonical: true },
  { id: 'admin.audit', pattern: '/admin/audit', kind: 'platform', mode: 'admin', shell: 'notFound', loader: 'none', guards: ['none'], params: [], canonical: true },
  { id: 'admin.flags', pattern: '/admin/flags', kind: 'platform', mode: 'admin', shell: 'notFound', loader: 'none', guards: ['none'], params: [], canonical: true },
  { id: 'admin.compilers', pattern: '/admin/compilers', kind: 'platform', mode: 'admin', shell: 'notFound', loader: 'none', guards: ['none'], params: [], canonical: true },
  { id: 'admin.releases', pattern: '/admin/releases', kind: 'platform', mode: 'admin', shell: 'notFound', loader: 'none', guards: ['none'], params: [], canonical: true },

  // ---- 编辑器当前写入的应用内路径（就地解析，不重定向）----
  { id: 'current.applications', pattern: '/editor/apps', kind: 'catalog', mode: null, shell: 'applications', loader: 'none', guards: ['none'], params: [], canonical: false },
  { id: 'current.pages', pattern: '/editor/pages', kind: 'editor', mode: 'editor', shell: 'pages', loader: 'draft', guards: ['none'], params: [], canonical: false },
  { id: 'current.application', pattern: '/editor/application', kind: 'editor', mode: 'editor', shell: 'application', loader: 'draft', guards: ['none'], params: [], canonical: false },
  { id: 'current.editorEntry', pattern: '/editor', kind: 'editor', mode: 'editor', shell: 'editor', loader: 'draft', guards: ['none'], params: [], canonical: false },
  { id: 'current.editorPage', pattern: '/editor/page/:pageId', kind: 'editor', mode: 'editor', shell: 'editor', loader: 'draft', guards: ['none'], params: ['pageId'], canonical: false },
  { id: 'current.runtimeEntry', pattern: '/apps', kind: 'workbench', mode: 'workbench', shell: 'runtime', loader: 'none', guards: ['none'], params: [], canonical: false },
  { id: 'current.runtimeApp', pattern: '/apps/:appId', kind: 'workbench', mode: 'workbench', shell: 'runtime', loader: 'none', guards: ['none'], params: ['appId'], canonical: false },
  { id: 'current.runtimePage', pattern: '/apps/:appId/pages/:pageId', kind: 'workbench', mode: 'workbench', shell: 'runtime', loader: 'none', guards: ['none'], params: ['appId', 'pageId'], canonical: false },
];

export const ROUTE_BY_ID: Readonly<Record<string, RouteDef>> = Object.freeze(
  ROUTES.reduce<Record<string, RouteDef>>((acc, route) => {
    acc[route.id] = route;
    return acc;
  }, {}),
);

/** canonical 形态里可作为路径生成目标的 route id（含应用命名空间与平台管理）。 */
export const CANONICAL_IDS = ROUTES.filter((route) => route.canonical).map((route) => route.id);
