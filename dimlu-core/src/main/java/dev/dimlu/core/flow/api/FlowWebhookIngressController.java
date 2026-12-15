package dev.dimlu.core.flow.api;

import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.databind.JsonNode;

import dev.dimlu.core.app.port.AppRepository;
import dev.dimlu.core.common.api.ApiResponse;
import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.api.ErrorCode;
import dev.dimlu.core.common.config.AuthModeGuard;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.flow.application.FlowRateLimiter;
import dev.dimlu.core.flow.application.FlowTriggerService;
import dev.dimlu.core.flow.application.FlowWebhookService;
import dev.dimlu.core.flow.config.FlowEngineConstants;
import dev.dimlu.core.flow.domain.FlowWebhook;

/**
 * Webhook 入站面（P4-SPEC-ORCHESTRATION §7.2 #34 / §8.2 全节，独立 secret 安全域）：
 * 认证 = X-Hook-Secret（时序安全比较）；限流 30/min/hook（复用 C7 限流组件同款窗口）；
 * 载荷 ≤64KB、depth ≤5、必须 JSON object（超限 422 不解析不执行）；
 * 触发前提（active release + webhook 触发器 + enabled + secret）任一不满足 404 不泄漏存在性差异；
 * env 模式全量 404。重放防护诚实边界：主防线 = secret+限流，无服务端去重账本（§8.2）。
 */
@RestController
public class FlowWebhookIngressController {

    private final FlowWebhookService hooks;
    private final FlowTriggerService triggers;
    private final FlowRateLimiter limiter;
    private final AuthModeGuard authModeGuard;

    public FlowWebhookIngressController(FlowWebhookService hooks, FlowTriggerService triggers,
                                        FlowRateLimiter limiter, AuthModeGuard authModeGuard) {
        this.hooks = hooks;
        this.triggers = triggers;
        this.limiter = limiter;
        this.authModeGuard = authModeGuard;
    }

    /** #34：202 {processInstanceId}（envelope code 0；同步启动、执行异步）。 */
    @PostMapping("/api/v1/hooks/{appId}/{hookId}")    public ResponseEntity<ApiResponse<Object>> ingest(
            @PathVariable UUID appId,
            @PathVariable UUID hookId,
            @RequestHeader(value = "X-Hook-Secret", required = false) String secret,
            @RequestHeader(value = "X-Dimlu-Request-Id", required = false) String requestId,
            @RequestBody(required = false) JsonNode body) {
        // 模式门：env 无真实认证主体（§8.2）
        if (authModeGuard.mode() == AuthModeGuard.Mode.ENV) throw BusinessException.notFound();
        // 归属解析 + 验签（无会话入站面，api_keys 先例）：X-Hook-Secret 常量时间比较在本方法
        // 显式可见（verifySignatureAndResolve——sha256(presented) vs 库内 hash）；hook 不存在/未启用
        // 统一 404（app 不存在与 hook 不存在同形，不泄漏差异）；secret 不符 401。
        FlowWebhook hook = hooks.verifySignatureAndResolve(appId, hookId, secret);
        // 认证后注入流程租户上下文（pointer/release 等业务表经拦截器隔离；请求结束清理）
        TenantContext.set(hook.tenantId(), null, requestId == null ? "" : requestId);
        try {
            return ingestAuthenticated(appId, hookId, requestId, body, hook);
        } finally {
            TenantContext.clear();
        }
    }

    private ResponseEntity<ApiResponse<Object>> ingestAuthenticated(
            java.util.UUID appId, java.util.UUID hookId, String requestId,
            JsonNode body, FlowWebhook hook) {
        // 限流（tenant 由 hook 行显式携带）→ 触发前提 → 载荷（§8.2 顺序）
        FlowRateLimiter.Decision decision = limiter.check(hook.tenantId(),
                hookId.toString(), FlowRateLimiter.SCOPE_FLOW_WEBHOOK,
                FlowRateLimiter.WEBHOOK_LIMIT_PER_MINUTE);
        if (!decision.allowed()) {
            throw rateLimited(decision);
        }
        // 触发前提：flow 在当前 active release 且 trigger.type=webhook（不满足 404）
        triggers.activeFlowOr404(appId, hook.flowId(), "webhook");

        validatePayload(body);
        String businessKey = requestId == null || requestId.isBlank() ? null : requestId;
        String triggerJson;
        try {
            triggerJson = dev.dimlu.core.flow.engine.FlowStepSupport.MAPPER.writeValueAsString(
                    Map.of("body", body == null ? Map.of() : body));
        } catch (Exception e) {
            throw new IllegalStateException("serialize webhook trigger payload failed", e);
        }
        String runId = triggers.startFlow(hook.tenantId(), appId, hook.flowId(), businessKey,
                "webhook", triggerJson, null);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(Map.of(
                "processInstanceId", runId)));
    }

    /** 契约对齐（QA P2-1，§7.2 #34 / §8.2）：非 JSON content-type 或请求体解析失败 →
     *  422 结构化信封（与载荷超限同形；不再落 Spring 默认 415 / 通用 400）。
     *  controller 本地 handler 优先于全局 advice，仅作用于本入站面。 */
    @org.springframework.web.bind.annotation.ExceptionHandler({
            org.springframework.web.HttpMediaTypeNotSupportedException.class,
            org.springframework.http.converter.HttpMessageNotReadableException.class})
    public ResponseEntity<ApiResponse<Object>> nonJsonPayload() {
        return payloadInvalidResponse("body must be a JSON object");
    }

    /** 载荷上限（§8.2）：必须 JSON object；序列化 ≤64KB；depth ≤5——超限 422 不解析不执行。 */
    private void validatePayload(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw payloadInvalid("body must be a JSON object");
        }
        long byteSize = body.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        if (byteSize > FlowEngineConstants.WEBHOOK_PAYLOAD_MAX_BYTES) {
            throw payloadInvalid("body exceeds " + FlowEngineConstants.WEBHOOK_PAYLOAD_MAX_BYTES + " bytes");
        }
        if (depthOf(body) > FlowEngineConstants.WEBHOOK_PAYLOAD_MAX_DEPTH) {
            throw payloadInvalid("body depth exceeds " + FlowEngineConstants.WEBHOOK_PAYLOAD_MAX_DEPTH);
        }
    }

    private static int depthOf(JsonNode node) {
        int max = 0;
        if (node.isContainerNode()) {
            for (JsonNode child : node) {
                max = Math.max(max, depthOf(child));
            }
            return max + 1;
        }
        return 1;
    }

    private static BusinessException payloadInvalid(String message) {
        return new BusinessException(ErrorCode.VALIDATION_FAILED, 422, "invalid webhook payload",
                java.util.List.of(Map.of("path", "", "code", "invalid", "message", message)));
    }

    private static ResponseEntity<ApiResponse<Object>> payloadInvalidResponse(String message) {
        return ResponseEntity.status(422).body(ApiResponse.fail(ErrorCode.VALIDATION_FAILED,
                "invalid webhook payload",
                java.util.List.of(Map.of("path", "", "code", "invalid", "message", message))));
    }

    private static BusinessException rateLimited(FlowRateLimiter.Decision decision) {
        return new BusinessException(ErrorCode.RATE_LIMITED, ErrorCode.RATE_LIMITED.defaultMessage(),
                Map.of("limit", decision.limit(), "resetAt", decision.resetAt().toString(),
                        "scope", decision.scope()));
    }
}
