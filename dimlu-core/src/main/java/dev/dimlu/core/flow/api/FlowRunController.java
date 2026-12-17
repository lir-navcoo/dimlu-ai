package dev.dimlu.core.flow.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.databind.JsonNode;

import dev.dimlu.core.common.api.ApiResponse;
import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.api.ErrorCode;
import dev.dimlu.core.common.api.PageQuery;
import dev.dimlu.core.common.api.PageResult;
import dev.dimlu.core.common.config.AuthModeGuard;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.common.rbac.RoleAuthorizer;
import dev.dimlu.core.flow.application.FlowRateLimiter;
import dev.dimlu.core.flow.application.FlowTriggerService;
import dev.dimlu.core.flow.engine.FlowRunQueryService;
import dev.dimlu.core.flow.engine.FlowRunQueryService.FlowRunProjection;

/**
 * 流程手动触发与执行历史（P4-SPEC-ORCHESTRATION §7.2 #28–30）：仅 jwt 用户态
 * （env 模式 404；key 态由 C7 开放面门 404——AC-OR-16）；越权统一 404（appId 归属校验）。
 * RBAC（P4-SPEC-RBAC §4.3）：#28 flow:run、#29/#30 flow:read，app 域判定（env 404 先行）。
 * AC-OR-12 不受影响：引擎访问单点 FlowRunAccessService 内零角色逻辑（检查在其上游）。
 */
@RestController
@RequestMapping("/api/v1/apps/{appId}")
public class FlowRunController {

    private final FlowTriggerService triggers;
    private final FlowRunQueryService runs;
    private final FlowRateLimiter limiter;
    private final AuthModeGuard authModeGuard;
    private final RoleAuthorizer authorizer;

    public FlowRunController(FlowTriggerService triggers, FlowRunQueryService runs,
                             FlowRateLimiter limiter, AuthModeGuard authModeGuard,
                             RoleAuthorizer authorizer) {
        this.triggers = triggers;
        this.runs = runs;
        this.limiter = limiter;
        this.authModeGuard = authModeGuard;
        this.authorizer = authorizer;
    }

    public record RunRequest(JsonNode clientRequestId) {}

    /** #28：202 {runId, flowId, status}；422（trigger.type≠manual）；429（10/min/user）。 */
    @PostMapping("/flows/{flowId}/run")
    public ResponseEntity<ApiResponse<Object>> run(@PathVariable UUID appId, @PathVariable String flowId,
                                                   @RequestBody(required = false) RunRequest body) {
        guard();
        authorizer.require(RoleAuthorizer.PermissionPoint.FLOW_RUN, appId);
        FlowRateLimiter.Decision decision = limiter.check(TenantContext.tenantId(),
                TenantContext.userId().toString(), FlowRateLimiter.SCOPE_FLOW_MANUAL,
                FlowRateLimiter.MANUAL_LIMIT_PER_MINUTE);
        if (!decision.allowed()) {
            throw rateLimited(decision);
        }
        JsonNode flow = triggers.activeFlowOr404(appId, flowId, "manual");
        if (flow.path("trigger").path("type").asText().isEmpty()) {
            throw BusinessException.notFound();
        }
        String clientRequestId = body != null && body.clientRequestId() != null
                && body.clientRequestId().isTextual() ? body.clientRequestId().asText() : null;
        String businessKey = clientRequestId != null && !clientRequestId.isBlank()
                ? clientRequestId : UUID.randomUUID().toString();
        String triggerJson = "{\"type\":\"manual\"}";
        String runId = triggers.startFlow(appId, flowId, businessKey, "manual", triggerJson,
                TenantContext.userId().toString());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(Map.of(
                "runId", runId, "flowId", flowId, "status", "running")));
    }

    /** #29：分页历史投影 {items,total,page,limit,hasMore}（引擎历史，单点租户注入）。 */
    @GetMapping("/flow-runs")
    public ApiResponse<Object> listRuns(@PathVariable UUID appId,
                                        @RequestParam(required = false) String page,
                                        @RequestParam(required = false) String limit,
                                        @RequestParam(required = false) String flowId,
                                        @RequestParam(required = false) String status) {
        guard();
        authorizer.require(RoleAuthorizer.PermissionPoint.FLOW_READ, appId);
        PageQuery pq = PageQuery.parse(page, limit);
        if (pq.limit() > 100) {
            throw BusinessException.badRequest(List.of(Map.of(
                    "path", "/limit", "code", "invalid", "message", "limit must be <= 100")));
        }
        PageResult<FlowRunProjection> result = runs.list(TenantContext.tenantId(), appId, flowId,
                status, pq.page(), pq.limit());
        return ApiResponse.ok(result);
    }

    /** #30：run 详情（跨租户/不存在统一 404，§5.4）。 */
    @GetMapping("/flow-runs/{processInstanceId}")
    public ApiResponse<Object> runDetail(@PathVariable UUID appId,
                                         @PathVariable String processInstanceId) {
        guard();
        authorizer.require(RoleAuthorizer.PermissionPoint.FLOW_READ, appId);
        return ApiResponse.ok(runs.detail(TenantContext.tenantId(), appId, processInstanceId));
    }

    /** env 模式流程面不可用（§4.3：env 无真实认证主体，自动化写生产数据无审计主体）。 */
    private void guard() {
        if (authModeGuard.mode() == AuthModeGuard.Mode.ENV) throw BusinessException.notFound();
    }

    private static BusinessException rateLimited(FlowRateLimiter.Decision decision) {
        return new BusinessException(ErrorCode.RATE_LIMITED, ErrorCode.RATE_LIMITED.defaultMessage(),
                Map.of("limit", decision.limit(), "resetAt", decision.resetAt().toString(),
                        "scope", decision.scope()));
    }
}
