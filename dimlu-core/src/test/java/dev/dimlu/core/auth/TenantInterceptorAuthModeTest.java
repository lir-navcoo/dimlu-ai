package dev.dimlu.core.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.auth.application.JwtCodec;
import dev.dimlu.core.common.config.AuthModeGuard;
import dev.dimlu.core.common.config.DimluProperties;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.common.context.TenantInterceptor;

/**
 * 双模式分派（P2-SPEC-JWT §7.1 / §4.3 / AC-JWT-05/09/16）：
 * env 模式逐字节回归（env 注入不变）；jwt 模式 tid/sub 只信 JWT claims、401 带 WWW-Authenticate。
 */
class TenantInterceptorAuthModeTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();

    private JwtCodec codec;

    @BeforeEach
    void setUp() {
        codec = new JwtCodec(AuthApiTest.guardForJwtMode());
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private static TenantInterceptor jwtInterceptor() {
        return new TenantInterceptor(new DimluProperties(), AuthApiTest.guardForJwtMode(),
                new JwtCodec(AuthApiTest.guardForJwtMode()), new ObjectMapper());
    }

    /** env 模式：guard 与 interceptor 共享同一 props（与 Spring 装配一致）。 */
    private static TenantInterceptor envInterceptor() {
        DimluProperties props = new DimluProperties();
        props.setTenantId(TENANT);
        props.setUserId(USER);
        props.getAuth().setMode("env");
        AuthModeGuard guard = new AuthModeGuard(props);
        return new TenantInterceptor(props, guard, new JwtCodec(guard), new ObjectMapper());
    }

    private static AuthModeGuard envGuard() {
        DimluProperties props = new DimluProperties();
        props.setTenantId(TENANT);
        props.setUserId(USER);
        props.getAuth().setMode("env");
        return new AuthModeGuard(props);
    }

    // ---- AC-JWT-16：env 模式行为与 P1 一致（env 注入，无 token 校验）----

    @Test
    void envModeInjectsFromPropertiesIgnoringBearer() throws IOException {
        TenantInterceptor interceptor = envInterceptor();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/apps");
        request.addHeader("Authorization", "Bearer garbage-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        boolean proceed = interceptor.preHandle(request, response, new Object());
        assertThat(proceed).isTrue();
        assertThat(TenantContext.tenantId()).isEqualTo(TENANT);
        assertThat(TenantContext.userId()).isEqualTo(USER);
        assertThat(response.getStatus()).isEqualTo(200);
    }

    // ---- AC-JWT-05：jwt 模式无 Authorization -> 401 missing_token + WWW-Authenticate ----

    @Test
    void jwtModeWithoutBearerReturns401MissingToken() throws IOException {
        TenantInterceptor interceptor = jwtInterceptor();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/apps");
        MockHttpServletResponse response = new MockHttpServletResponse();
        boolean proceed = interceptor.preHandle(request, response, new Object());
        assertThat(proceed).isFalse();
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getHeader("WWW-Authenticate")).isEqualTo("Bearer");
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).contains("UNAUTHENTICATED").contains("missing_token");
        assertThat(TenantContext.requestId()).isEqualTo(response.getHeader("X-Request-Id"));
    }

    @Test
    void jwtModeWithGarbageBearerReturnsInvalidToken() throws IOException {
        TenantInterceptor interceptor = jwtInterceptor();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/apps");
        request.addHeader("Authorization", "Bearer garbage.token.value");
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertThat(interceptor.preHandle(request, response, new Object())).isFalse();
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString(StandardCharsets.UTF_8)).contains("invalid_token");
    }

    @Test
    void jwtModeWithExpiredBearerReturnsExpiredToken() throws IOException {
        TenantInterceptor interceptor = jwtInterceptor();
        String token = codec.issue(USER, TENANT, "admin", Instant.now().minusSeconds(900));
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/apps");
        request.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertThat(interceptor.preHandle(request, response, new Object())).isFalse();
        assertThat(response.getContentAsString(StandardCharsets.UTF_8)).contains("expired_token");
    }

    // ---- AC-JWT-09：验证通过 token 的 tid/sub 是 TenantContext 唯一来源 ----

    @Test
    void jwtModeSetsTenantContextFromTokenClaimsOnly() throws IOException {
        TenantInterceptor interceptor = jwtInterceptor();
        String token = codec.issue(USER, TENANT, "admin", Instant.now());
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/apps");
        // 请求中任何租户字段被忽略：header/body 不参与（§7.1）
        request.addHeader("Authorization", "Bearer " + token);
        request.addHeader("X-Tenant-Id", UUID.randomUUID().toString());
        request.addHeader("X-User-Id", UUID.randomUUID().toString());
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertThat(interceptor.preHandle(request, response, new Object())).isTrue();
        assertThat(TenantContext.tenantId()).isEqualTo(TENANT);
        assertThat(TenantContext.userId()).isEqualTo(USER);
        assertThat(response.getStatus()).isEqualTo(200);
    }

    // ---- §4.3：jwt 模式下 /api/v1/auth/** 与 /internal/** 免认证，requestId 照常注入 ----

    @Test
    void jwtModeSkipsAuthPathsAndInternalWithoutTenantContext() throws IOException {
        TenantInterceptor interceptor = jwtInterceptor();
        for (String uri : new String[] {"/api/v1/auth/login", "/api/v1/auth/refresh",
                "/api/v1/auth/logout", "/internal/health", "/internal/storage/capabilities"}) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
            MockHttpServletResponse response = new MockHttpServletResponse();
            assertThat(interceptor.preHandle(request, response, new Object())).isTrue();
            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(request.getHeader("X-Request-Id") == null
                    ? TenantContext.requestId() : TenantContext.requestId()).isNotEmpty();
            TenantContext.clear();
        }
    }

    @Test
    void envModeSkipsAuthPathsUnchanged() throws IOException {
        TenantInterceptor interceptor = envInterceptor();
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertThat(interceptor.preHandle(request, response, new Object())).isTrue();
        assertThat(TenantContext.tenantId()).isEqualTo(TENANT);
    }
}
