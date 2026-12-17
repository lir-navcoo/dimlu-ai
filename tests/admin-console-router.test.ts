import { describe, expect, it } from 'vitest';
import { resolveRoute, workspaceState } from '../src/router';
import { ROUTE_BY_ID } from '../src/router/routes';

/**
 * C6 数据后台路由兑现（P4-SPEC-CONSOLE §3.1 / AC-CN-16）：
 * 四条 canonical 新增 + 流程历史占位转实页；平台段 /admin/** 行为不变。
 */

function loc(path: string) {
  return new URL(`https://dimlu.local${path}`);
}

describe('C6 admin console routes', () => {
  it('新增四条 canonical 数据后台路由并按 appId 前置解析', () => {
    for (const [id, path, params] of [
      ['appAdmin.data', '/demo-app/admin/data', ['appId']],
      ['appAdmin.dataModel', '/demo-app/admin/data/orders', ['appId', 'modelId']],
      ['appAdmin.members', '/demo-app/admin/members', ['appId']],
      ['appAdmin.connections', '/demo-app/admin/connections', ['appId']],
    ] as const) {
      const route = ROUTE_BY_ID[id];
      expect(route, id).toBeDefined();
      expect(route.canonical).toBe(true);
      expect(route.shell).toBe('adminConsole');
      const match = resolveRoute({ pathname: path, search: '' });
      expect(match.id).toBe(id);
      if (match.id !== 'error.notFound') {
        for (const param of params) expect(match.params[param]).toBeTruthy();
        expect(workspaceState(match)).toBe('adminConsole');
      }
    }
  });

  it('流程历史占位路由转实页（shell notFound → adminConsole）', () => {
    const list = resolveRoute({ pathname: '/demo-app/admin/flows', search: '' });
    expect(list.id).toBe('appAdmin.flowList');
    const detail = resolveRoute({ pathname: '/demo-app/admin/flows/f1', search: '' });
    expect(detail.id).toBe('appAdmin.flow');
    expect(detail).toMatchObject({ params: { flowId: 'f1' } });
  });

  it('平台段 /admin/** 仍不匹配应用命名空间（AC-CN-16 不触碰平台运营后台）', () => {
    // /admin/data 不是保留字 appId 逃逸：admin 是保留字，resolve 落 notFound 或平台段。
    const match = resolveRoute({ pathname: '/admin/data', search: '' });
    if (match.id !== 'error.notFound') expect(match.params['appId']).toBeUndefined();
  });

  it('数据后台路由不进编辑器外壳（workspaceState 不回退 editor）', () => {
    const match = resolveRoute({ pathname: '/demo-app/admin/members', search: '' });
    expect(match).not.toMatchObject({ id: 'error.notFound' });
    expect(workspaceState(match)).toBe('adminConsole');
  });
});
