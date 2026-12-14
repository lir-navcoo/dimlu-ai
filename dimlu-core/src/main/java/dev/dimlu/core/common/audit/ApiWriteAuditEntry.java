package dev.dimlu.core.common.audit;

import java.util.UUID;

/**
 * 写审计行值对象（P4-SPEC §3.3 契约 C7）：不含请求体（§3.3 审计纪律），
 * 归属列 tenant_id/api_key_id 由 recorder 按当前上下文解析，不取自请求。
 */
public record ApiWriteAuditEntry(
        UUID tenantId,
        UUID apiKeyId,
        String method,
        String path,
        String resourceType,
        UUID resourceId,
        String requestId,
        int statusCode) {
}
