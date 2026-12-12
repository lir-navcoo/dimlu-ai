package dev.dimlu.core.auth.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * 用户实体（P2-SPEC-JWT §3.1）。username 全局唯一（不含 tenant_id，§3.3）；
 * passwordHash 为 bcrypt cost 12，永不记日志、永不回传（AC-JWT-19）。
 */
public record AuthUser(UUID id, UUID tenantId, String username, String passwordHash,
                       String status, int failedAttempts, Instant lockedUntil) {

    public boolean active() {
        return "active".equals(status);
    }

    public boolean lockedAt(Instant now) {
        return lockedUntil != null && lockedUntil.isAfter(now);
    }
}
