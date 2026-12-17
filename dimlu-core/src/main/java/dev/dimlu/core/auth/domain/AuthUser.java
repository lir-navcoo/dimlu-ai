package dev.dimlu.core.auth.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * 用户实体（P2-SPEC-JWT §3.1；P4-SPEC-RBAC §3.1 增租户级 role）。username 全局唯一
 * （不含 tenant_id，§3.3）；passwordHash 为 bcrypt cost 12，永不记日志、永不回传（AC-JWT-19）。
 * role wire 值封闭于 {admin, editor, viewer}（ck_users_role CHECK 承接）。
 */
public record AuthUser(UUID id, UUID tenantId, String username, String passwordHash,
                       String status, int failedAttempts, Instant lockedUntil, String role) {

    public boolean active() {
        return "active".equals(status);
    }

    public boolean lockedAt(Instant now) {
        return lockedUntil != null && lockedUntil.isAfter(now);
    }
}
