package dev.dimlu.core.auth;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import dev.dimlu.core.auth.domain.AuthUser;
import dev.dimlu.core.auth.domain.RefreshToken;
import dev.dimlu.core.auth.port.RefreshTokenRepository;
import dev.dimlu.core.auth.port.UserRepository;

/** 认证测试用内存端口实现：语义与 UserMapper.xml / RefreshTokenMapper.xml 一致。 */
public final class AuthFakes {

    private AuthFakes() {}

    public static class FakeUsers implements UserRepository {
        public final Map<UUID, AuthUser> data = new ConcurrentHashMap<>();

        @Override public Optional<AuthUser> findByUsername(String username) {
            return data.values().stream().filter(u -> u.username().equals(username)).findFirst();
        }

        @Override public Optional<AuthUser> findById(UUID id) {
            return Optional.ofNullable(data.get(id));
        }

        /** 与真实 SQL 语义一致：原子自增；第 5 次连续失败同语句置 locked_until=now()+15min。 */
        @Override public void recordFailedAttempt(UUID userId) {
            AuthUser u = data.get(userId);
            if (u == null) return;
            int attempts = u.failedAttempts() + 1;
            Instant lockedUntil = attempts >= 5 ? Instant.now().plus(Duration.ofMinutes(15))
                    : u.lockedUntil();
            data.put(userId, new AuthUser(u.id(), u.tenantId(), u.username(), u.passwordHash(),
                    u.status(), attempts, lockedUntil, u.role()));
        }

        @Override public void resetFailures(UUID userId) {
            AuthUser u = data.get(userId);
            if (u == null) return;
            data.put(userId, new AuthUser(u.id(), u.tenantId(), u.username(), u.passwordHash(),
                    u.status(), 0, null, u.role()));
        }

        @Override public java.util.List<dev.dimlu.core.auth.domain.ActiveTenantUser> findActiveUsersByTenant() {
            return java.util.List.of();
        }
    }

    public static class FakeRefreshTokens implements RefreshTokenRepository {
        public final Map<String, RefreshToken> byHash = new ConcurrentHashMap<>();

        @Override public void insert(RefreshToken token) {
            byHash.put(token.tokenHash(), token);
        }

        @Override public Optional<RefreshToken> findByHash(String tokenHash) {
            return Optional.ofNullable(byHash.get(tokenHash));
        }

        /** 守卫语义与 markRotated SQL 一致：仅未轮换未吊销行生效。 */
        @Override public int markRotated(UUID id) {
            RefreshToken row = byHash.values().stream().filter(t -> t.id().equals(id)).findFirst().orElse(null);
            if (row == null || row.consumed()) return 0;
            byHash.put(row.tokenHash(), new RefreshToken(row.id(), row.userId(), row.tokenHash(),
                    row.expiresAt(), Instant.now(), row.revokedAt()));
            return 1;
        }

        @Override public void markRevoked(UUID id) {
            RefreshToken row = byHash.values().stream().filter(t -> t.id().equals(id)).findFirst().orElse(null);
            if (row == null || row.revokedAt() != null) return;
            byHash.put(row.tokenHash(), new RefreshToken(row.id(), row.userId(), row.tokenHash(),
                    row.expiresAt(), row.rotatedAt(), Instant.now()));
        }

        /** 与 revokeAllActiveForUser SQL 一致：全部未过期、未轮换、未吊销行。 */
        @Override public int revokeAllActiveForUser(UUID userId) {
            int[] count = {0};
            byHash.replaceAll((hash, t) -> {
                if (!t.userId().equals(userId) || t.consumed() || t.expiredAt(Instant.now())) return t;
                count[0]++;
                return new RefreshToken(t.id(), t.userId(), t.tokenHash(), t.expiresAt(), t.rotatedAt(),
                        Instant.now());
            });
            return count[0];
        }
    }
}
