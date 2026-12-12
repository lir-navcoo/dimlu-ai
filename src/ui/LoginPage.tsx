import { useState, type FormEvent } from 'react';
import { Input } from './primitives';
import { ApiClientError, defaultApiClient } from '../api/client';
import { login } from '../api/auth';
import { consumeReturnTo } from '../api/auth-token';

/**
 * 登录页（P2-SPEC-JWT §6.3，routing-plan /login 占位转正）。
 * 视觉沿用既有设计系统（ui-input / ui-button 族，slate 底 + indigo 主按钮）。
 * 提交按钮用原生 button + ui-button 类：Base UI Button 固定 type="button"，不能作表单提交钮。
 */

/** 登录失败统一文案（§4.1/§16-6）：不区分用户不存在/密码错误/锁定，防账号枚举。 */
export const LOGIN_FAILURE_MESSAGE = '账号或密码错误';
const GENERIC_FAILURE_MESSAGE = '登录失败，请稍后重试';

export function LoginPage() {
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const onSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (pending) return;
    setError(null);
    setPending(true);
    try {
      await login(defaultApiClient, { username, password });
      const target = consumeReturnTo('/');
      window.history.pushState({}, '', target);
      window.dispatchEvent(new PopStateEvent('popstate')); // App 根路由监听 popstate 重解析
    } catch (submitError) {
      if (submitError instanceof ApiClientError && submitError.code === 'VALIDATION_FAILED') {
        setError(submitError.message || GENERIC_FAILURE_MESSAGE);
      } else if (submitError instanceof ApiClientError && submitError.code === 'UNAUTHENTICATED') {
        setError(LOGIN_FAILURE_MESSAGE); // 含锁定态：一律统一文案，不外泄原因
      } else {
        setError(GENERIC_FAILURE_MESSAGE);
      }
    } finally {
      setPending(false);
    }
  };

  return (
    <main className="flex min-h-screen items-center justify-center bg-slate-50 px-4">
      <form
        onSubmit={onSubmit}
        aria-labelledby="login-title"
        className="w-full max-w-xs rounded-lg border border-slate-200 bg-white p-6"
      >
        <h1 id="login-title" className="text-sm font-semibold text-slate-900">
          登录 dimlu
        </h1>
        <p className="mt-1 mb-4 text-xs text-slate-500">使用部署方开通的账号密码登录</p>
        {error && (
          <p
            role="alert"
            className="mb-3 rounded border border-red-200 bg-red-50 px-2 py-1.5 text-xs text-red-700"
          >
            {error}
          </p>
        )}
        <div className="mb-3">
          <label htmlFor="login-username" className="mb-1 block text-xs font-medium text-slate-600">
            用户名
          </label>
          <Input
            id="login-username"
            name="username"
            type="text"
            autoComplete="username"
            required
            maxLength={32}
            value={username}
            disabled={pending}
            onChange={(event) => setUsername(event.target.value)}
          />
        </div>
        <div className="mb-4">
          <label htmlFor="login-password" className="mb-1 block text-xs font-medium text-slate-600">
            密码
          </label>
          <Input
            id="login-password"
            name="password"
            type="password"
            autoComplete="current-password"
            required
            maxLength={72}
            value={password}
            disabled={pending}
            onChange={(event) => setPassword(event.target.value)}
          />
        </div>
        <button
          type="submit"
          disabled={pending}
          className="ui-button ui-button-primary h-8 w-full"
        >
          {pending ? '登录中…' : '登录'}
        </button>
      </form>
    </main>
  );
}
