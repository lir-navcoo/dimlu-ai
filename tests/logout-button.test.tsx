import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { LogoutButton } from '../src/ui/LogoutButton';
import {
  AUTH_RETURN_TO_KEY,
  clearAccessToken,
  getAccessToken,
  resetLoginRedirectForTests,
  setAccessToken,
  setLoginRedirectForTests,
} from '../src/api/auth-token';

// 登出按钮（P2-SPEC-JWT §4.2 #18 幂等）：成功/网络失败都本地清凭证并跳 /login；
// 无会话（env 模式）不渲染。

const ok = () =>
  new Response(JSON.stringify({ code: 0, data: null, message: '', requestId: 'srv-out' }), {
    status: 200,
  });

let redirectTo: string | null = null;

beforeEach(() => {
  window.localStorage.clear();
  clearAccessToken();
  resetLoginRedirectForTests();
  redirectTo = null;
  // 与会话过期守卫同款注入：避免 jsdom 真实导航，改为站内 replaceState 便于断言
  setLoginRedirectForTests(() => {
    redirectTo = '/login';
    window.history.replaceState({}, '', '/login');
  });
  window.history.replaceState({}, '', '/editor');
});

afterEach(() => {
  setLoginRedirectForTests(null);
  cleanup();
  vi.unstubAllGlobals();
});

describe('LogoutButton', () => {
  it('有会话时渲染；点击调 logout API、清凭证并跳 /login', async () => {
    setAccessToken('jwt-1');
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      expect(String(input)).toContain('/auth/logout');
      return ok();
    });
    vi.stubGlobal('fetch', fetchMock);
    render(<LogoutButton />);
    fireEvent.click(screen.getByRole('button', { name: '退出登录' }));
    await waitFor(() => expect(redirectTo).toBe('/login'));
    expect(window.location.pathname).toBe('/login');
    expect(getAccessToken()).toBeNull();
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('登出前记忆回跳地址，重新登录后可回到原路径', async () => {
    window.history.replaceState({}, '', '/editor/pages?panel=logic');
    setAccessToken('jwt-1');
    vi.stubGlobal('fetch', vi.fn(async () => ok()));
    render(<LogoutButton />);
    fireEvent.click(screen.getByRole('button', { name: '退出登录' }));
    await waitFor(() => expect(redirectTo).toBe('/login'));
    expect(window.localStorage.getItem(AUTH_RETURN_TO_KEY)).toBe('/editor/pages?panel=logic');
  });

  it('网络失败仍本地清凭证并跳 /login（不因后端不可达卡死会话）', async () => {
    setAccessToken('jwt-1');
    vi.stubGlobal('fetch', vi.fn(async () => Promise.reject(new Error('ECONNRESET'))));
    render(<LogoutButton />);
    fireEvent.click(screen.getByRole('button', { name: '退出登录' }));
    await waitFor(() => expect(redirectTo).toBe('/login'));
    expect(getAccessToken()).toBeNull();
    expect(window.location.pathname).toBe('/login');
  });

  it('请求中禁用按钮并提示正在退出，防止重复登出', async () => {
    setAccessToken('jwt-1');
    let resolveFetch: (() => void) | undefined;
    vi.stubGlobal(
      'fetch',
      vi.fn(
        () =>
          new Promise<Response>((resolve) => {
            resolveFetch = () => resolve(ok());
          }),
      ),
    );
    render(<LogoutButton />);
    fireEvent.click(screen.getByRole('button', { name: '退出登录' }));
    const pending = screen.getByRole('button', { name: '退出登录' }) as HTMLButtonElement;
    expect(pending.disabled).toBe(true);
    expect(pending.getAttribute('aria-busy')).toBe('true');
    resolveFetch?.();
    await waitFor(() => expect(redirectTo).toBe('/login'));
  });

  it('无会话（env 模式）不渲染按钮', () => {
    clearAccessToken();
    render(<LogoutButton />);
    expect(screen.queryByRole('button', { name: '退出登录' })).toBeNull();
  });
});
