package dev.dimlu.core.membership.port;

import java.util.Optional;
import java.util.UUID;

import dev.dimlu.core.common.api.PageResult;
import dev.dimlu.core.membership.domain.AppMembership;

/**
 * membership 数据访问端口（P4-SPEC-RBAC §3.2/§6.5）。读面授权消费方 = RoleAuthorizer
 * （经 common.rbac.AppMembershipReader 单点）；本端口的管理面读 = #35 列表（MembershipService，
 * §5.3 白名单登记的写/管理面单点）；写 = #36 upsert（新建/变更/复活）/ #37 软删。
 */
public interface AppMembershipRepository {

    /** 活跃行点查（deleted_at IS NULL）；RoleAuthorizer effective role 解析的唯一数据源。 */
    Optional<AppMembership> findActiveByUserApp(UUID tenantId, UUID appId, UUID userId);

    /** 软删行定位（复活用）：返回其 id；无软删行返回 empty（§6.5 裁决 1：PUT 复活语义）。 */
    Optional<UUID> findSoftDeletedId(UUID tenantId, UUID appId, UUID userId);

    /** #35 列表：本 app 活跃 membership 分页（created_at 升序稳定排序）。 */
    PageResult<AppMembership> listByApp(UUID tenantId, UUID appId, long page, int limit);

    /** 新建授权行（tenant_id 由 TenantLine 拦截器注入，FieldStrategy.NEVER 同 draft 先例）。 */
    AppMembership insert(AppMembership membership);

    /** 复活软删行：deleted_at 置 NULL + role 更新（§6.5 裁决 3）。 */
    boolean revive(UUID tenantId, UUID appId, UUID userId, String newRole);

    /** 变更角色（活跃行 CAS 无必要：授权面由 user:manage 租户级串行化）。 */
    boolean updateRole(UUID tenantId, UUID appId, UUID userId, String newRole);

    /** #37 软删：置 deleted_at（保留审计痕迹）；无活跃行返回 false（对齐二次 404 裁决）。 */
    boolean softDelete(UUID tenantId, UUID appId, UUID userId);
}
