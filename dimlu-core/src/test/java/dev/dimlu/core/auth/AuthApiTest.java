package dev.dimlu.core.auth;
// SECURITY-WAIVER E16: 本测试断言日志不含密码/refresh 原文（AC-JWT-19 证据）。

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import jakarta.servlet.http.Cookie;

import org.springframework.http.MediaType;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import dev.dimlu.core.auth.api.AuthController;
import dev.dimlu.core.auth.application.AuthService;
import dev.dimlu.core.auth.application.JwtCodec;
import dev.dimlu.core.auth.application.RefreshRevocationService;
import dev.dimlu.core.auth.application.TokenGenerator;
import dev.dimlu.core.auth.domain.AuthUser;
import dev.dimlu.core.auth.domain.RefreshToken;
import dev.dimlu.core.auth.infra.BCryptPasswordEncoderAdapter;
import dev.dimlu.core.common.api.GlobalExceptionHandler;
import dev.dimlu.core.common.api.UnauthenticatedReason;
import dev.dimlu.core.common.config.AuthModeGuard;
import dev.dimlu.core.common.config.DimluProperties;
import dev.dimlu.core.infra.config.TenantLineConfig;

/**
 * 认证端点契约测试（P2-SPEC-JWT AC-JWT-01~04/11~13/15/19/20）。
 * 密码哈希用 cost 4 加速（生产 cost 12 语义等价，仅耗时差异）。
 */
class AuthApiTest {

    private static final String LOGIN = "{\"username\":\"%s\",\"password\":\"%s\"}";
    private static final UUID TENANT = UUID.randomUUID();

    private AuthFakes.FakeUsers users;
    private AuthFakes.FakeRefreshTokens refreshTokens;
    private AuthService service;
    private MockMvc mvc;
    private ListAppender<ILoggingEvent> logAppender;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);

    @BeforeEach
    void setUp() {
        users = new AuthFakes.FakeUsers();
        refreshTokens = new AuthFakes.FakeRefreshTokens();
        JwtCodec codec = new JwtCodec(guardForJwtMode());
        service = new AuthService(users, refreshTokens, new RefreshRevocationService(refreshTokens),
                new BCryptPasswordEncoderAdapter(encoder), codec);
        mvc = MockMvcBuilders.standaloneSetup(new AuthController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        logAppender = new ListAppender<>();
        logAppender.start();
        ((Logger) LoggerFactory.getLogger(AuthService.class)).addAppender(logAppender);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(AuthService.class)).detachAndStopAllAppenders();
    }

    static AuthModeGuard guardForJwtMode() {
        DimluProperties props = new DimluProperties();
        props.getAuth().setMode("jwt");
        props.getAuth().setJwtSecret("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef");
        return new AuthModeGuard(props);
    }

    private UUID seedUser(String username, String rawPassword) {
        return seedUser(username, rawPassword, "admin");
    }

    /** P4-B5 RBAC：可指定租户级角色（默认 admin——存量用户全 admin 权限零减损语义）。 */
    private UUID seedUser(String username, String rawPassword, String role) {
        UUID id = UUID.randomUUID();
        users.data.put(id, new AuthUser(id, TENANT, username, encoder.encode(rawPassword),
                "active", 0, null, role));
        return id;
    }

    private String cookieOf(MvcResult result) {
        String setCookie = result.getResponse().getHeader("Set-Cookie");
        assertThat(setCookie).isNotNull().startsWith("dimlu_refresh=");
        return setCookie.substring("dimlu_refresh=".length(), setCookie.indexOf(';'));
    }

    private void assertCookieAttributes(MvcResult result) {
        String setCookie = result.getResponse().getHeader("Set-Cookie");
        assertThat(setCookie).contains("HttpOnly").contains("Secure").contains("SameSite=Strict")
                .contains("Path=/api/v1/auth").contains("Max-Age=604800");
    }

    // ---- AC-JWT-01：登录成功形状 + Set-Cookie 属性 ----

    @Test
    void loginSuccessReturnsContractShapeAndCookie() throws Exception {
        seedUser("ops.user", "right-password");
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(LOGIN.formatted("ops.user", "right-password")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.data.expiresIn").value(900))
                .andExpect(jsonPath("$.data.user.username").value("ops.user"))
                .andExpect(jsonPath("$.data.user.tenantId").value(TENANT.toString()))
                .andExpect(jsonPath("$.data.accessToken").isNotEmpty())
                .andDo(r -> assertCookieAttributes(r));
    }

    // ---- AC-JWT-02：形状不合法 400 ----

    @Test
    void malformedShapeReturns400() throws Exception {
        seedUser("ops.user", "right-password");
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(LOGIN.formatted("Bad_Upper", "right-password")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"ops.user\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(LOGIN.formatted("ops.user", "x".repeat(73))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        // 72 字节上限内合法（CJK 24 字符 = 72 字节）
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"ops.user\",\"password\":\"" + "密".repeat(24) + "\"}"))
                .andExpect(status().isUnauthorized());  // 通过形状校验，进入认证分支
    }

    // ---- AC-JWT-03：失败统一文案，未知用户与密码错误逐字节一致 ----

    @Test
    void unknownUserAndWrongPasswordAreByteIdentical() throws Exception {
        seedUser("ops.user", "right-password");
        MvcResult unknown = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(LOGIN.formatted("no.such.user", "whatever")))
                .andExpect(status().isUnauthorized()).andReturn();
        MvcResult wrongPwd = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(LOGIN.formatted("ops.user", "wrong-password")))
                .andExpect(status().isUnauthorized()).andReturn();
        assertThat(wrongPwd.getResponse().getContentAsString())
                .isEqualTo(unknown.getResponse().getContentAsString());
        assertThat(unknown.getResponse().getContentAsString()).contains("账号或密码错误")
                .contains("bad_credentials").contains("UNAUTHENTICATED");
    }

    // ---- AC-JWT-04：5 次失败锁定；锁定期间正确密码也 401 且逐字节一致；日志不含密码 ----

    @Test
    void lockoutAfterFiveFailuresAndCorrectPasswordStillRejectedWithUniformBody() throws Exception {
        UUID userId = seedUser("ops.user", "right-password");
        MvcResult lockedResult = null;
        for (int i = 0; i < 5; i++) {
            MvcResult r = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                            .content(LOGIN.formatted("ops.user", "wrong-" + i)))
                    .andExpect(status().isUnauthorized()).andReturn();
            lockedResult = i == 4 ? r : null;
        }
        assertThat(users.data.get(userId).lockedUntil()).isNotNull();
        // 锁定期间：正确密码也 401，与普通失败逐字节一致
        MvcResult correctWhileLocked = mvc.perform(
                        post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                                .content(LOGIN.formatted("ops.user", "right-password")))
                .andExpect(status().isUnauthorized()).andReturn();
        assertThat(correctWhileLocked.getResponse().getContentAsString())
                .isEqualTo(lockedResult.getResponse().getContentAsString());
        // 服务端日志记录锁定事实且不含密码（AC-JWT-04/19）
        List<String> messages = logAppender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        assertThat(messages.stream().anyMatch(m -> m.contains("lockedUntil="))).isTrue();
        assertThat(messages.stream().noneMatch(m -> m.contains("right-password")
                || m.contains("wrong-"))).isTrue();
    }

    @Test
    void successfulLoginResetsFailureCounter() throws Exception {
        UUID userId = seedUser("ops.user", "right-password");
        for (int i = 0; i < 3; i++) {
            mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                            .content(LOGIN.formatted("ops.user", "wrong-" + i)))
                    .andExpect(status().isUnauthorized());
        }
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(LOGIN.formatted("ops.user", "right-password")))
                .andExpect(status().isOk());
        assertThat(users.data.get(userId).failedAttempts()).isZero();
    }

    // ---- AC-JWT-15：disabled 拒绝登录，统一文案 ----

    @Test
    void disabledUserRejectedWithUniformBody() throws Exception {
        UUID id = seedUser("ops.user", "right-password");
        AuthUser u = users.data.get(id);
        users.data.put(id, new AuthUser(u.id(), u.tenantId(), u.username(), u.passwordHash(),
                "disabled", 0, null, u.role()));
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(LOGIN.formatted("ops.user", "right-password")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("账号或密码错误"));
    }

    // ---- AC-JWT-11：refresh 轮换（旧行即刻 rotated_at）----

    @Test
    void refreshRotatesAndIssuesNewCookie() throws Exception {
        seedUser("ops.user", "right-password");
        MvcResult login = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(LOGIN.formatted("ops.user", "right-password")))
                .andExpect(status().isOk()).andReturn();
        String firstRefresh = cookieOf(login);

        MvcResult refresh = mvc.perform(post("/api/v1/auth/refresh")
                        .cookie(new Cookie("dimlu_refresh", firstRefresh)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.data.expiresIn").value(900))
                .andExpect(jsonPath("$.data.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.data.user").doesNotExist())
                .andReturn();
        assertCookieAttributes(refresh);
        String secondRefresh = cookieOf(refresh);
        assertThat(secondRefresh).isNotEqualTo(firstRefresh);
        // 旧行已轮换
        RefreshToken oldRow = refreshTokens.byHash.get(TokenGenerator.sha256Hex(firstRefresh));
        assertThat(oldRow.rotatedAt()).isNotNull();
    }

    // ---- AC-JWT-12：重用检测 -> 全家吊销 + revoked_session ----

    @Test
    void refreshReuseRevokesAllActiveTokensOfUser() throws Exception {
        UUID userId = seedUser("ops.user", "right-password");
        MvcResult login = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(LOGIN.formatted("ops.user", "right-password")))
                .andExpect(status().isOk()).andReturn();
        String firstRefresh = cookieOf(login);
        // 先签发一个并行活跃 token（模拟第二个设备）
        String parallelRaw = TokenGenerator.newRefreshToken();
        refreshTokens.insert(new RefreshToken(UUID.randomUUID(), userId,
                TokenGenerator.sha256Hex(parallelRaw), Instant.now().plusSeconds(3600), null, null));

        mvc.perform(post("/api/v1/auth/refresh").cookie(new Cookie("dimlu_refresh", firstRefresh)))
                .andExpect(status().isOk());
        // 旧值再用 -> 重用检测
        mvc.perform(post("/api/v1/auth/refresh").cookie(new Cookie("dimlu_refresh", firstRefresh)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.data.reason").value(UnauthenticatedReason.REVOKED_SESSION.wireValue()));
        // 并行 token（未轮换活跃行）已被吊销
        assertThat(refreshTokens.byHash.get(TokenGenerator.sha256Hex(parallelRaw)).revokedAt()).isNotNull();
        // 旧行保持 rotated_at 置位（契约 SQL：重用吊销只覆盖未轮换行，旧行由 rotated_at 已失效）
        RefreshToken rotatedRow = refreshTokens.byHash.get(TokenGenerator.sha256Hex(firstRefresh));
        assertThat(rotatedRow.rotatedAt()).isNotNull();
        // 轮换产出的新 token 行（未轮换）也已被全家吊销
        refreshTokens.byHash.values().stream()
                .filter(t -> t.userId().equals(userId))
                .forEach(t -> assertThat(t.rotatedAt() != null || t.revokedAt() != null)
                        .as("row %s 应已失效", t.id()).isTrue());
    }

    @Test
    void refreshWithoutCookieIsMissingTokenAndGarbageIsInvalidToken() throws Exception {
        mvc.perform(post("/api/v1/auth/refresh"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.data.reason").value("missing_token"));
        mvc.perform(post("/api/v1/auth/refresh").cookie(new Cookie("dimlu_refresh", "not-a-real-token")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.data.reason").value("invalid_token"));
    }

    @Test
    void expiredRefreshRowReturnsExpiredToken() throws Exception {
        UUID userId = seedUser("ops.user", "right-password");
        String raw = TokenGenerator.newRefreshToken();
        refreshTokens.insert(new RefreshToken(UUID.randomUUID(), userId,
                TokenGenerator.sha256Hex(raw), Instant.now().minusSeconds(60), null, null));
        mvc.perform(post("/api/v1/auth/refresh").cookie(new Cookie("dimlu_refresh", raw)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.data.reason").value("expired_token"));
    }

    // ---- AC-JWT-13：登出吊销 + 过期化 cookie；重复登出幂等 ----

    @Test
    void logoutRevokesAndExpiresCookieAndIsIdempotent() throws Exception {
        seedUser("ops.user", "right-password");
        MvcResult login = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(LOGIN.formatted("ops.user", "right-password")))
                .andExpect(status().isOk()).andReturn();
        String refreshRaw = cookieOf(login);

        MvcResult logout = mvc.perform(post("/api/v1/auth/logout")
                        .cookie(new Cookie("dimlu_refresh", refreshRaw)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        assertThat(logout.getResponse().getHeader("Set-Cookie")).contains("Max-Age=0");
        assertThat(refreshTokens.byHash.get(TokenGenerator.sha256Hex(refreshRaw)).revokedAt()).isNotNull();
        // 登出后再 refresh -> revoked_session
        mvc.perform(post("/api/v1/auth/refresh").cookie(new Cookie("dimlu_refresh", refreshRaw)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.data.reason").value("revoked_session"));
        // 重复登出：200 幂等
        mvc.perform(post("/api/v1/auth/logout").cookie(new Cookie("dimlu_refresh", refreshRaw)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
        // 无 cookie 登出：200 幂等
        mvc.perform(post("/api/v1/auth/logout")).andExpect(status().isOk());
    }

    // ---- AC-JWT-20：users/refresh_tokens 不进 TENANT_TABLES ----

    @Test
    void authTablesStayOutsideTenantIsolation() {
        List<String> tables = new ArrayList<>(new TenantLineConfig().tenantTables());
        assertThat(tables).doesNotContain("users").doesNotContain("refresh_tokens");
    }

    // ---- 日志脱敏：refresh 原文不出现在任何日志（AC-JWT-19）----

    @Test
    void logsNeverContainRefreshRawMaterial() throws Exception {
        seedUser("ops.user", "right-password");
        MvcResult login = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(LOGIN.formatted("ops.user", "right-password")))
                .andExpect(status().isOk()).andReturn();
        String raw = cookieOf(login);
        mvc.perform(post("/api/v1/auth/refresh").cookie(new Cookie("dimlu_refresh", raw)))
                .andExpect(status().isOk());
        List<ILoggingEvent> events = new ArrayList<>(logAppender.list);
        assertThat(events.stream().map(ILoggingEvent::getFormattedMessage)
                .noneMatch(m -> m.contains(raw))).isTrue();
        assertThat(events.stream().noneMatch(e -> new String(e.getFormattedMessage()
                .getBytes(StandardCharsets.UTF_8)).contains("right-password"))).isTrue();
    }
}
