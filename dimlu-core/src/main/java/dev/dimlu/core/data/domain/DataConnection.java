package dev.dimlu.core.data.domain;

import java.time.Instant;
import java.util.UUID;

/** 外部连接声明（P4-SPEC-DATA §2.4）：credential_env 只存环境变量名，凭据值永不落库。 */
public record DataConnection(
        UUID id,
        UUID appId,
        String name,
        String kind,
        String endpoint,
        String credentialEnv,
        UUID createdBy,
        Instant createdAt,
        Instant updatedAt,
        Instant deletedAt) {
}
