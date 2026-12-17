package dev.dimlu.core.common.context;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.apikey.application.ApiKeyAuthenticator;
import dev.dimlu.core.auth.application.JwtCodec;
import dev.dimlu.core.common.api.ApiResponse;
import dev.dimlu.core.common.api.ErrorCode;
import dev.dimlu.core.common.api.UnauthenticatedException;
import dev.dimlu.core.common.api.UnauthenticatedReason;
import dev.dimlu.core.common.config.AuthModeGuard;
import dev.dimlu.core.common.config.DimluProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 认证拦截器（P2-SPEC-JWT §7.1 只换注入来源；P4-SPEC §4.3 升级三态分派，契约 C3）：
 * mode=env -> P1 现行为逐字节不变（env 注入）；携带 X-Api-Key 一律 401 api_key_not_allowed（§5.4 开放面关闭）。
 * mode=jwt -> Bearer 与 X-Api-Key 同现 400 VALIDATION_FAILED；仅 X-Api-Key 走 key 态
 * （sha256 查表 -> 活跃 -> TenantContext.setForApiKey(tid, keyId, requestId)，AC-OA-05）；
 * 仅 Bearer 验证 JWT 后 TenantContext.set(tid, sub, requestId)，tid/sub 只信 JWT claims（AC-JWT-09）。
 * /api/v1/auth/** 两模式免认证（登录前无凭证）；/internal/** jwt 模式不要求认证，requestId 照常注入。
 * key 校验失败 message 统一「API Key 无效或已吊销」，不区分 hash 与吊销（防猜测探测，§4.3）；
 * 日志只含 reason，不含 key 明文/hash 全值（E16 / §5.3 坑 3）。
 */
@Component
public class TenantInterceptor implements HandlerInterceptor {

    private static final String REQUEST_ID_HEADER = "X-Request-Id";
    private static final String BEARER_PREFIX = "Bearer ";
    private static final String API_KEY_HEADER = "X-Api-Key";
    private static final String AUTH_PATH_PREFIX = "/api/v1/auth/";
    private static final String INTERNAL_PATH_PREFIX = "/internal/";
    /** C3 Webhook 入站面（P4-SPEC-ORCHESTRATION §8.2）：自有 secret 认证，非 C7/TenantContext 用户态。 */
    private static final String HOOKS_PATH_PREFIX = "/api/v1/hooks/";

    private final DimluProperties props;
    private final AuthModeGuard authModeGuard;
    private final JwtCodec jwtCodec;
    private final ObjectMapper objectMapper;
    private final ApiKeyAuthenticator apiKeyAuthenticator;

    /** 测试兼容构造：不接 API Key 鉴权（key 态一律按无效处理）。 */
    public TenantInterceptor(DimluProperties props, AuthModeGuard authModeGuard,
                             JwtCodec jwtCodec, ObjectMapper objectMapper) {
        this(props, authModeGuard, jwtCodec, objectMapper, null);
    }

    /** Spring 装配构造（P4 三态）。 */
    @org.springframework.beans.factory.annotation.Autowired
    public TenantInterceptor(DimluProperties props, AuthModeGuard authModeGuard,
                             JwtCodec jwtCodec, ObjectMapper objectMapper,
                             ApiKeyAuthenticator apiKeyAuthenticator) {
        this.props = props;
        this.authModeGuard = authModeGuard;
        this.jwtCodec = jwtCodec;
        this.objectMapper = objectMapper;
        this.apiKeyAuthenticator = apiKeyAuthenticator;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        String incoming = request.getHeader(REQUEST_ID_HEADER);
        String requestId = (incoming == null || incoming.isBlank()) ? UUID.randomUUID().toString() : incoming;
        MDC.put("requestId", requestId);
        response.setHeader(REQUEST_ID_HEADER, requestId);

        String apiKeyHeader = request.getHeader(API_KEY_HEADER);
        boolean apiKeyPresent = apiKeyHeader != null && !apiKeyHeader.isBlank();

        if (authModeGuard.mode() == AuthModeGuard.Mode.ENV) {
            // env 模式（AC-JWT-16 + P4 §5.4）：无 key 时与 P1 逐字节一致；携带 key 一律 401
            // （开放面仅在 jwt 模式可用；同现 Bearer 也拒绝——key 存在即关闭开放面，AC-OA-06）。
            if (apiKeyPresent) {
                writeUnauthenticated(response, UnauthenticatedReason.API_KEY_NOT_ALLOWED,
                        "API Key 在当前认证模式下不可用", requestId);
                return false;
            }
            TenantContext.set(props.getTenantId(), props.getUserId(), requestId);
            return true;
        }
        String uri = request.getRequestURI();
        if (uri.startsWith(AUTH_PATH_PREFIX) || uri.startsWith(INTERNAL_PATH_PREFIX)
                || uri.startsWith(HOOKS_PATH_PREFIX)) {
            // 登录前无凭证 / internal 仅容器网络 / #34 webhook 入站（secret 域）：
            // requestId 照常注入，无租户上下文（§4.3）。
            // key 态对这些路径的 404 隐藏由 ApiKeyOpenApiGate 承担（AC-OA-02）。
            TenantContext.set(null, null, requestId);
            return true;
        }
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        boolean bearerPresent = authorization != null && authorization.startsWith(BEARER_PREFIX)
                && !authorization.substring(BEARER_PREFIX.length()).isBlank();
        if (apiKeyPresent && bearerPresent) {
            // 传输语义二取一（P4 §4.3 矩阵；与 P1 If-Match 二取一先例同构）
            writeBadRequest(response, requestId);
            return false;
        }
        if (apiKeyPresent) {
            return authenticateApiKey(apiKeyHeader.trim(), response, requestId);
        }
        // 受保护 /api/**：Bearer 强制（AC-JWT-05）；tid/sub 只信 JWT（AC-JWT-09），忽略任何请求租户字段
        if (!bearerPresent) {
            writeUnauthenticated(response, UnauthenticatedReason.MISSING_TOKEN,
                    "authentication required", requestId);
            return false;
        }
        JwtCodec.VerifiedClaims claims;
        try {
            claims = jwtCodec.verify(authorization.substring(BEARER_PREFIX.length()).trim(), Instant.now());
        } catch (UnauthenticatedException ex) {
            writeUnauthenticated(response, ex.reason(), "authentication required", requestId);
            return false;
        }
        // role claim 已在 JwtCodec 验证第六步强制（P4-SPEC-RBAC §6.1）；此处透传进上下文，
        // 唯一消费方 = RoleAuthorizer（§5.3 单点纪律）。
        TenantContext.set(claims.tid(), claims.sub(), claims.role(), requestId);
        return true;
    }

    /** key 态：sha256 查表 -> 活跃 -> 注入 (tid, keyId, "ak:&lt;keyId&gt;")；失败细分 reason、统一文案（§4.3）。 */
    private boolean authenticateApiKey(String rawKey, HttpServletResponse response, String requestId)
            throws IOException {
        ApiKeyAuthenticator.AuthResult result = apiKeyAuthenticator == null
                ? null : apiKeyAuthenticator.authenticate(rawKey);
        if (result == null || result.keyId() == null) {
            writeUnauthenticated(response, UnauthenticatedReason.INVALID_API_KEY,
                    "API Key 无效或已吊销", requestId);
            return false;
        }
        if (result.revoked()) {
            writeUnauthenticated(response, UnauthenticatedReason.REVOKED_API_KEY,
                    "API Key 无效或已吊销", requestId);
            return false;
        }
        TenantContext.setForApiKey(result.tenantId(), result.keyId(), requestId);
        return true;
    }

    /** 400 同现请求形状错误（复用 VALIDATION_FAILED issues 信封）。 */
    private void writeBadRequest(HttpServletResponse response, String requestId) throws IOException {
        TenantContext.set(null, null, requestId);
        response.setStatus(ErrorCode.VALIDATION_FAILED.httpStatus());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(objectMapper.writeValueAsString(ApiResponse.fail(
                ErrorCode.VALIDATION_FAILED, "invalid request", Map.of("issues", List.of(Map.of(
                        "path", "", "code", "invalid", "message",
                        "Authorization Bearer and X-Api-Key must not both be present"))))));
    }

    /** 401 统一出口（RFC 6750 WWW-Authenticate）；日志只含 reason，不含凭证材料（E16）。 */
    private void writeUnauthenticated(HttpServletResponse response, UnauthenticatedReason reason,
                                      String message, String requestId) throws IOException {
        TenantContext.set(null, null, requestId);
        response.setStatus(ErrorCode.UNAUTHENTICATED.httpStatus());
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(objectMapper.writeValueAsString(ApiResponse.fail(
                ErrorCode.UNAUTHENTICATED, message, Map.of("reason", reason.wireValue()))));
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
                                Exception ex) {
        TenantContext.clear();
        MDC.remove("requestId");
    }
}
