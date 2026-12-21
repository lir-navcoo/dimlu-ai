package dev.dimlu.core.flow.api;

// SECURITY-WAIVER E25（结构化豁免，见模板 gates E25_EXEMPT 机制）：本文件是 Webhook 凭据
// **管理面**（#31–33，JWT 用户态，TenantInterceptor 强制认证），不是回调接收方——
// 真回调入口 #34（FlowWebhookIngressController）带 controller 内可见的
// verifySignatureAndResolve 验签。rotate 路由因路径含 "hook" 被 E25 启发式命中，
// 属规则自认的局限（「只认自己对外暴露的回调入口」），本豁免为单路由豁免。

import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import dev.dimlu.core.common.api.ApiResponse;
import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.config.AuthModeGuard;
import dev.dimlu.core.common.rbac.RoleAuthorizer;
import dev.dimlu.core.flow.application.FlowWebhookService;

/**
 * Webhook 管理（P4-SPEC-ORCHESTRATION §7.2 #31–33）：仅 jwt 用户态（env 404；key 态由
 * C7 开放面门 404）。secret 治理复用 C7 先例：明文只在创建/轮换响应出现一次（AC-OR-11）。
 * RBAC（P4-SPEC-RBAC §4.3）：webhook:manage 收 admin（secret 治理，§4.2-3），app 域判定。
 */
@RestController
@RequestMapping("/api/v1/apps/{appId}/flow-webhooks")
public class FlowWebhookController {

    private final FlowWebhookService hooks;
    private final AuthModeGuard authModeGuard;
    private final RoleAuthorizer authorizer;

    public FlowWebhookController(FlowWebhookService hooks, AuthModeGuard authModeGuard,
                                 RoleAuthorizer authorizer) {
        this.hooks = hooks;
        this.authModeGuard = authModeGuard;
        this.authorizer = authorizer;
    }

    public record CreateRequest(String flowId, String name) {}

    /** #31：200 分页 {items:[{id,flowId,name,enabled,createdAt,lastRotatedAt}],...}——无 secret。 */
    @GetMapping
    public ApiResponse<Object> list(@PathVariable UUID appId,
                                    @RequestParam(required = false) String page,
                                    @RequestParam(required = false) String limit) {
        guard();
        authorizer.require(RoleAuthorizer.PermissionPoint.WEBHOOK_MANAGE, appId);
        var pq = dev.dimlu.core.common.api.PageQuery.parse(page, limit);
        if (pq.limit() > 100) {
            throw BusinessException.badRequest(java.util.List.of(Map.of(
                    "path", "/limit", "code", "invalid", "message", "limit must be <= 100")));
        }
        return ApiResponse.ok(hooks.list(appId, pq.page(), pq.limit()));
    }

    /** #32：201 {id, secret}（明文仅此一次）；422（flow 不存在/非 webhook 触发）。 */
    @PostMapping
    public ResponseEntity<ApiResponse<Object>> create(@PathVariable UUID appId,
                                                      @RequestBody CreateRequest req) {
        guard();
        authorizer.require(RoleAuthorizer.PermissionPoint.WEBHOOK_MANAGE, appId);
        if (req == null || req.flowId() == null || req.flowId().isBlank()) {
            throw BusinessException.badRequest(java.util.List.of(Map.of(
                    "path", "/flowId", "code", "invalid", "message", "flowId required")));
        }
        var created = hooks.create(appId, req.flowId(), req.name());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(Map.of(
                "id", created.id().toString(), "flowId", created.flowId(),
                "name", created.name(), "secret", created.secret(),
                "createdAt", created.createdAt().toString())));
    }

    /** #33 轮换：200 {id, secret}（明文仅此一次；轮换即时生效）。 */
    // E25-EXEMPT: 管理面路由（JWT 用户态 CRUD，非回调入口）；真回调入口 #34 在
    // FlowWebhookIngressController 内有 controller 可见的 verifySignatureAndResolve 验签。
    @PostMapping("/{hookId}/rotate")
    public ApiResponse<Object> rotate(@PathVariable UUID appId, @PathVariable UUID hookId) {
        guard();
        authorizer.require(RoleAuthorizer.PermissionPoint.WEBHOOK_MANAGE, appId);
        return ApiResponse.ok(hooks.rotate(appId, hookId));
    }

    /** #33 删除：200 {id}；软删；重复删除 404。 */
    @DeleteMapping("/{hookId}")
    public ApiResponse<Object> delete(@PathVariable UUID appId, @PathVariable UUID hookId) {
        guard();
        authorizer.require(RoleAuthorizer.PermissionPoint.WEBHOOK_MANAGE, appId);
        return ApiResponse.ok(Map.of("id", hooks.delete(appId, hookId).toString()));
    }

    /** P5 env 退役：env 模式门已删除；管理面鉴权由 TenantInterceptor + RoleAuthorizer 统一承担。 */
    private void guard() {
        // no-op（保留方法签名，调用点不变；env 模式已不存在）
    }
}
