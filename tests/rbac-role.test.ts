import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  AUTH_ROLES,
  authRoleAtLeast,
  clearAccessToken,
  clearForbiddenNotice,
  getAuthRole,
  getForbiddenPermission,
  getForbiddenVersion,
  isAuthRole,
  notifyForbidden,
  resetAuthRoleForTests,
  roleFromTokenClaim,
  setAccessToken,
  setAuthRole,
  subscribeAuthRole,
  subscribeForbidden,
} from '../src/api/auth-token';

// P4-SPEC-RBAC §6.1/§6.2/§9：租户级 role 读取（claim + 响应）、可见性判定、403 兜底存储。

/** 构造形如 JWT 的三段 token（payload 用 base64url 编码，claims 仅 ASCII）。 */
function makeToken(payload: Record<string, unknown>): string {
  const encode = (value: string) =>
    btoa(value).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  return [`header-${Date.now()}`, encode(JSON.stringify(payload)), 'signature'].join('.');
}

beforeEach(() => {
  resetAuthRoleForTests();
  clearAccessToken();
});
afterEach(() => {
  vi.restoreAllMocks();
});

describe('role claim 解析（§6.1）', () => {
  it('解析 role claim：admin/editor/viewer 三值有效', () => {
    for (const role of AUTH_ROLES) {
      expect(roleFromTokenClaim(makeToken({ sub: 'u1', tid: 't1', role }))).toBe(role);
    }
  });

  it('claim 缺失或非法值返回 null，不降级为任何角色（AC-RBAC-08 前端镜像）', () => {
    expect(roleFromTokenClaim(makeToken({ sub: 'u1', tid: 't1' }))).toBeNull();
    expect(roleFromTokenClaim(makeToken({ role: 'root' }))).toBeNull();
    expect(roleFromTokenClaim(makeToken({ role: 123 }))).toBeNull();
  });

  it('非三段 token / 非 JSON payload 返回 null，不抛出', () => {
    expect(roleFromTokenClaim('jwt-abc')).toBeNull();
    expect(roleFromTokenClaim('a.%%%.c')).toBeNull();
  });

  it('setAccessToken 随 token 解析 role claim；换无 role 的 token 清空旧角色', () => {
    setAccessToken(makeToken({ role: 'editor' }));
    expect(getAuthRole()).toBe('editor');
    setAccessToken(makeToken({ sub: 'u1' }));
    expect(getAuthRole()).toBeNull();
  });

  it('clearAccessToken 清空 role（env 模式无 token，role 恒空）', () => {
    setAccessToken(makeToken({ role: 'admin' }));
    clearAccessToken();
    expect(getAuthRole()).toBeNull();
  });
});

describe('login/refresh 响应 role 写入（§6.2）', () => {
  it('setAuthRole 接受三值；null 清空；非法值忽略不猜默认值', () => {
    setAuthRole('viewer');
    expect(getAuthRole()).toBe('viewer');
    setAuthRole('superuser');
    expect(getAuthRole()).toBe('viewer');
    setAuthRole(null);
    expect(getAuthRole()).toBeNull();
    setAuthRole(undefined);
    expect(getAuthRole()).toBeNull();
  });

  it('响应 role 与 claim 同值时幂等；不同值时响应覆盖 claim（权威源）', () => {
    setAccessToken(makeToken({ role: 'admin' }));
    setAuthRole('admin');
    expect(getAuthRole()).toBe('admin');
    setAuthRole('editor');
    expect(getAuthRole()).toBe('editor');
  });

  it('角色变化通知订阅者，登出/清空同样通知（UI 显隐跟随）', () => {
    const listener = vi.fn();
    const unsubscribe = subscribeAuthRole(listener);
    setAuthRole('editor');
    setAuthRole('editor'); // 同值不重复通知
    setAuthRole(null);
    unsubscribe();
    expect(listener).toHaveBeenCalledTimes(2);
    expect(getAuthRole()).toBeNull();
  });
});

describe('可见性判定 authRoleAtLeast（§9，非安全边界）', () => {
  it('role 未知（env 模式恒空）→ 放行，全部权限 UI 零影响', () => {
    expect(getAuthRole()).toBeNull();
    for (const minimum of AUTH_ROLES) expect(authRoleAtLeast(minimum)).toBe(true);
  });

  it('admin ≥ 一切；editor ≥ editor/viewer；viewer 仅 ≥ viewer', () => {
    setAuthRole('admin');
    for (const minimum of AUTH_ROLES) expect(authRoleAtLeast(minimum)).toBe(true);
    setAuthRole('editor');
    expect(authRoleAtLeast('admin')).toBe(false);
    expect(authRoleAtLeast('editor')).toBe(true);
    expect(authRoleAtLeast('viewer')).toBe(true);
    setAuthRole('viewer');
    expect(authRoleAtLeast('admin')).toBe(false);
    expect(authRoleAtLeast('editor')).toBe(false);
    expect(authRoleAtLeast('viewer')).toBe(true);
  });

  it('isAuthRole 只认封闭三值', () => {
    expect(isAuthRole('admin')).toBe(true);
    expect(isAuthRole('owner')).toBe(false);
    expect(isAuthRole(null)).toBe(false);
  });
});

describe('403 FORBIDDEN 兜底存储（§6.3/§8.3）', () => {
  it('notifyForbidden 记录权限点；非法值归一为 null 但仍通知', () => {
    const listener = vi.fn();
    subscribeForbidden(listener);
    notifyForbidden('draft:write');
    expect(getForbiddenPermission()).toBe('draft:write');
    notifyForbidden(42);
    expect(getForbiddenPermission()).toBeNull();
    expect(getForbiddenVersion()).toBe(2);
    expect(listener).toHaveBeenCalledTimes(2);
  });

  it('clearForbiddenNotice 清空提示并递增版本（关闭按钮可触发重渲染）', () => {
    notifyForbidden('release:publish');
    clearForbiddenNotice();
    expect(getForbiddenPermission()).toBeNull();
    expect(getForbiddenVersion()).toBe(2);
  });
});
