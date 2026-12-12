package dev.dimlu.core.common.context;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import com.fasterxml.jackson.databind.ObjectMapper;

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
 * 认证拦截器（P2-SPEC-JWT §7.1 只换注入来源，§4.3 受保护路径矩阵）：
 * mode=env -> P1 现行为逐字节不变（env 注入）；mode=jwt -> 验证 Bearer 后
 * TenantContext.set(tid, sub, requestId)，tid/sub 只信 JWT claims（AC-JWT-09）。
 * /api/v1/auth/** 两模式免认证（登录前无凭证）；/internal/** jwt 模式不要求认证，requestId 照常注入。
 * TenantContext 签名、TenantLineConfig、WebConfig、全部 Repository 零改动（§2 决策 5）。
 */
@Component
public class TenantInterceptor implements HandlerInterceptor {

    private static final String REQUEST_ID_HEADER = "X-Request-Id";
    private static final String BEARER_PREFIX = "Bearer ";
    private static final String AUTH_PATH_PREFIX = "/api/v1/auth/";
    private static final String INTERNAL_PATH_PREFIX = "/internal/";

    private final DimluProperties props;
    private final AuthModeGuard authModeGuard;
    private final JwtCodec jwtCodec;
    private final ObjectMapper objectMapper;

    public TenantInterceptor(DimluProperties props, AuthModeGuard authModeGuard,
                             JwtCodec jwtCodec, ObjectMapper objectMapper) {
        this.props = props;
        this.authModeGuard = authModeGuard;
        this.jwtCodec = jwtCodec;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        String incoming = request.getHeader(REQUEST_ID_HEADER);
        String requestId = (incoming == null || incoming.isBlank()) ? UUID.randomUUID().toString() : incoming;
        MDC.put("requestId", requestId);
        response.setHeader(REQUEST_ID_HEADER, requestId);

        if (authModeGuard.mode() == AuthModeGuard.Mode.ENV) {
            // env 模式：与 P1 逐字节一致（AC-JWT-16）
            TenantContext.set(props.getTenantId(), props.getUserId(), requestId);
            return true;
        }
        String uri = request.getRequestURI();
        if (uri.startsWith(AUTH_PATH_PREFIX) || uri.startsWith(INTERNAL_PATH_PREFIX)) {
            // 登录前无凭证 / internal 仅容器网络：requestId 照常注入，无租户上下文（§4.3）
            TenantContext.set(null, null, requestId);
            return true;
        }
        // 受保护 /api/**：Bearer 强制（AC-JWT-05）；tid/sub 只信 JWT（AC-JWT-09），忽略任何请求租户字段
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authorization == null || !authorization.startsWith(BEARER_PREFIX)
                || authorization.substring(BEARER_PREFIX.length()).isBlank()) {
            writeUnauthenticated(response, UnauthenticatedReason.MISSING_TOKEN, requestId);
            return false;
        }
        JwtCodec.VerifiedClaims claims;
        try {
            claims = jwtCodec.verify(authorization.substring(BEARER_PREFIX.length()).trim(), Instant.now());
        } catch (UnauthenticatedException ex) {
            writeUnauthenticated(response, ex.reason(), requestId);
            return false;
        }
        TenantContext.set(claims.tid(), claims.sub(), requestId);
        return true;
    }

    /** 401 统一出口（RFC 6750 WWW-Authenticate）；日志只含 reason，不含凭证材料（E16）。 */
    private void writeUnauthenticated(HttpServletResponse response, UnauthenticatedReason reason,
                                      String requestId) throws IOException {
        TenantContext.set(null, null, requestId);
        response.setStatus(ErrorCode.UNAUTHENTICATED.httpStatus());
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(objectMapper.writeValueAsString(ApiResponse.fail(
                ErrorCode.UNAUTHENTICATED, "authentication required", Map.of("reason", reason.wireValue()))));
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
                                Exception ex) {
        TenantContext.clear();
        MDC.remove("requestId");
    }
}
