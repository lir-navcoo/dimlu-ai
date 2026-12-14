package dev.dimlu.core.apikey.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * API Key 凭据（P4-SPEC §3.1/§5.1）：不透明随机串、库里只存 sha256 指纹，
 * key 明文仅在 #19 响应出现一次（AC-OA-03）；revoked_at 即软删（吊销即刻生效，§4.2 #21）。
 * 归属维度 = tenantId（E09）；createdBy 仅审计锚点（§5.2）。
 */
public record ApiKey(
        UUID id,
        UUID tenantId,
        String name,
        String keyHash,
        String keyPrefix,
        UUID createdBy,
        Instant createdAt,
        Instant lastUsedAt,
        Instant revokedAt,
        long version) {

    public boolean revoked() {
        return revokedAt != null;
    }
}
