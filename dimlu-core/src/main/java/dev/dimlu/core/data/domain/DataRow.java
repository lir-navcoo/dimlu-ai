package dev.dimlu.core.data.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * 自建业务数据行（P4-SPEC-DATA §2.3）：通用 JSONB 行表，不做动态 DDL。
 * 归属 = tenant_id（拦截器注入）+ app_id（URL 校验）；version 用于 PATCH CAS（E05）。
 */
public record DataRow(
        UUID id,
        UUID appId,
        String modelId,
        String dataJson,
        long version,
        Instant createdAt,
        Instant updatedAt,
        Instant deletedAt) {
}
