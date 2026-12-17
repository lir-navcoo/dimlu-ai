package dev.dimlu.core.revision.api;
// SECURITY-WAIVER E08: 认证由认证拦截器承担（dimlu.auth.mode=jwt 下 Bearer 强制，P2-SPEC-JWT §4.3）；mode=env 沿用 P1 §1.3 显式风险；租户隔离由 TenantLineInnerInterceptor 按 tenant_id 过滤（E09）。

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import dev.dimlu.core.common.api.ApiResponse;
import dev.dimlu.core.common.rbac.RoleAuthorizer;
import dev.dimlu.core.revision.application.RevisionService;

/** §4.2 #5：POST /revisions。RBAC：revision:create，app 域 effective role 判定（§4.3）。 */
@RestController
@RequestMapping("/api/v1/apps/{appId}/revisions")
public class RevisionController {

    private final RevisionService service;
    private final RoleAuthorizer authorizer;

    public RevisionController(RevisionService service, RoleAuthorizer authorizer) {
        this.service = service;
        this.authorizer = authorizer;
    }

    public record CreateRevisionRequest(long draftVersion) {}

    @PostMapping
    public ResponseEntity<ApiResponse<Object>> create(@PathVariable UUID appId,
                                                        @RequestBody CreateRevisionRequest req) {
        authorizer.require(RoleAuthorizer.PermissionPoint.REVISION_CREATE, appId);
        RevisionService.CreateResult result = service.create(appId, req.draftVersion());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(java.util.Map.of(
                "revisionId", result.revisionId().toString(),
                "revisionNo", result.revisionNo(),
                "schemaHash", result.schemaHash(),
                "gateResult", result.gateResult())));
    }
}
