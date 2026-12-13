/**
 * 认证凭证的内存存储与登录跳转助手（P2-SPEC-JWT §6.1/§6.3）。
 * access token 只存模块级变量：XSS 读得到持久存储，读不到模块内存；
 * 绝不写入 localStorage / sessionStorage（D4 / AC-JWT-14 安全基线）。
 * 本模块不 import 其他业务模块，保持可被 client.ts 无环引用。
 */

export type UnauthenticatedReason =
  | 'missing_token'
  | 'invalid_token'
  | 'expired_token'
  | 'revoked_session'
  | 'bad_credentials';

const UNAUTHENTICATED_REASONS: readonly UnauthenticatedReason[] = [
  'missing_token',
  'invalid_token',
  'expired_token',
  'revoked_session',
  'bad_credentials',
];

export function isUnauthenticatedReason(value: unknown): value is UnauthenticatedReason {
  return (
    typeof value === 'string' &&
    (UNAUTHENTICATED_REASONS as readonly string[]).includes(value)
  );
}

/** 边界解析 401 data.reason（§4.1）；形状不合法返回 null，不猜默认值。 */
export function unauthenticatedReason(data: unknown): UnauthenticatedReason | null {
  if (!!data && typeof data === 'object' && !Array.isArray(data)) {
    const reason = (data as Record<string, unknown>)['reason'];
    if (isUnauthenticatedReason(reason)) return reason;
  }
  return null;
}

let accessToken: string | null = null;

export function getAccessToken(): string | null {
  return accessToken;
}

/** 写入新 access token；同时复位会话过期跳转守卫（登录/刷新成功 = 会话重新有效）。 */
export function setAccessToken(token: string): void {
  accessToken = token;
  sessionExpiredNotified = false;
}

export function clearAccessToken(): void {
  accessToken = null;
}

/** 是否存在会话（内存 access token）；jwt 模式下登出入口据此显隐，env 模式恒为 false。 */
export function hasSession(): boolean {
  return accessToken !== null;
}

/** 登录成功后的回跳地址（§6.3）；写入时机 = 跳登录前。 */
export const AUTH_RETURN_TO_KEY = 'dimlu.auth.return-to';

export function rememberReturnTo(pathname?: string, search?: string): void {
  try {
    const path = pathname ?? window.location.pathname;
    const query = search ?? window.location.search;
    const target = `${path}${query}`;
    if (target.startsWith('/login')) return; // 登录页本身不作为回跳目标
    window.localStorage.setItem(AUTH_RETURN_TO_KEY, target);
  } catch {
    // 存储不可用时放弃记忆：登录后回首页，不阻塞跳转
  }
}

/** 读取并清除回跳地址；仅接受站内路径，缺失/非法回退首页。 */
export function consumeReturnTo(fallback = '/'): string {
  try {
    const raw = window.localStorage.getItem(AUTH_RETURN_TO_KEY);
    window.localStorage.removeItem(AUTH_RETURN_TO_KEY);
    if (raw && raw.startsWith('/') && !raw.startsWith('//') && !raw.startsWith('/login')) {
      return raw;
    }
  } catch {
    // 读取失败回退首页
  }
  return fallback;
}

let sessionExpiredNotified = false;
let loginRedirect: (() => void) | null = null;

/** 测试注入点：替换跳转实现，避免 jsdom 真实导航。 */
export function setLoginRedirectForTests(impl: (() => void) | null): void {
  loginRedirect = impl;
}

/** 测试复位：仅测试环境使用；生产路径靠 setAccessToken 复位守卫。 */
export function resetLoginRedirectForTests(): void {
  sessionExpiredNotified = false;
}

/** 会话失效跳登录页（§6.2）：先记回跳地址再跳转；同一会话多次触发只跳一次。 */
export function redirectToLogin(): void {
  if (sessionExpiredNotified) return;
  sessionExpiredNotified = true;
  rememberReturnTo();
  const impl = loginRedirect ?? (() => window.location.assign('/login'));
  try {
    impl();
  } catch {
    // 受限环境导航失败不抛出：错误已由调用方上抛
  }
}
