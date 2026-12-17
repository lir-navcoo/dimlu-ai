import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiClient } from '../src/api/client';
import { login } from '../src/api/auth';
import {
  clearAccessToken,
  clearForbiddenNotice,
  getAuthRole,
  getForbiddenPermission,
  resetAuthRoleForTests,
  setAccessToken,
} from '../src/api/auth-token';

// P4-SPEC-RBAC §6.2/§6.3：403 FORBIDDEN 统一兜底（不重试/不跳登录/不清数据）+ role 响应写入。

const ok = (data: unknown, requestId = 'srv-1') =>
  new Response(JSON.stringify({ code: 0, data, message: '', requestId }), { status: 200 });
const fail401 = (reason: string) =>
  new Response(
    JSON.stringify({ code: 'UNAUTHENTICATED', data: { reason }, message: '', requestId: 'r' }),
    { status: 401 },
  );
const fail403 = (permission: string) =>
  new Response(
    JSON.stringify({ code: 'FORBIDDEN', data: { permission }, message: '无权限', requestId: 'r' }),
    { status: 403 },
  );

/** base64url 编码 claims 为 JWT 形状。 */
function makeToken(payload: Record<string, unknown>): string {
  const encode = (value: string) =>
    btoa(value).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  return ['h', encode(JSON.stringify(payload)), 's'].join('.');
}

type FetchMock = ReturnType<typeof vi.fn>;

beforeEach(() => {
  resetAuthRoleForTests();
  clearAccessToken();
  clearForbiddenNotice();
});
afterEach(() => {
  vi.restoreAllMocks();
});

describe('403 FORBIDDEN 统一处理（§6.3）', () => {
  it('业务端点 403：错误上抛且默认兜底记录权限点，不重试、不清凭证', async () => {
    setAccessToken(makeToken({ role: 'viewer', sub: 'u1', tid: 't1' }));
    const fetchMock = vi.fn(async () => fail403('draft:write'));
    const client = new ApiClient({ fetch: fetchMock as unknown as typeof fetch });
    await expect(client.request('/apps/a/draft')).rejects.toMatchObject({
      code: 'FORBIDDEN',
      httpStatus: 403,
    });
    expect(fetchMock).toHaveBeenCalledTimes(1); // 不重试
    expect(getForbiddenPermission()).toBe('draft:write'); // 兜底提示已就位
    expect(getAuthRole()).toBe('viewer'); // 不跳登录、不清数据
  });

  it('注入 onForbidden 回调收到 data.permission', async () => {
    const onForbidden = vi.fn();
    const fetchMock = vi.fn(async () => fail403('release:publish'));
    const client = new ApiClient({
      fetch: fetchMock as unknown as typeof fetch,
      onForbidden,
    });
    await expect(client.request('/apps/a/releases')).rejects.toMatchObject({ code: 'FORBIDDEN' });
    expect(onForbidden).toHaveBeenCalledWith('release:publish');
  });

  it('403 data 缺 permission 时回调收到 null，兜底仍触发', async () => {
    const onForbidden = vi.fn();
    const fetchMock = vi.fn(
      async () =>
        new Response(
          JSON.stringify({ code: 'FORBIDDEN', data: null, message: '无权限', requestId: 'r' }),
          { status: 403 },
        ),
    );
    const client = new ApiClient({ fetch: fetchMock as unknown as typeof fetch, onForbidden });
    await expect(client.request('/apps/a/draft')).rejects.toMatchObject({ code: 'FORBIDDEN' });
    expect(onForbidden).toHaveBeenCalledWith(null);
  });

  it('auth/** 端点的 403 不进入业务兜底（防递归与登录噪音）', async () => {
    const onForbidden = vi.fn();
    const fetchMock = vi.fn(
      async () =>
        new Response(
          JSON.stringify({ code: 'FORBIDDEN', data: { permission: 'x' }, message: '', requestId: 'r' }),
          { status: 403 },
        ),
    );
    const client = new ApiClient({ fetch: fetchMock as unknown as typeof fetch, onForbidden });
    await expect(
      client.request('/auth/login', { method: 'POST', body: { username: 'u', password: 'p' } }),
    ).rejects.toMatchObject({ code: 'FORBIDDEN' });
    expect(onForbidden).not.toHaveBeenCalled();
  });
});

describe('role 随 login/refresh 响应写入（§6.2/AC-RBAC-09/29）', () => {
  it('login 响应 user.role 为权威源，覆盖 token claim', async () => {
    const fetchMock = vi.fn(async () =>
      ok({
        accessToken: makeToken({ role: 'admin', sub: 'u1', tid: 't1' }),
        tokenType: 'Bearer',
        expiresIn: 900,
        user: { id: 'u1', username: 'ops', tenantId: 't1', role: 'editor' },
      }),
    );
    await login(
      new ApiClient({ fetch: fetchMock as unknown as typeof fetch }),
      { username: 'ops', password: 'pw' },
    );
    expect(getAuthRole()).toBe('editor');
  });

  it('refresh 响应携带 role 字段时刷新会话角色（降权/授权变更经 refresh 生效）', async () => {
    setAccessToken('jwt-old');
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      if (String(input).endsWith('/auth/refresh'))
        return ok({
          accessToken: makeToken({ role: 'editor', sub: 'u1', tid: 't1' }),
          role: 'viewer',
        });
      return fail401('expired_token');
    });
    const client = new ApiClient({ fetch: fetchMock as unknown as typeof fetch });
    await expect(client.request('/apps/a/draft')).rejects.toMatchObject({
      code: 'UNAUTHENTICATED',
    });
    expect(getAuthRole()).toBe('viewer'); // 响应 role 覆盖 claim 的 editor
  });

  it('refresh 响应缺 role 时沿用 claim 解析结果，不误清', async () => {
    setAccessToken('jwt-old');
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      if (String(input).endsWith('/auth/refresh'))
        return ok({ accessToken: makeToken({ role: 'editor', sub: 'u1', tid: 't1' }) });
      return fail401('expired_token');
    });
    const client = new ApiClient({ fetch: fetchMock as unknown as typeof fetch });
    await expect(client.request('/apps/a/draft')).rejects.toMatchObject({
      code: 'UNAUTHENTICATED',
    });
    expect(getAuthRole()).toBe('editor');
  });
});
