package dev.dimlu.core.apikey;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.apikey.api.ApiKeyOpenApiGate;
import dev.dimlu.core.apikey.application.ApiKeyRateLimiter;
import dev.dimlu.core.common.context.TenantContext;

/**
 * 开放面门（P4-SPEC §2.2/§2.4/§6，AC-OA-02/09）：
 * 非开放端点对有效 key 404 不指名（#14 DELETE / auth / api-keys / internal / 方法不符）；
 * 开放端点直通；限流先行且 scope 按方法分（404 路径的 DELETE 也计写，防探测绕过）；
 * 用户态零改动直通（AC-OA-14）。
 */
class ApiKeyOpenApiGateTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID KEY_ID = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final UUID APP_ID = UUID.randomUUID();

    /** 记录 scope 调用的桩限流器。 */
    private static class StubLimiter extends ApiKeyRateLimiter {
        final List<ApiKeyRateLimiter.Scope> calls = new ArrayList<>();
        final ApiKeyRateLimiter.Decision decision;

        StubLimiter(ApiKeyRateLimiter.Decision decision) {
            super(null);
            this.decision = decision;
        }

        @Override
        public Decision check(UUID tenantId, UUID apiKeyId, Scope scope) {
            calls.add(scope);
            return decision;
        }
    }

    private static ApiKeyRateLimiter.Decision allowed(ApiKeyRateLimiter.Scope scope) {
        return new ApiKeyRateLimiter.Decision(true, scope == ApiKeyRateLimiter.Scope.READ ? 600 : 60,
                Instant.now().plusSeconds(30), scope);
    }

    private MockHttpServletResponse dispatch(ApiKeyOpenApiGate gate, String method, String uri)
            throws IOException {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        MockHttpServletResponse response = new MockHttpServletResponse();
        gate.preHandle(request, response, new Object());
        return response;
    }

    @BeforeEach
    void setUp() {
        TenantContext.setForApiKey(TENANT, KEY_ID, "req-key-state");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void openReadAndWritePathsProceed() throws IOException {
        ApiKeyOpenApiGate gate = new ApiKeyOpenApiGate(new StubLimiter(allowed(ApiKeyRateLimiter.Scope.READ)));
        for (String[] route : new String[][] {
                {"GET", "/api/v1/apps"},
                {"GET", "/api/v1/apps/" + APP_ID},
                {"GET", "/api/v1/apps/" + APP_ID + "/draft"},
                {"GET", "/api/v1/apps/" + APP_ID + "/releases"},
                {"GET", "/api/v1/apps/" + APP_ID + "/releases/1"},
                {"GET", "/api/v1/apps/" + APP_ID + "/releases/1/bundle"},
                {"GET", "/api/v1/apps/" + APP_ID + "/pointer"},
                {"POST", "/api/v1/apps"},
                {"PATCH", "/api/v1/apps/" + APP_ID},
                {"PUT", "/api/v1/apps/" + APP_ID + "/draft"},
                {"POST", "/api/v1/apps/" + APP_ID + "/draft/import"},
                {"POST", "/api/v1/apps/" + APP_ID + "/revisions"},
                {"POST", "/api/v1/apps/" + APP_ID + "/releases"},
                {"POST", "/api/v1/apps/" + APP_ID + "/pointer"}}) {
            assertThat(dispatch(gate, route[0], route[1]).getStatus()).as("%s %s", route[0], route[1])
                    .isEqualTo(200);
        }
    }

    @Test
    void nonOpenEndpointsReturn404WithoutNamingThem() throws IOException {
        ApiKeyOpenApiGate gate = new ApiKeyOpenApiGate(new StubLimiter(allowed(ApiKeyRateLimiter.Scope.WRITE)));
        for (String[] route : new String[][] {
                {"DELETE", "/api/v1/apps/" + APP_ID},           // #14 不开放（AC-OA-02）
                {"POST", "/api/v1/auth/login"},                  // auth 三端点
                {"POST", "/api/v1/auth/refresh"},
                {"GET", "/api/v1/api-keys"},                     // #19-21 key 不能造 key
                {"POST", "/api/v1/api-keys"},
                {"DELETE", "/api/v1/api-keys/" + KEY_ID},
                {"GET", "/internal/health"},                     // internal 前缀
                {"PUT", "/api/v1/apps"},                         // 开放路径方法不符
                {"GET", "/api/v1/apps/" + APP_ID + "/revisions"}, // 读方法打写端点
                {"DELETE", "/api/v1/apps/" + APP_ID + "/draft"},
                {"GET", "/api/v1/apps/" + APP_ID + "/releases/abc"}}) {
            MockHttpServletResponse response = dispatch(gate, route[0], route[1]);
            assertThat(response.getStatus()).as("%s %s", route[0], route[1]).isEqualTo(404);
            JsonNode body = MAPPER.readTree(response.getContentAsString(StandardCharsets.UTF_8));
            assertThat(body.get("code").asText()).isEqualTo("NOT_FOUND");
            // 不指名「端点存在但不对你开放」：message 与越权 404 信封同文案
            assertThat(body.get("message").asText()).isEqualTo("资源不存在或不属于当前租户");
        }
    }

    @Test
    void rateLimitRunsBeforeHidingSoForbiddenWritesStillCountAsWriteScope() throws IOException {
        StubLimiter limiter = new StubLimiter(allowed(ApiKeyRateLimiter.Scope.WRITE));
        ApiKeyOpenApiGate gate = new ApiKeyOpenApiGate(limiter);
        dispatch(gate, "DELETE", "/api/v1/apps/" + APP_ID); // 404，但先计写（§6 防探测刷计数绕过）
        dispatch(gate, "POST", "/api/v1/apps");
        dispatch(gate, "GET", "/api/v1/apps");
        assertThat(limiter.calls).containsExactly(
                ApiKeyRateLimiter.Scope.WRITE, ApiKeyRateLimiter.Scope.WRITE,
                ApiKeyRateLimiter.Scope.READ);
    }

    @Test
    void exhaustedWriteQuotaReturns429WithContractData() throws IOException {
        ApiKeyRateLimiter.Decision limited = new ApiKeyRateLimiter.Decision(false, 60,
                Instant.now().plusSeconds(42), ApiKeyRateLimiter.Scope.WRITE);
        ApiKeyOpenApiGate gate = new ApiKeyOpenApiGate(new StubLimiter(limited));
        MockHttpServletResponse response = dispatch(gate, "POST", "/api/v1/apps");
        assertThat(response.getStatus()).isEqualTo(429);
        assertThat(response.getHeader("Retry-After")).isNotNull();
        JsonNode body = MAPPER.readTree(response.getContentAsString(StandardCharsets.UTF_8));
        assertThat(body.get("code").asText()).isEqualTo("RATE_LIMITED");
        assertThat(body.get("data").get("limit").asInt()).isEqualTo(60);
        assertThat(body.get("data").get("scope").asText()).isEqualTo("write");
        assertThat(body.get("data").get("resetAt").asText()).isNotEmpty();
    }

    @Test
    void userStatePassesThroughUnchangedEvenForNonOpenPaths() throws IOException {
        TenantContext.clear();
        TenantContext.set(TENANT, USER, "req-user-state"); // 用户态：门恒直通（AC-OA-14）
        ApiKeyOpenApiGate gate = new ApiKeyOpenApiGate(new StubLimiter(allowed(ApiKeyRateLimiter.Scope.WRITE)));
        assertThat(dispatch(gate, "DELETE", "/api/v1/apps/" + APP_ID).getStatus()).isEqualTo(200);
        assertThat(dispatch(gate, "GET", "/internal/health").getStatus()).isEqualTo(200);
    }

    @Test
    void keyHeaderOnAuthSkippedPathStillHidden404WithoutValidatingKey() throws IOException {
        // AC-OA-02：auth/internal 路径 TenantInterceptor 免认证跳过（上下文为空），
        // 门凭 X-Api-Key 头判定 key 信号——404 不指名，也不泄露 key 是否有效（未查表）。
        TenantContext.clear(); // 无上下文（模拟 TenantInterceptor 对 auth 路径 set(null,null)）
        ApiKeyOpenApiGate gate = new ApiKeyOpenApiGate(new StubLimiter(allowed(ApiKeyRateLimiter.Scope.WRITE)));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        request.addHeader("X-Api-Key", "dimlu_ak_garbageNotValidatedAtAllAAAAAAAAAAAAAA");
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertThat(gate.preHandle(request, response, new Object())).isFalse();
        assertThat(response.getStatus()).isEqualTo(404);
        assertThat(response.getContentAsString(StandardCharsets.UTF_8)).contains("NOT_FOUND");
        // 用户态同路径（无 key 头）不受影响——由 TenantInterceptor 免认证直通
        TenantContext.set(TENANT, USER, "req-user");
        assertThat(dispatch(gate, "POST", "/api/v1/auth/login").getStatus()).isEqualTo(200);
    }
}
