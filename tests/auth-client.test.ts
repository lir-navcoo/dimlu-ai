import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiClient, ApiClientError } from '../src/api/client';
import { login, logout } from '../src/api/auth';
import {
  AUTH_RETURN_TO_KEY,
  clearAccessToken,
  consumeReturnTo,
  getAccessToken,
  rememberReturnTo,
  resetLoginRedirectForTests,
  setAccessToken,
  setLoginRedirectForTests,
} from '../src/api/auth-token';

// P2-SPEC-JWT §6.2：Bearer 注入、401 单飞刷新、至多一次重放、刷新失败跳登录。

const ok = (data: unknown, requestId = 'srv-1') =>
  new Response(JSON.stringify({ code: 0, data, message: '', requestId }), { status: 200 });
const fail401 = (reason: string, requestId = 'srv-401', message = '账号或密码错误') =>
  new Response(
    JSON.stringify({ code: 'UNAUTHENTICATED', data: { reason }, message, requestId }),
    { status: 401 },
  );
const loginOk = () =>
  ok({ accessToken: 'jwt-new', tokenType: 'Bearer', expiresIn: 900, user: { id: 'u1', username: 'ops', tenantId: 't1' } });

type FetchMock = ReturnType<typeof vi.fn>;

function makeClient(fetchMock: FetchMock, onSessionExpired?: () => void): ApiClient {
  return new ApiClient({
    fetch: fetchMock as unknown as typeof fetch,
    onSessionExpired,
  });
}

const urlOf = (call: unknown[]) => String(call[0]);
const headersOf = (call: unknown[]) => (call[1] as RequestInit).headers as Record<string, string>;

beforeEach(() => {
  clearAccessToken();
  window.localStorage.clear();
  resetLoginRedirectForTests();
});
afterEach(() => {
  setLoginRedirectForTests(null);
  vi.restoreAllMocks();
});

describe('Bearer 注入（§6.2）', () => {
  it('token 存在时注入 Authorization，且不写入 localStorage', async () => {
    setAccessToken('jwt-abc');
    const fetchMock = vi.fn(async () => ok({}));
    await makeClient(fetchMock).request('/apps');
    expect(headersOf(fetchMock.mock.calls[0])['Authorization']).toBe('Bearer jwt-abc');
    expect(window.localStorage.length).toBe(0); // token 绝不落盘
  });

  it('token 不存在时不注入（env 模式零影响）', async () => {
    const fetchMock = vi.fn(async () => ok({}));
    await makeClient(fetchMock).request('/apps');
    expect(headersOf(fetchMock.mock.calls[0])['Authorization']).toBeUndefined();
  });
});

describe('401 单飞刷新与重放（§6.2 / AC-JWT-14）', () => {
  it('expired_token：刷新一次后带新 token 重放原请求', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.endsWith('/auth/refresh')) return loginOk();
      const auth = (init?.headers as Record<string, string>)['Authorization'];
      return auth === 'Bearer jwt-new' ? ok({ fine: 1 }) : fail401('expired_token');
    });
    const result = await makeClient(fetchMock).request<{ fine: number }>('/apps/demo/draft');
    expect(result.data).toEqual({ fine: 1 });
    expect(fetchMock.mock.calls.map(urlOf)).toEqual([
      '/api/v1/apps/demo/draft',
      '/api/v1/auth/refresh',
      '/api/v1/apps/demo/draft',
    ]);
    expect(headersOf(fetchMock.mock.calls[2])['Authorization']).toBe('Bearer jwt-new');
  });

  it('并发多个 401 只触发一次刷新，全部等待后重放（single-flight）', async () => {
    let refreshCalls = 0;
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.endsWith('/auth/refresh')) {
        refreshCalls += 1;
        await new Promise((resolve) => setTimeout(resolve, 10)); // 放大竞态窗口
        return loginOk();
      }
      const auth = (init?.headers as Record<string, string>)['Authorization'];
      return auth === 'Bearer jwt-new' ? ok({ n: 1 }) : fail401('invalid_token');
    });
    const client = makeClient(fetchMock);
    const [a, b, c] = await Promise.all([
      client.request('/apps/a'),
      client.request('/apps/b'),
      client.request('/apps/c'),
    ]);
    expect([a.data, b.data, c.data]).toEqual([{ n: 1 }, { n: 1 }, { n: 1 }]);
    expect(refreshCalls).toBe(1);
  });

  it('重放至多一次：刷新成功后再次 401 不触发第二次刷新', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input);
      if (url.endsWith('/auth/refresh')) return loginOk();
      return fail401('expired_token'); // 业务端点恒 401
    });
    await expect(makeClient(fetchMock).request('/apps')).rejects.toMatchObject({
      code: 'UNAUTHENTICATED',
    });
    expect(fetchMock.mock.calls.map(urlOf)).toEqual([
      '/api/v1/apps',
      '/api/v1/auth/refresh',
      '/api/v1/apps', // 重放一次后不再刷新
    ]);
  });

  it('刷新失败：清凭证、记回跳地址、通知会话失效、原错误上抛', async () => {
    const onSessionExpired = vi.fn();
    const fetchMock = vi.fn(async (input: RequestInfo | URL) =>
      String(input).endsWith('/auth/refresh') ? fail401('expired_token') : fail401('expired_token'),
    );
    window.history.replaceState({}, '', '/applications?panel=data'); // 用户此刻所在业务页
    await expect(makeClient(fetchMock, onSessionExpired).request('/apps')).rejects.toMatchObject({
      code: 'UNAUTHENTICATED',
      httpStatus: 401,
    });
    expect(getAccessToken()).toBeNull();
    expect(onSessionExpired).toHaveBeenCalledTimes(1);
    expect(window.localStorage.getItem(AUTH_RETURN_TO_KEY)).toBe('/applications?panel=data');
  });

  it('revoked_session 不刷新直接跳登录', async () => {
    const onSessionExpired = vi.fn();
    const fetchMock = vi.fn(async () => fail401('revoked_session'));
    await expect(makeClient(fetchMock, onSessionExpired).request('/apps')).rejects.toMatchObject({
      code: 'UNAUTHENTICATED',
    });
    expect(fetchMock).toHaveBeenCalledTimes(1); // 未调用 refresh
    expect(onSessionExpired).toHaveBeenCalledTimes(1);
    expect(getAccessToken()).toBeNull();
  });

  it('auth/** 端点的 401 不触发刷新（防递归）', async () => {
    const onSessionExpired = vi.fn();
    const fetchMock = vi.fn(async () => fail401('bad_credentials'));
    await expect(
      makeClient(fetchMock, onSessionExpired).request('/auth/login', {
        method: 'POST',
        body: { username: 'ops', password: 'bad' },
      }),
    ).rejects.toBeInstanceOf(ApiClientError);
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(onSessionExpired).not.toHaveBeenCalled();
  });
});

describe('login / logout（§4.2 #16/#18）', () => {
  it('登录成功：token 只进内存，localStorage 无任何 token 痕迹', async () => {
    const fetchMock = vi.fn(async () => loginOk());
    const user = await login(makeClient(fetchMock), { username: 'ops', password: 'pw-1' });
    expect(user).toEqual({ id: 'u1', username: 'ops', tenantId: 't1' });
    expect(getAccessToken()).toBe('jwt-new');
    for (let i = 0; i < window.localStorage.length; i += 1) {
      expect(window.localStorage.key(i)).not.toMatch(/token/i);
    }
    const [url, init] = fetchMock.mock.calls[0] as unknown as [string, RequestInit];
    expect(url).toBe('/api/v1/auth/login');
    expect(JSON.parse(String((init as RequestInit).body))).toEqual({
      username: 'ops',
      password: 'pw-1',
    });
  });

  it('登录失败（bad_credentials）不写 token、不触发刷新', async () => {
    const fetchMock = vi.fn(async () => fail401('bad_credentials'));
    await expect(
      login(makeClient(fetchMock), { username: 'ops', password: 'bad' }),
    ).rejects.toMatchObject({ code: 'UNAUTHENTICATED', message: '账号或密码错误' });
    expect(getAccessToken()).toBeNull();
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('登出清内存 token；网络失败凭证同样清除，错误上抛由调用方处置', async () => {
    setAccessToken('jwt-old');
    const fetchMock = vi.fn(async () => Promise.reject(new Error('ECONNRESET')));
    await expect(logout(makeClient(fetchMock))).rejects.toBeInstanceOf(ApiClientError);
    expect(getAccessToken()).toBeNull();
  });
});

describe('回跳地址（§6.3 dimlu.auth.return-to）', () => {
  it('读取即清除；缺失/非法/登录页路径回退首页', () => {
    window.localStorage.setItem(AUTH_RETURN_TO_KEY, '/demo/editor/p1');
    expect(consumeReturnTo()).toBe('/demo/editor/p1');
    expect(window.localStorage.getItem(AUTH_RETURN_TO_KEY)).toBeNull();
    expect(consumeReturnTo()).toBe('/');
    window.localStorage.setItem(AUTH_RETURN_TO_KEY, '//evil.example.com');
    expect(consumeReturnTo()).toBe('/');
    window.localStorage.setItem(AUTH_RETURN_TO_KEY, '/login');
    expect(consumeReturnTo()).toBe('/');
  });

  it('rememberReturnTo 跳过 /login 自身', () => {
    rememberReturnTo('/login', '?x=1');
    expect(window.localStorage.getItem(AUTH_RETURN_TO_KEY)).toBeNull();
    rememberReturnTo('/applications', '');
    expect(window.localStorage.getItem(AUTH_RETURN_TO_KEY)).toBe('/applications');
  });
});
