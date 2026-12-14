package dev.dimlu.core.apikey.api;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.apikey.application.ApiKeyRateLimiter;
import dev.dimlu.core.common.api.ApiResponse;
import dev.dimlu.core.common.api.ErrorCode;
import dev.dimlu.core.common.context.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 开放面门（P4-SPEC §2.2/§2.4/§6，仅 key 态生效；用户态/env 态零改动，AC-OA-14）：
 * 1. 限流计数（含 404 隐藏路径——key 态 DELETE 命中 #14 的 404 也计写，防探测刷计数绕过，§6）；
 * 2. 开放面圈定：非开放端点（#14 DELETE / auth 三端点 / internal 前缀 / bundle-cache/stats / #19-21）
 *    对有效 key 一律 404 NOT_FOUND 不指名端点存在性（AC-OA-02，防拓扑探测）。
 * 结构化日志含 keyId/keyPrefix，不含 key 明文或 hash 全值、不记请求体（AC-OA-16 / E16）。
 */
@Component
public class ApiKeyOpenApiGate implements HandlerInterceptor {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 开放面 14 端点（读 7 + 写 7，P4-SPEC §2.2）：method + path 正则逐条圈定，不发明第二套端点。 */
    private static final List<Route> OPEN_ROUTES = List.of(
            new Route("GET", Pattern.compile("^/api/v1/apps$")),
            new Route("POST", Pattern.compile("^/api/v1/apps$")),
            new Route("GET", Pattern.compile("^/api/v1/apps/[0-9a-fA-F-]{36}$")),
            new Route("PATCH", Pattern.compile("^/api/v1/apps/[0-9a-fA-F-]{36}$")),
            new Route("GET", Pattern.compile("^/api/v1/apps/[0-9a-fA-F-]{36}/draft$")),
            new Route("PUT", Pattern.compile("^/api/v1/apps/[0-9a-fA-F-]{36}/draft$")),
            new Route("POST", Pattern.compile("^/api/v1/apps/[0-9a-fA-F-]{36}/draft/import$")),
            new Route("POST", Pattern.compile("^/api/v1/apps/[0-9a-fA-F-]{36}/revisions$")),
            new Route("GET", Pattern.compile("^/api/v1/apps/[0-9a-fA-F-]{36}/releases$")),
            new Route("POST", Pattern.compile("^/api/v1/apps/[0-9a-fA-F-]{36}/releases$")),
            new Route("GET", Pattern.compile("^/api/v1/apps/[0-9a-fA-F-]{36}/releases/[0-9]+$")),
            new Route("GET", Pattern.compile("^/api/v1/apps/[0-9a-fA-F-]{36}/releases/[0-9]+/bundle$")),
            new Route("GET", Pattern.compile("^/api/v1/apps/[0-9a-fA-F-]{36}/pointer$")),
            new Route("POST", Pattern.compile("^/api/v1/apps/[0-9a-fA-F-]{36}/pointer$")));

    private record Route(String method, Pattern path) {}

    private final ApiKeyRateLimiter rateLimiter;

    public ApiKeyOpenApiGate(ApiKeyRateLimiter rateLimiter) {
        this.rateLimiter = rateLimiter;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        boolean keyState = TenantContext.isApiKeyState();
        // auth/internal 路径 TenantInterceptor 免认证跳过（上下文为空），但 key 态请求对它们
        // 同样 404 隐藏（AC-OA-02）——此时仅凭 X-Api-Key 头判定（key 尚未验证，404 不泄露其有效性）。
        String apiKeyHeader = request.getHeader("X-Api-Key");
        boolean keySignal = keyState || (apiKeyHeader != null && !apiKeyHeader.isBlank());
        if (!keySignal) {
            return true; // 用户态 / env 态 / 无凭据路径：零改动直通（AC-OA-14）
        }
        String keyId = String.valueOf(TenantContext.apiKeyIdOrNull());
        if (keyState) {
            MDC.put("keyId", keyId);
        }

        // 1. 限流先行：404 隐藏路径的写方法也计数（§6 scope 判定，防探测绕过）。
        //    仅已认证 key 态计数（auth/internal 跳过路径无 tenant/key 上下文，不可计数）。
        if (keyState) {
            ApiKeyRateLimiter.Scope scope = ApiKeyRateLimiter.scopeOf(request.getMethod());
            ApiKeyRateLimiter.Decision decision =
                    rateLimiter.check(TenantContext.tenantId(), TenantContext.apiKeyIdOrNull(), scope);
            if (!decision.allowed()) {
                writeRateLimited(response, decision);
                return false;
            }
        }

        // 2. 开放面圈定：非开放端点 404 不指名（AC-OA-02）
        if (!isOpen(request.getMethod(), request.getRequestURI())) {
            writeNotFound(response);
            return false;
        }

        // 3. key 态结构化日志：keyId + keyPrefix（keyPrefix 由认证查表写入 MDC，
        //    只落指纹前缀，不含明文/hash 全值/请求体，AC-OA-16 / §5.3 坑 3）
        org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ApiKeyOpenApiGate.class);
        log.info("openapi_request method={} path={} keyId={} keyPrefix={}", request.getMethod(),
                request.getRequestURI(), keyId, MDC.get("keyPrefix"));
        return true;
    }

    private static boolean isOpen(String method, String uri) {
        for (Route route : OPEN_ROUTES) {
            if (route.method().equals(method) && route.path().matcher(uri).matches()) {
                return true;
            }
        }
        return false;
    }

    /** 429 RATE_LIMITED + data:{limit,resetAt,scope} + Retry-After（P4-SPEC §4.4 / E38）。 */
    private void writeRateLimited(HttpServletResponse response, ApiKeyRateLimiter.Decision decision)
            throws IOException {
        response.setStatus(ErrorCode.RATE_LIMITED.httpStatus());
        response.setHeader("Retry-After",
                String.valueOf(Math.max(1, java.time.Duration.between(java.time.Instant.now(),
                        decision.resetAt()).getSeconds())));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(MAPPER.writeValueAsString(ApiResponse.fail(
                ErrorCode.RATE_LIMITED, ErrorCode.RATE_LIMITED.defaultMessage(),
                Map.of("limit", decision.limit(), "resetAt", decision.resetAt().toString(),
                        "scope", decision.scope().wireValue()))));
    }

    /** 404 NOT_FOUND，与越权信封同形同文案（P1 §4.3 惯例，不指名端点存在性）。 */
    private void writeNotFound(HttpServletResponse response) throws IOException {
        response.setStatus(ErrorCode.NOT_FOUND.httpStatus());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(MAPPER.writeValueAsString(ApiResponse.fail(
                ErrorCode.NOT_FOUND, ErrorCode.NOT_FOUND.defaultMessage(), Map.of())));
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
                                Exception ex) {
        MDC.remove("keyId");
        MDC.remove("keyPrefix");
    }
}
