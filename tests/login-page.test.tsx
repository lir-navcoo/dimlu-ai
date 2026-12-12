import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { LoginPage, LOGIN_FAILURE_MESSAGE } from '../src/ui/LoginPage';
import { clearAccessToken, getAccessToken, resetLoginRedirectForTests } from '../src/api/auth-token';

// P2-SPEC-JWT §4.1/§16-6：登录失败统一文案防枚举（含锁定态不外泄）；§6.3 回跳。

const ok = (data: unknown) =>
  new Response(JSON.stringify({ code: 0, data, message: '', requestId: 'srv-1' }), { status: 200 });
const fail401 = (reason: string, message = '账号或密码错误') =>
  new Response(
    JSON.stringify({ code: 'UNAUTHENTICATED', data: { reason }, message, requestId: 'srv-401' }),
    { status: 401 },
  );

beforeEach(() => {
  window.localStorage.clear();
  clearAccessToken();
  resetLoginRedirectForTests();
  window.history.replaceState({}, '', '/login');
});
afterEach(cleanup);

function fillAndSubmit(username = 'ops', password = 'secret-1') {
  fireEvent.change(screen.getByLabelText('用户名'), { target: { value: username } });
  fireEvent.change(screen.getByLabelText('密码'), { target: { value: password } });
  fireEvent.click(screen.getByRole('button', { name: '登录' }));
}

describe('LoginPage', () => {
  it('登录成功：跳回记忆地址并触发路由重解析，token 只在内存', async () => {
    window.localStorage.setItem('dimlu.auth.return-to', '/applications');
    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        ok({ accessToken: 'jwt-1', tokenType: 'Bearer', expiresIn: 900, user: { id: 'u1', username: 'ops', tenantId: 't1' } }),
      ),
    );
    render(<LoginPage />);
    fillAndSubmit();
    await waitFor(() => expect(window.location.pathname).toBe('/applications'));
    expect(getAccessToken()).toBe('jwt-1');
    expect(window.localStorage.getItem('dimlu.auth.return-to')).toBeNull(); // 回跳地址消费即清
    for (let i = 0; i < window.localStorage.length; i += 1) {
      expect(window.localStorage.key(i)).not.toMatch(/token/i); // token 不落盘
    }
  });

  it('无记忆地址时登录成功回首页', async () => {
    vi.stubGlobal('fetch', vi.fn(async () =>
      ok({ accessToken: 'jwt-1', tokenType: 'Bearer', expiresIn: 900, user: { id: 'u1', username: 'ops', tenantId: 't1' } }),
    ));
    render(<LoginPage />);
    fillAndSubmit();
    await waitFor(() => expect(window.location.pathname).toBe('/'));
    expect(getAccessToken()).toBe('jwt-1');
  });

  it('密码错误：统一文案「账号或密码错误」，不跳转、不写 token', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => fail401('bad_credentials')));
    render(<LoginPage />);
    fillAndSubmit();
    const alert = await screen.findByRole('alert');
    expect(alert.textContent).toBe(LOGIN_FAILURE_MESSAGE);
    expect(window.location.pathname).toBe('/login');
    expect(getAccessToken()).toBeNull();
  });

  it('账号锁定：服务端 message 不同也只显示统一文案（锁定态不外泄，AC-JWT-04）', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => fail401('bad_credentials', '账号已锁定，请15分钟后重试')));
    render(<LoginPage />);
    fillAndSubmit();
    const alert = await screen.findByRole('alert');
    expect(alert.textContent).toBe('账号或密码错误');
    expect(alert.textContent).not.toContain('锁定');
  });

  it('形状校验失败（400）：展示服务端校验信息', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        new Response(
          JSON.stringify({ code: 'VALIDATION_FAILED', data: null, message: '密码长度需在 72 字符以内', requestId: 'srv-400' }),
          { status: 400 },
        ),
      ),
    );
    render(<LoginPage />);
    fillAndSubmit('ops', 'x'.repeat(80));
    await screen.findByRole('alert');
    expect(screen.getByRole('alert').textContent).toContain('72');
  });

  it('提交中禁用表单并显示登录中，防止重复提交', async () => {
    let resolveFetch: ((response: Response) => void) | undefined;
    vi.stubGlobal(
      'fetch',
      vi.fn(
        () =>
          new Promise<Response>((resolve) => {
            resolveFetch = resolve;
          }),
      ),
    );
    render(<LoginPage />);
    fillAndSubmit();
    const submitting = screen.getByRole('button', { name: '登录中…' }) as HTMLButtonElement;
    expect(submitting.disabled).toBe(true);
    expect((screen.getByLabelText('用户名') as HTMLInputElement).disabled).toBe(true);
    resolveFetch?.(
      ok({ accessToken: 'jwt-1', tokenType: 'Bearer', expiresIn: 900, user: { id: 'u1', username: 'ops', tenantId: 't1' } }),
    );
    await waitFor(() => expect(getAccessToken()).toBe('jwt-1'));
  });

  it('网络故障：显示通用失败文案，不泄露内部细节', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => Promise.reject(new Error('ECONNRESET'))));
    render(<LoginPage />);
    fillAndSubmit();
    const alert = await screen.findByRole('alert');
    expect(alert.textContent).toBe('登录失败，请稍后重试');
  });
});
