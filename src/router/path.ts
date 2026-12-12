import { ROUTE_BY_ID, isReservedAppId, type RouteDef } from './routes';

/**
 * 类型化路径生成器：所有 URL 只能由 route id + 参数生成，禁止字符串拼接（routing-plan §8.1）。
 * 未知 route id、缺失参数、保留字 appId 一律 fail-fast，不产出畸形 URL。
 */
export interface GenerateOptions {
  /** outline 是默认值且 canonical URL 省略 ?panel=outline。 */
  omitDefaultPanel?: boolean;
  panel?: string | number | boolean | null;
  previewToken?: string;
}

type Params = Record<string, string>;

function interpolate(pattern: string, params: Params): string {
  return pattern
    .split('/')
    .map((segment) => {
      if (!segment.startsWith(':')) return segment;
      const name = segment.slice(1);
      const value = params[name];
      if (value === undefined || value === '') throw new Error(`路由参数 ${name} 缺失`);
      // encodeURIComponent 把 '/' 变成 '%2F'，参数里的分隔符不会逃逸成新路径段。
      return encodeURIComponent(value);
    })
    .join('/');
}

function buildSearch(route: RouteDef, options: GenerateOptions): string {
  const params = new URLSearchParams();
  if (route.id === 'editor.page' || route.id === 'editor.entry') {
    const panel = options['panel'];
    if (panel !== undefined && panel !== null && !(options.omitDefaultPanel && panel === 'outline'))
      params.set('panel', String(panel));
  }
  if (route.id === 'preview.page') {
    const token = options['previewToken'];
    if (typeof token === 'string' && token) params.set('previewToken', token);
  }
  const serialized = params.toString();
  return serialized ? `?${serialized}` : '';
}

/** 生成 canonical 路径。app 命名空间路由必须显式传 appId，且不得为保留字。 */
export function appPath(id: string, params: Params = {}, options: GenerateOptions = {}): string {
  const route = ROUTE_BY_ID[id];
  if (!route || !route.canonical) throw new Error(`未知或不可生成的 canonical route id: ${id}`);
  const merged = options;
  const appId = params['appId'];
  if (route.params.includes('appId')) {
    if (!appId) throw new Error('缺少路由参数 appId');
    if (isReservedAppId(appId)) throw new Error(`appId ${appId} 是系统保留字`);
  }
  for (const name of route.params) {
    if (!params[name]) throw new Error(`缺少路由参数 ${name}`);
  }
  return `${interpolate(route.pattern, params)}${buildSearch(route, merged)}`;
}

/** 应用命名空间根：只标识应用，不跳转、不渲染。 */
export const appRootPath = (appId: string) => appPath('app.root', { appId });
/** 设计态页面路径；outline 省略 query。 */
export const editorPagePath = (appId: string, pageId: string, panel?: string) =>
  appPath('editor.page', { appId, pageId }, { panel, omitDefaultPanel: true });
/** workbench 指向当前 Pointer，不提供版本回放。 */
export const workbenchPath = (appId: string, pageId?: string) =>
  pageId === undefined
    ? appPath('runtime.entry', { appId })
    : appPath('runtime.page', { appId, pageId });
/** 页面级预览，必须带 previewToken。 */
export const previewPagePath = (appId: string, pageId: string, previewToken: string) =>
  appPath('preview.page', { appId, pageId }, { previewToken });
