package dev.dimlu.core.membership.port;

import java.util.UUID;

/**
 * membership 变更审计行（P4-SPEC-RBAC §3.7，纪律 = C7 api_write_audit 先例同款）：
 * 同事务落库（含被拒操作 403/404）；不含请求体；只增不改不删（无 UPDATE/DELETE 代码路径）；
 * requestId 与信封贯穿（E16 同源）。old_role/new_role diff 列 = 授权变更审计的核心价值。
 */
public record AppMembershipAuditEntry(UUID tenantId, UUID operatorId, UUID targetUserId,
                                      UUID appId, String action, String oldRole, String newRole,
                                      String requestId, int statusCode) {

    public static final String ACTION_UPSERT = "upsert";
    public static final String ACTION_REMOVE = "remove";
}
