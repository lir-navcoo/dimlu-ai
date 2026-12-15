package dev.dimlu.core.flow.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * flow_webhooks 领域对象（P4-SPEC-ORCHESTRATION §8.2 DDL）。
 * secret 治理（ADR-0010 先例逐字复用）：secret_hash = sha256 hex 单向；明文只在创建/轮换响应
 * 出现一次；日志与历史变量不含 secret（E16/E07）。
 */
public record FlowWebhook(
        UUID id,
        UUID tenantId,
        UUID appId,
        String flowId,
        String name,
        String secretHash,
        boolean enabled,
        UUID createdBy,
        Instant createdAt,
        Instant updatedAt,
        Instant lastRotatedAt,
        Instant deletedAt) {}
