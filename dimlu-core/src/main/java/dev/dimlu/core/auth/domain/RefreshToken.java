package dev.dimlu.core.auth.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * 刷新凭证（P2-SPEC-JWT §3.2）：DB 只存 sha256（tokenHash），原文永不落库/入日志。
 * rotatedAt 非 NULL = 已轮换吊销；再用触发重用检测（§5.4）。
 */
public record RefreshToken(UUID id, UUID userId, String tokenHash, Instant expiresAt,
                           Instant rotatedAt, Instant revokedAt) {

    /** 已轮换或已吊销的行再次出现 = 重用信号（§4.2 #17）。 */
    public boolean consumed() {
        return rotatedAt != null || revokedAt != null;
    }

    public boolean expiredAt(Instant now) {
        return !expiresAt.isAfter(now);
    }
}
