package dev.dimlu.core.apikey;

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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.apikey.application.ApiKeyAuthenticator;
import dev.dimlu.core.apikey.application.ApiKeyLastUsedRecorder;
import dev.dimlu.core.auth.application.JwtCodec;
import dev.dimlu.core.common.api.UnauthenticatedReason;
import dev.dimlu.core.common.config.AuthModeGuard;
import dev.dimlu.core.common.config.DimluProperties;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.common.context.TenantInterceptor;

/**
 * 三态分派（P4-SPEC §4.3 契约 C3 / AC-OA-05/06）：
 * jwt 模式 key 态注入 (tid, keyId, "ak:&lt;keyId&gt;"）；invalid/revoked 统一文案；
 * Bearer 与 X-Api-Key 同现 400；env 模式带 key 一律 401 api_key_not_allowed（开放面关闭）；
 * env 模式无 key 行为逐字节不变（P1 现状）。
 */
class ApiKeyThreeStateDispatchTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();

    private FakeApiKeyRepository repository;
    private TenantInterceptor jwtInterceptor;
    private TenantInterceptor envInterceptor;
    private String validKey;

    @BeforeEach
    void setUp() {
        repository = new FakeApiKeyRepository();
        DimluProperties jwtProps = new DimluProperties();
        jwtProps.getAuth().setMode("jwt");
        jwtProps.getAuth().setJwtSecret("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef");
        AuthModeGuard jwtGuard = new AuthModeGuard(jwtProps);
        ApiKeyAuthenticator authenticator =
                new ApiKeyAuthenticator(repository, new ApiKeyLastUsedRecorder(repository));
        jwtInterceptor = new TenantInterceptor(jwtProps, jwtGuard, new JwtCodec(jwtGuard),
                new ObjectMapper(), authenticator);

        DimluProperties envProps = new DimluProperties();
        envProps.setTenantId(TENANT);
        envProps.setUserId(USER);
        envProps.getAuth().setMode("env");
        AuthModeGuard envGuard = new AuthModeGuard(envProps);
        envInterceptor = new TenantInterceptor(envProps, envGuard, new JwtCodec(envGuard),
                new ObjectMapper(), authenticator);

        // 活跃 key 与已吊销 key（key 形态 dimlu_ak_ + 43 base64url 字符）
        validKey = seedKey("active-key", null);
        revokedKey = seedKey("revoked-key", Instant.now());
    }

    private String revokedKey;

    private int seedCounter;

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private String seedKey(String name, Instant revokedAt) {
        byte[] entropy = new byte[32];
        entropy[0] = (byte) seedCounter++; // 每把 key 熵不同，防 hash 撞键
        String raw = "dimlu_ak_" + java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(entropy);
        UUID id = UUID.randomUUID();
        repository.insert(new dev.dimlu.core.apikey.domain.ApiKey(id, TENANT, name,
                dev.dimlu.core.auth.application.TokenGenerator.sha256Hex(raw),
                raw.substring(0, 12), USER, Instant.now(), null, revokedAt, 1L));
        return raw;
    }

    private MockHttpServletResponse dispatch(TenantInterceptor interceptor, String method,
                                             String uri, String apiKey, String bearer)
            throws IOException {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        if (apiKey != null) request.addHeader("X-Api-Key", apiKey);
        if (bearer != null) request.addHeader("Authorization", bearer);
        MockHttpServletResponse response = new MockHttpServletResponse();
        interceptor.preHandle(request, response, new Object());
        return response;
    }

    @Test
    void jwtModeValidKeyInjectsTenantContextWithKeySubject() throws IOException {
        MockHttpServletResponse response = dispatch(jwtInterceptor, "GET", "/api/v1/apps",
                validKey, null);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(TenantContext.tenantId()).isEqualTo(TENANT);
        assertThat(TenantContext.userId()).isEqualTo(TenantContext.apiKeyIdOrNull());
        assertThat(TenantContext.isApiKeyState()).isTrue();
        assertThat(TenantContext.subjectOrNull()).startsWith("ak:");
    }

    @Test
    void jwtModeUnknownKeyReturns401InvalidApiKey() throws IOException {
        MockHttpServletResponse response = dispatch(jwtInterceptor, "GET", "/api/v1/apps",
                "dimlu_ak_notARealKeyValueAtAllAAAAAAAAAAAAAAAAAAAAAA", null);
        assertThat(response.getStatus()).isEqualTo(401);
        JsonNode body = MAPPER.readTree(response.getContentAsString(StandardCharsets.UTF_8));
        assertThat(body.get("code").asText()).isEqualTo("UNAUTHENTICATED");
        assertThat(body.get("data").get("reason").asText())
                .isEqualTo(UnauthenticatedReason.INVALID_API_KEY.wireValue());
    }

    @Test
    void jwtModeRevokedKeyReturns401RevokedApiKeyWithUnifiedMessage() throws IOException {
        MockHttpServletResponse response = dispatch(jwtInterceptor, "GET", "/api/v1/apps",
                revokedKey, null);
        assertThat(response.getStatus()).isEqualTo(401);
        JsonNode revokedBody = MAPPER.readTree(response.getContentAsString(StandardCharsets.UTF_8));
        assertThat(revokedBody.get("data").get("reason").asText())
                .isEqualTo(UnauthenticatedReason.REVOKED_API_KEY.wireValue());

        // 统一文案：invalid 与 revoked 的 message 逐字节一致（防 hash 猜测探测，§4.3）
        MockHttpServletResponse invalidResponse = dispatch(jwtInterceptor, "GET", "/api/v1/apps",
                "dimlu_ak_notARealKeyValueAtAllAAAAAAAAAAAAAAAAAAAAAA", null);
        JsonNode invalidBody = MAPPER.readTree(invalidResponse.getContentAsString(StandardCharsets.UTF_8));
        assertThat(revokedBody.get("message").asText())
                .isEqualTo(invalidBody.get("message").asText())
                .isEqualTo("API Key 无效或已吊销");
    }

    @Test
    void jwtModeBearerAndApiKeyTogetherReturn400() throws IOException {
        String bearer = "Bearer " + new JwtCodec(guardForJwt()).issue(USER, TENANT, "admin", Instant.now());
        MockHttpServletResponse response = dispatch(jwtInterceptor, "GET", "/api/v1/apps",
                validKey, bearer);
        assertThat(response.getStatus()).isEqualTo(400);
        JsonNode body = MAPPER.readTree(response.getContentAsString(StandardCharsets.UTF_8));
        assertThat(body.get("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(TenantContext.subjectOrNull()).isNull();
    }

    @Test
    void envModeWithApiKeyReturns401NotAllowedEvenWithBearer() throws IOException {
        // AC-OA-06：env 模式开放面关闭；同现 Bearer 也拒绝（key 存在即 401，实现注记 N-3）
        String bearer = "Bearer " + new JwtCodec(guardForJwt()).issue(USER, TENANT, "admin", Instant.now());
        MockHttpServletResponse alone = dispatch(envInterceptor, "GET", "/api/v1/apps", validKey, null);
        MockHttpServletResponse withBearer = dispatch(envInterceptor, "GET", "/api/v1/apps",
                validKey, bearer);
        for (MockHttpServletResponse response : new MockHttpServletResponse[] {alone, withBearer}) {
            assertThat(response.getStatus()).isEqualTo(401);
            assertThat(response.getContentAsString(StandardCharsets.UTF_8))
                    .contains(UnauthenticatedReason.API_KEY_NOT_ALLOWED.wireValue());
        }
    }

    @Test
    void envModeWithoutKeyKeepsP1BehaviorByteIdentical() throws IOException {
        MockHttpServletResponse response = dispatch(envInterceptor, "GET", "/api/v1/apps", null,
                "Bearer garbage-token");
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(TenantContext.tenantId()).isEqualTo(TENANT);
        assertThat(TenantContext.userId()).isEqualTo(USER);
        assertThat(TenantContext.isApiKeyState()).isFalse();
    }

    private static AuthModeGuard guardForJwt() {
        DimluProperties props = new DimluProperties();
        props.getAuth().setMode("jwt");
        props.getAuth().setJwtSecret("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef");
        return new AuthModeGuard(props);
    }
}
