import { useSyncExternalStore } from 'react';
import { X } from 'lucide-react';
import { Button } from './primitives';
import {
  authRoleAtLeast,
  getAuthRole,
  getForbiddenPermission,
  getForbiddenVersion,
  subscribeAuthRole,
  subscribeForbidden,
  clearForbiddenNotice,
  type AuthRole,
} from '../api/auth-token';

/**
 * 权限可见性触点（P4-SPEC-RBAC §9，非安全边界——安全在服务端 RoleAuthorizer）。
 * 只消费租户级 role（claim + login/refresh 响应），不维护 membership 副本；
 * app 级差异以 403/成功响应修正（AC-RBAC-28）。role 未知（env 模式恒空）→ 放行，UI 零影响。
 */

/** 订阅租户级角色：登录/刷新/登出驱动权限 UI 重渲染。 */
export function useAuthRole(): AuthRole | null {
  return useSyncExternalStore(subscribeAuthRole, getAuthRole, getAuthRole);
}

/** viewer 只读态（§9：编辑器只读，共享稿可看不可编）。role 未知 = 非只读（零影响）。 */
export function useViewerReadOnly(): boolean {
  return useAuthRole() === 'viewer';
}

/** 编辑/发布类动作可见性（§4.1 release:publish = editor+；role 未知放行）。 */
export function useCanPublish(): boolean {
  return authRoleAtLeast('editor');
}

/**
 * 403 FORBIDDEN 统一兜底提示（§6.3/§8.3）：提示无权限 + role 已随 403 事件刷新订阅，
 * 不跳登录、不清数据。viewer 按契约文案提示「当前账号为只读角色」。
 * 挂载在 App 根部（比面板活得久），由 client.ts 的 403 统一入口触发。
 */
export function ForbiddenNotice() {
  const version = useSyncExternalStore(
    subscribeForbidden,
    getForbiddenVersion,
    getForbiddenVersion,
  );
  const permission = version > 0 ? getForbiddenPermission() : null;
  if (!permission) return null;
  const viewer = getAuthRole() === 'viewer';
  const text = viewer
    ? '当前账号为只读角色，无法执行此操作。'
    : `当前账号权限不足，无法执行此操作（${permission}）。`;
  return (
    <div className="project-storage-notice" role="alert">
      {text}
      <Button onClick={clearForbiddenNotice} aria-label="关闭无权限提示">
        <X size={13} aria-hidden="true" />
        关闭
      </Button>
    </div>
  );
}
