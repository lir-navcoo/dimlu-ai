package dev.dimlu.core.membership.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * 应用级 membership 领域对象（P4-SPEC-RBAC §3.2）：一行 = 某用户在某 app 的 app 级角色；
 * 生效规则 = 单调取大（§3.4，effective = max(tenantRole, membershipRole)）。
 * role wire 值封闭于 {admin, editor, viewer}（ck_membership_role CHECK + RoleAuthorizer.Role）。
 */
public record AppMembership(UUID id, UUID tenantId, UUID appId, UUID userId,
                            String role, Instant createdAt, Instant updatedAt) {
}
