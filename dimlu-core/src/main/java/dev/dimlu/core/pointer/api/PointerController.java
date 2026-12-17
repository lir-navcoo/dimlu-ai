package dev.dimlu.core.pointer.api;
// SECURITY-WAIVER E08: 认证由认证拦截器承担（dimlu.auth.mode=jwt 下 Bearer 强制，P2-SPEC-JWT §4.3）；mode=env 沿用 P1 §1.3 显式风险；租户隔离由 TenantLineInnerInterceptor 按 tenant_id 过滤（E09）。

import java.util.Map;
import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import dev.dimlu.core.common.api.ApiResponse;
import dev.dimlu.core.common.rbac.RoleAuthorizer;
import dev.dimlu.core.pointer.application.PointerService;
import dev.dimlu.core.pointer.domain.DeploymentPointer;

/** §4.2 #9/#10。RBAC：pointer:read / pointer:activate（仍 admin，§4.2-1），app 域判定。 */
@RestController
@RequestMapping("/api/v1/apps/{appId}/pointer")
public class PointerController {

    private final PointerService service;
    private final RoleAuthorizer authorizer;

    public PointerController(PointerService service, RoleAuthorizer authorizer) {
        this.service = service;
        this.authorizer = authorizer;
    }

    public record SwitchPointerRequest(UUID releaseId, long expectedVersion) {}

    @GetMapping
    public ApiResponse<Object> get(@PathVariable UUID appId) {
        authorizer.require(RoleAuthorizer.PermissionPoint.POINTER_READ, appId);
        DeploymentPointer p = service.get(appId);
        long releaseNo = service.releaseNoOf(p);
        return ApiResponse.ok(Map.of("releaseId", p.releaseId().toString(), "releaseNo", releaseNo,
                "version", p.version(), "activatedAt", p.activatedAt() == null ? "" : p.activatedAt().toString()));
    }

    @PostMapping
    public ApiResponse<Object> switchTo(@PathVariable UUID appId, @RequestBody SwitchPointerRequest req) {
        authorizer.require(RoleAuthorizer.PermissionPoint.POINTER_ACTIVATE, appId);
        PointerService.SwitchResult r = service.switchTo(appId, req.releaseId(), req.expectedVersion());
        return ApiResponse.ok(Map.of("releaseId", r.releaseId().toString(), "releaseNo", r.releaseNo(),
                "version", r.version(), "activatedAt", r.activatedAt() == null ? "" : r.activatedAt().toString()));
    }
}
