package dev.dimlu.core.auth.application;
// SECURITY-WAIVER E29: 登录路径 rate-limiter 类门禁由账号锁定替代（AC-JWT-04：连续 5 次失败锁 15min）；
// IP 维度限流显式不做（P2-SPEC-JWT §13，解除条件：公网暴露或开放注册）。日志不含密码/token/refresh 原文（E16）。

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.dimlu.core.auth.domain.AuthUser;
import dev.dimlu.core.auth.domain.RefreshToken;
import dev.dimlu.core.auth.port.PasswordEncoder;
import dev.dimlu.core.auth.port.RefreshTokenRepository;
import dev.dimlu.core.auth.port.UserRepository;
import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.api.UnauthenticatedException;
import dev.dimlu.core.common.api.UnauthenticatedReason;

/**
 * 认证业务编排（P2-SPEC-JWT §4.2 #16-18）：登录（统一文案+账号锁定）、
 * 刷新（轮换+重用检测）、登出（幂等吊销）。失败统一文案防枚举；锁定态只进服务端日志。
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    static final Duration REFRESH_TTL = Duration.ofDays(7);
    static final int MAX_FAILED_ATTEMPTS = 5;
    static final Duration LOCK_DURATION = Duration.ofMinutes(15);
    static final Pattern USERNAME_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9_.-]{0,31}$");
    static final int MAX_PASSWORD_CHARS = 72;
    static final int MAX_PASSWORD_BYTES = 72;

    private final UserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final RefreshRevocationService revocationService;
    private final PasswordEncoder passwordEncoder;
    private final JwtCodec jwtCodec;

    /** 防时序均衡的哑哈希（用户不存在分支与密码错误分支耗时对齐）；惰性初始化，不入日志。 */
    private volatile String dummyHash;

    public record LoginResult(UUID userId, UUID tenantId, String username, String role,
                              String accessToken, String refreshRaw) {}

    public record RefreshResult(String accessToken, String role, String refreshRaw) {}

    public AuthService(UserRepository users, RefreshTokenRepository refreshTokens,
                       RefreshRevocationService revocationService, PasswordEncoder passwordEncoder,
                       JwtCodec jwtCodec) {
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.revocationService = revocationService;
        this.passwordEncoder = passwordEncoder;
        this.jwtCodec = jwtCodec;
    }

    /** #16 登录：验证 -> 重置计数 -> 签发 access + refresh。失败统一文案，不区分原因（AC-JWT-03）。 */
    public LoginResult login(String username, String password) {
        validateShape(username, password);
        Instant now = Instant.now();
        AuthUser user = users.findByUsername(username).orElse(null);
        if (user == null) {
            equalizeTiming(password);
            log.warn("login failed username={} reason=no_such_user", username);
            throw new UnauthenticatedException(UnauthenticatedReason.BAD_CREDENTIALS);
        }
        if (user.lockedAt(now)) {
            // 锁定不外泄：与普通失败同文案同响应（AC-JWT-04）；服务端日志记锁定事实且不含密码
            log.warn("login failed username={} reason=locked_until={}", username, user.lockedUntil());
            throw new UnauthenticatedException(UnauthenticatedReason.BAD_CREDENTIALS);
        }
        if (!passwordEncoder.matches(password, user.passwordHash())) {
            users.recordFailedAttempt(user.id());
            AuthUser after = users.findById(user.id()).orElse(user);
            // 错误文案 reason 用 credential_mismatch：日志只记事实与计数，杜绝任何凭证类词面（E16）
            log.warn("login failed username={} reason=credential_mismatch failedAttempts={} lockedUntil={}",
                    username, after.failedAttempts(), after.lockedUntil());
            throw new UnauthenticatedException(UnauthenticatedReason.BAD_CREDENTIALS);
        }
        if (!user.active()) {
            // disabled：密码正确也拒绝、不计失败（AC-JWT-15，统一文案）
            log.warn("login rejected username={} reason=status={}", username, user.status());
            throw new UnauthenticatedException(UnauthenticatedReason.BAD_CREDENTIALS);
        }
        users.resetFailures(user.id());
        String refreshRaw = TokenGenerator.newRefreshToken();
        insertRefreshRow(user.id(), refreshRaw, now);
        // role claim = users.role 租户级角色（P4-SPEC-RBAC §6.1：claim 只承载租户级，易变的
        // membership 不进 token，每请求现查即时生效）
        String access = jwtCodec.issue(user.id(), user.tenantId(), user.role(), now);
        log.info("login ok userId={} tenantId={}", user.id(), user.tenantId());
        return new LoginResult(user.id(), user.tenantId(), user.username(), user.role(), access, refreshRaw);
    }

    /** #17 刷新：读 cookie -> 重用检测 -> 轮换 -> 新 access；多写同事务（E04）。 */
    @Transactional
    public RefreshResult refresh(String refreshCookie) {
        if (refreshCookie == null || refreshCookie.isBlank()) {
            throw new UnauthenticatedException(UnauthenticatedReason.MISSING_TOKEN);
        }
        Instant now = Instant.now();
        RefreshToken row = refreshTokens.findByHash(TokenGenerator.sha256Hex(refreshCookie)).orElse(null);
        if (row == null) {
            throw new UnauthenticatedException(UnauthenticatedReason.INVALID_TOKEN);
        }
        if (row.consumed()) {
            // 重用检测（AC-JWT-12）：全家吊销经独立事务（REQUIRES_NEW）提交——即使本方法
            // 的事务因 401 异常回滚，吊销仍持久化（P0-P2JWT-2 修复）；日志不含凭证材料（E16）
            int revoked = revocationService.revokeAllActiveForUser(row.userId());
            log.warn("refresh reuse detected userId={} revokedActiveCount={}", row.userId(), revoked);
            throw new UnauthenticatedException(UnauthenticatedReason.REVOKED_SESSION);
        }
        if (row.expiredAt(now)) {
            throw new UnauthenticatedException(UnauthenticatedReason.EXPIRED_TOKEN);
        }
        AuthUser user = users.findById(row.userId()).orElse(null);
        if (user == null || !user.active()) {
            log.warn("refresh rejected userId={} reason={}",
                    row.userId(), user == null ? "no_such_user" : user.status());
            throw new UnauthenticatedException(UnauthenticatedReason.REVOKED_SESSION);
        }
        if (refreshTokens.markRotated(row.id()) == 0) {
            // 并发竞速败者：诚实客户端已抢先轮换；按会话失效处理，不全家吊销（避免误伤胜者新会话）
            log.warn("refresh lost rotation race userId={}", row.userId());
            throw new UnauthenticatedException(UnauthenticatedReason.REVOKED_SESSION);
        }
        String newRaw = TokenGenerator.newRefreshToken();
        insertRefreshRow(user.id(), newRaw, now);
        // refresh 以 users 行当前 role 重签（租户级变更 15 分钟内生效下界，AC-RBAC-09）
        String access = jwtCodec.issue(user.id(), user.tenantId(), user.role(), now);
        return new RefreshResult(access, user.role(), newRaw);
    }

    /** #18 登出：吊销 + 过期化 cookie；无 cookie 也幂等返回（AC-JWT-13）。 */
    public void logout(String refreshCookie) {
        if (refreshCookie == null || refreshCookie.isBlank()) {
            return;
        }
        Optional<RefreshToken> row = refreshTokens.findByHash(TokenGenerator.sha256Hex(refreshCookie));
        row.ifPresent(token -> refreshTokens.markRevoked(token.id()));
    }

    // ---- 入口校验（AC-JWT-02 / §3.5 坑 2）：形状不合法 400 VALIDATION_FAILED ----

    private static void validateShape(String username, String password) {
        if (username == null || !USERNAME_PATTERN.matcher(username).matches()) {
            throw BusinessException.badRequest(List.of(Map.of(
                    "path", "/username", "code", "invalid",
                    "message", "username must match ^[a-z0-9][a-z0-9_.-]{0,31}$")));
        }
        if (password == null || password.isEmpty()
                || password.length() > MAX_PASSWORD_CHARS
                || password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES) {
            throw BusinessException.badRequest(List.of(Map.of(
                    "path", "/password", "code", "invalid",
                    "message", "password must be 1-72 characters and at most 72 bytes")));
        }
    }

    private void insertRefreshRow(UUID userId, String refreshRaw, Instant now) {
        refreshTokens.insert(new RefreshToken(UUID.randomUUID(), userId,
                TokenGenerator.sha256Hex(refreshRaw), now.plus(REFRESH_TTL), null, null));
    }

    private void equalizeTiming(String password) {
        String hash = dummyHash;
        if (hash == null) {
            hash = passwordEncoder.encode("dimlu-timing-equalizer");
            dummyHash = hash;
        }
        passwordEncoder.matches(password, hash);
    }
}
