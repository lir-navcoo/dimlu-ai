package dev.dimlu.core.data.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * 外部连接声明（P4-SPEC-DATA §2.4 + P4-SPEC-INTEGRATION §15 双轨）：
 * credentialEnv 只存环境变量名、credentialCipher 只存 v1 密文（AES-256-GCM）；
 * 两者由 DB CHECK（num_nonnulls = 1）保证单来源，凭据值/明文永不落库。
 * credentialCipher 是服务端内部消费面（解密三消费点），任何 API 响应/日志零回显（§15.5）。
 */
public record DataConnection(
        UUID id,
        UUID appId,
        String name,
        String kind,
        String endpoint,
        String credentialEnv,
        String credentialCipher,
        UUID createdBy,
        Instant createdAt,
        Instant updatedAt,
        Instant deletedAt) {

    /** 凭据来源（§5.2 credentialSource 三端点回显；CHECK 保证恰一）。 */
    public String credentialSource() {
        return credentialCipher != null && !credentialCipher.isBlank() ? "encrypted" : "env";
    }
}
