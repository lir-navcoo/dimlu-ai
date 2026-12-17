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
  setAuthRole(roleFromTokenClaim(token)); // §6.1：role claim 随 token 一并生效；缺 claim = 恒空
}

export function clearAccessToken(): void {
  accessToken = null;
  setAuthRole(null); // 登出即清角色；env 模式无 token，role 恒空（§9 零影响）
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

// ---- P4-SPEC-RBAC §6.1/§9：租户级 role 读取（claim + login/refresh 响应）----

export const AUTH_ROLES = ['admin', 'editor', 'viewer'] as const;
export type AuthRole = (typeof AUTH_ROLES)[number];

export function isAuthRole(value: unknown): value is AuthRole {
  return typeof value === 'string' && (AUTH_ROLES as readonly string[]).includes(value);
}

const ROLE_RANK: Record<AuthRole, number> = { admin: 3, editor: 2, viewer: 1 };

let authRole: AuthRole | null = null;
const roleListeners = new Set<() => void>();

function publishRole(next: AuthRole | null): void {
  if (authRole === next) return;
  authRole = next;
  roleListeners.forEach((fn) => fn());
}

/**
 * 显式写入租户级角色：login/refresh 响应的 role 字段（§6.2 权威源，与 claim 同值）。
 * 合法三值写入；null 清空（换 token 后 claim 缺失）；其余非法值忽略，不猜默认值。
 */
export function setAuthRole(role: unknown): void {
  if (role === null) {
    publishRole(null);
    return;
  }
  if (isAuthRole(role)) publishRole(role);
}

export function getAuthRole(): AuthRole | null {
  return authRole;
}

export function subscribeAuthRole(listener: () => void): () => void {
  roleListeners.add(listener);
  return () => {
    roleListeners.delete(listener);
  };
}

/**
 * 权限可见性判定（§9）：role 未知（env 模式恒空）→ 放行，全部权限 UI 零影响。
 * 可见性不是安全边界——前端隐藏只是可发现性 UX，服务端 403 强制（RoleAuthorizer）。
 */
export function authRoleAtLeast(minimum: AuthRole): boolean {
  if (!authRole) return true;
  return ROLE_RANK[authRole] >= ROLE_RANK[minimum];
}

/** 从 access token 解析 role claim（§6.1）；形状不合法返回 null，不猜默认值。 */
export function roleFromTokenClaim(token: string): AuthRole | null {
  const parts = token.split('.');
  if (parts.length !== 3) return null;
  // 解析失败（非法 base64/JSON）= claim 形状校验不过 → role 未知（可见性放行，服务端 403 强制），
  // 属边界归一而非吞业务异常（app-identity.ts:30 同款先例）。
  let role: AuthRole | null = null;
  try {
    const base64 = parts[1].replace(/-/g, '+').replace(/_/g, '/');
    const bytes = Uint8Array.from(atob(base64), (ch) => ch.charCodeAt(0));
    const payload: unknown = JSON.parse(new TextDecoder().decode(bytes));
    if (payload && typeof payload === 'object' && !Array.isArray(payload)) {
      const candidate = (payload as Record<string, unknown>)['role'];
      if (isAuthRole(candidate)) role = candidate;
    }
  } catch {
    role = null;
  }
  return role;
}

// ---- P4-SPEC-RBAC §6.3/§8.3：403 FORBIDDEN 统一兜底（提示无权限，不跳登录不清数据）----

let forbiddenPermission: string | null = null;
let forbiddenVersion = 0;
const forbiddenListeners = new Set<() => void>();

function publishForbidden(permission: string | null): void {
  forbiddenPermission = permission;
  forbiddenVersion += 1;
  forbiddenListeners.forEach((fn) => fn());
}

/** 403 统一入口：记录权限点并通知订阅者；由 App 根部 ForbiddenNotice 呈现。 */
export function notifyForbidden(permission: unknown): void {
  publishForbidden(typeof permission === 'string' && permission ? permission : null);
}

export function clearForbiddenNotice(): void {
  publishForbidden(null);
}

export function getForbiddenPermission(): string | null {
  return forbiddenPermission;
}

/** useSyncExternalStore 快照：版本号递增保证通知可见（含清空后的重渲染）。 */
export function getForbiddenVersion(): number {
  return forbiddenVersion;
}

export function subscribeForbidden(listener: () => void): () => void {
  forbiddenListeners.add(listener);
  return () => {
    forbiddenListeners.delete(listener);
  };
}

/** 测试复位：仅测试环境使用。 */
export function resetAuthRoleForTests(): void {
  authRole = null;
  forbiddenPermission = null;
  forbiddenVersion = 0;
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
