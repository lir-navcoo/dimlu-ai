package dev.dimlu.core.membership.api;
// SECURITY-WAIVER E08: 认证由认证拦截器承担；授权由 RoleAuthorizer 承担（P4-SPEC-RBAC §4.3）。
// 三端点不纳入 C7 开放面（key 态经 ApiKeyOpenApiGate 404 隐藏，授权管理是人的操作面）。

import java.util.Map;
import java.util.UUID;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import dev.dimlu.core.common.api.ApiResponse;
import dev.dimlu.core.common.api.PageQuery;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.common.rbac.ForbiddenException;
import dev.dimlu.core.common.rbac.RoleAuthorizer;
import dev.dimlu.core.membership.application.MembershipAuditRecorder;
import dev.dimlu.core.membership.application.MembershipService;
import dev.dimlu.core.membership.port.AppMembershipAuditEntry;

/**
 * membership 管理端点三件套（P4-SPEC-RBAC §6.5，#35–37）：
 * #35 GET 列表（分页）/ #36 PUT upsert（新建/变更/复活三合一，同 role 幂等 noop）/
 * #37 DELETE 软删（重复摘除第二次 404）。鉴权 = user:manage 租户级判定（admin only，
 * 防自利升级：app 级 effective admin 无资格管理授权面，§3.6）。
 * 审计 = 被拒 403 经 MembershipAuditRecorder 独立事务补记；成功/404 在服务事务内落库。
 */
@RestController
@RequestMapping("/api/v1/apps/{appId}/members")
public class AppMembershipController {

    private final RoleAuthorizer authorizer;
    private final MembershipService service;
    private final MembershipAuditRecorder auditRecorder;

    public AppMembershipController(RoleAuthorizer authorizer, MembershipService service,
                                   MembershipAuditRecorder auditRecorder) {
        this.authorizer = authorizer;
        this.service = service;
        this.auditRecorder = auditRecorder;
    }

    public record UpsertMemberRequest(String role) {}

    /** #35：200 分页 {items:[{userId, role, createdAt, updatedAt}], total, page, limit, hasMore}。 */
    @GetMapping
    public ApiResponse<Object> list(@PathVariable UUID appId,
                                    @RequestParam(required = false) String page,
                                    @RequestParam(required = false) String limit) {
        requireManageOrAudit(appId, null, AppMembershipAuditEntry.ACTION_UPSERT, true);
        PageQuery pq = PageQuery.parse(page, limit);
        var result = service.list(TenantContext.tenantId(), appId, pq.page(), pq.limit());
        return ApiResponse.ok(result);
    }

    /** #36：200 {userId, role, createdAt, updatedAt}（新建/变更/复活同形；同 role 重放 noop）。 */
    @PutMapping("/{userId}")
    public ApiResponse<Object> upsert(@PathVariable UUID appId, @PathVariable UUID userId,
                                      @RequestBody UpsertMemberRequest req) {
        requireManageOrAudit(appId, userId, AppMembershipAuditEntry.ACTION_UPSERT, false);
        MembershipService.MemberView view = service.upsert(TenantContext.userId(), appId, userId,
                req.role());
        return ApiResponse.ok(Map.of(
                "userId", view.userId().toString(),
                "role", view.role(),
                "createdAt", view.createdAt() == null ? "" : view.createdAt().toString(),
                "updatedAt", view.updatedAt() == null ? "" : view.updatedAt().toString()));
    }

    /** #37：200 {userId}（软删）；不存在或已摘除第二次 404（AC-OA-04 先例）。 */
    @DeleteMapping("/{userId}")
    public ApiResponse<Object> remove(@PathVariable UUID appId, @PathVariable UUID userId) {
        requireManageOrAudit(appId, userId, AppMembershipAuditEntry.ACTION_REMOVE, false);
        service.remove(TenantContext.userId(), appId, userId);
        return ApiResponse.ok(Map.of("userId", userId.toString()));
    }

    /**
     * user:manage 租户级判定（防自利升级）+ 被拒 403 审计补记（AC-RBAC-16）：
     * 判定失败即审计（operator/target/action/status 403）后原样重抛，不吞不改语义。
     * #35 列表为只读操作（无 target），403 不落审计（审计行 target_user_id NOT NULL 且
     * action 语义为变更；AC-RBAC-16 的审计范围 = #36/#37 全部调用）。
     */
    private void requireManageOrAudit(UUID appId, UUID targetUserId, String action, boolean readOnly) {
        try {
            authorizer.require(RoleAuthorizer.PermissionPoint.USER_MANAGE);
        } catch (ForbiddenException rejected) {
            if (!readOnly) {
                auditRecorder.recordRejected(new AppMembershipAuditEntry(
                        TenantContext.tenantId(), TenantContext.userId(), targetUserId, appId,
                        action, null, null, TenantContext.requestId(), 403));
            }
            throw rejected;
        }
    }
}
