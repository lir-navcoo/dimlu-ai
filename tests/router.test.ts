import { describe, expect, it } from 'vitest';
import {
  ROUTES,
  ROUTE_BY_ID,
  isReservedAppId,
  RESERVED_APP_IDS,
} from '../src/router/routes';
import {
  appPath,
  appRootPath,
  editorPagePath,
  workbenchPath,
  previewPagePath,
} from '../src/router/path';
import { resolveRoute, isAppRoute, hasPreviewToken } from '../src/router';

function loc(pathname: string, search = '') {
  // Location.pathname 不含 '?'；测试里写在一起时在此拆开，模拟真实 Location。
  const index = pathname.indexOf('?');
  if (index === -1) return { pathname, search };
  return { pathname: pathname.slice(0, index), search: pathname.slice(index) };
}

describe('route manifest (routing-plan)', () => {
  it('exposes a single unique list of route ids', () => {
    const ids = ROUTES.map((route) => route.id);
    expect(new Set(ids).size).toBe(ids.length);
    expect(ROUTE_BY_ID['editor.page']).toBeTruthy();
  });

  it('has no run mode and no app-level preview', () => {
    expect(ROUTES.some((route) => route.id === 'run' || route.pattern.includes('/run'))).toBe(false);
    expect(ROUTES.some((route) => route.pattern === '/:appId/preview')).toBe(false);
    expect(ROUTE_BY_ID['preview.page'].pattern).toBe('/:appId/preview/:pageId');
  });

  it('app.root identifies only: no loader, no redirect, no mode', () => {
    expect(ROUTE_BY_ID['app.root']).toMatchObject({
      pattern: '/:appId',
      shell: 'appRoot',
      loader: 'none',
      mode: null,
    });
  });

  it('workbench uses pointer loader; editor uses draft loader', () => {
    expect(ROUTE_BY_ID['runtime.entry'].loader).toBe('pointer');
    expect(ROUTE_BY_ID['runtime.page'].loader).toBe('pointer');
    expect(ROUTE_BY_ID['editor.page'].loader).toBe('draft');
  });

  it('declares reserved app ids from the plan', () => {
    expect([...RESERVED_APP_IDS]).toEqual([
      'applications',
      'login',
      'auth',
      'forbidden',
      'not-found',
      'admin',
    ]);
    expect(isReservedAppId('admin')).toBe(true);
    expect(isReservedAppId('demo')).toBe(false);
  });
});

describe('typed path generator (no string concatenation)', () => {
  it('generates canonical appId-prefixed paths', () => {
    expect(appPath('editor.page', { appId: 'demo', pageId: 'home' })).toBe('/demo/editor/home');
    expect(appPath('appAdmin.settings', { appId: 'demo' })).toBe('/demo/admin/settings');
  });

  it('omits outline panel but keeps other panels', () => {
    const base = { appId: 'demo', pageId: 'p1' };
    expect(editorPagePath('demo', 'p1', 'outline')).toBe('/demo/editor/p1');
    expect(editorPagePath('demo', 'p1', 'data')).toBe('/demo/editor/p1?panel=data');
  });

  it('encodes page ids containing slashes', () => {
    expect(editorPagePath('demo', 'page/detail', 'code')).toBe(
      '/demo/editor/page%2Fdetail?panel=code',
    );
  });

  it('rejects reserved appId and missing params (fail-fast)', () => {
    expect(() => appRootPath('admin')).toThrow(/保留字/);
    expect(() => appPath('editor.page', { appId: 'demo' })).toThrow(/pageId/);
    expect(() => appPath('current.editorPage', { pageId: 'a' })).toThrow(/不可生成/);
  });

  it('workbench has entry + page only; preview requires token', () => {
    expect(workbenchPath('demo')).toBe('/demo/workbench');
    expect(workbenchPath('demo', 'home')).toBe('/demo/workbench/home');
    expect(previewPagePath('demo', 'home', 'tk-1')).toBe(
      '/demo/preview/home?previewToken=tk-1',
    );
    expect(() => appPath('preview.page', { appId: 'demo', pageId: 'home' })).toBeTruthy();
  });
});

describe('route resolution (root shell dispatch)', () => {
  it('resolves canonical editor/runtime/preview routes', () => {
    expect(resolveRoute(loc('/demo/editor/p1?panel=data'))).toMatchObject({
      id: 'editor.page',
      shell: 'editor',
      loader: 'draft',
      params: { appId: 'demo', pageId: 'p1' },
    });
    expect(resolveRoute(loc('/demo/workbench'))).toMatchObject({
      id: 'runtime.entry',
      shell: 'runtime',
      loader: 'pointer',
    });
    const preview = resolveRoute(loc('/demo/preview/p1?previewToken=tk'));
    expect(preview).toMatchObject({ id: 'preview.page', loader: 'preview' });
    expect(hasPreviewToken(preview)).toBe(true);
  });

  it('app.root identifies the app without rendering a mode', () => {
    const match = resolveRoute(loc('/demo'));
    expect(match).toMatchObject({ id: 'app.root', shell: 'appRoot', loader: 'none' });
    expect(isAppRoute(match)).toBe(true);
  });

  it('keeps current editor in-app paths mapped to the same shells', () => {
    expect(resolveRoute(loc('/'))).toMatchObject({ shell: 'applications' });
    expect(resolveRoute(loc('/editor'))).toMatchObject({ shell: 'editor' });
    expect(resolveRoute(loc('/editor/page/orders?panel=data'))).toMatchObject({
      shell: 'editor',
      params: { pageId: 'orders' },
    });
    expect(resolveRoute(loc('/editor/pages'))).toMatchObject({ shell: 'pages' });
    expect(resolveRoute(loc('/editor/application'))).toMatchObject({ shell: 'application' });
    expect(resolveRoute(loc('/apps/demo/pages/p1'))).toMatchObject({
      shell: 'runtime',
      params: { appId: 'demo', pageId: 'p1' },
    });
  });

  it('returns 404 for reserved appId, malformed encoding and no match', () => {
    expect(resolveRoute(loc('/admin/editor/p1'))).toMatchObject({
      id: 'error.notFound',
      reason: 'reserved-app-id',
    });
    expect(resolveRoute(loc('/demo%ZZ/editor/p1'))).toMatchObject({
      id: 'error.notFound',
      reason: 'decode-error',
    });
    expect(resolveRoute(loc('/totally/unknown/path'))).toMatchObject({
      id: 'error.notFound',
      reason: 'no-match',
    });
  });
});
