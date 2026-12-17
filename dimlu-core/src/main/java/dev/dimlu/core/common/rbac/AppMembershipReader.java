package dev.dimlu.core.common.rbac;

import java.util.Optional;
import java.util.UUID;

/**
 * membership 点查端口（P4-SPEC-RBAC §5.1）：RoleAuthorizer 解析 effective role 时的
 * 唯一 membership 读取通道。实现 = membership 模块 infra（uq 索引点查、每请求至多一次）；
 * 除本端口与 RoleAuthorizer 外，任何代码不得读 app_membership（§5.3 门禁白名单登记）。
 */
public interface AppMembershipReader {

    /**
     * 活跃 membership 角色点查：SELECT role FROM app_membership
     * WHERE tenant_id=? AND app_id=? AND user_id=? AND deleted_at IS NULL。
     * 无行（含软删）返回 empty（max 退化为租户级角色，§3.4）。
     */
    Optional<RoleAuthorizer.Role> findActiveRole(UUID tenantId, UUID appId, UUID userId);
}
