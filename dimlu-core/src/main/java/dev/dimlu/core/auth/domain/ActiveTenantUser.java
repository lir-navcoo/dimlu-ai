package dev.dimlu.core.auth.domain;

import java.util.UUID;

/**
 * jwt 模式启动探针的租户来源行（P2-SPEC-JWT §7.5）：
 * 每个租户任取一个 active 用户 —— 租户从用户行解析，与登录模型同源。
 */
public record ActiveTenantUser(UUID tenantId, UUID userId) {}
