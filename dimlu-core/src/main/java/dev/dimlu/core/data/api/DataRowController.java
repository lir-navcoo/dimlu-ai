package dev.dimlu.core.data.api;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.databind.JsonNode;

import dev.dimlu.core.common.api.ApiResponse;
import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.api.ETag;
import dev.dimlu.core.common.config.AuthModeGuard;
import dev.dimlu.core.common.rbac.RoleAuthorizer;
import dev.dimlu.core.data.application.DataRowService;
import dev.dimlu.core.data.application.DataRowService.RowView;

// E04-WAIVER: 本文件为路由装配层（controller），不自行开启 transaction；写边界在数据行服务与
// 单语句 CAS/软删（自身原子），与 AppController 既有分层纪律一致（ADR-0002）。
/**
 * 自建业务数据行 CRUD（P4-SPEC-DATA §4.2 #22-26）：URL 含 appId（第二隔离维度），
 * 仅 jwt 用户态可用（env 模式数据面不可用 -> 404；key 态由 C7 开放面门 404，AC-DA-12）。
 * RBAC（P4-SPEC-RBAC §4.3）：#22/#25/#26 data:write、#23/#24 data:read，app 域判定
 * （env 404 guard 先行，行为逐字节不变 AC-RBAC-11）。
 */
@RestController
@RequestMapping("/api/v1/apps/{appId}/data")
public class DataRowController {

    private final DataRowService service;
    private final AuthModeGuard authModeGuard;
    private final RoleAuthorizer authorizer;

    public DataRowController(DataRowService service, AuthModeGuard authModeGuard, RoleAuthorizer authorizer) {
        this.service = service;
        this.authModeGuard = authModeGuard;
        this.authorizer = authorizer;
    }

    public record WriteRequest(JsonNode data) {}

    @PostMapping("/{modelId}")
    public ResponseEntity<ApiResponse<Object>> create(@PathVariable UUID appId, @PathVariable String modelId,
                                                       @RequestBody WriteRequest req) {
        guard();
        authorizer.require(RoleAuthorizer.PermissionPoint.DATA_WRITE, appId);
        var row = service.create(appId, modelId, req.data());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(Map.of(
                "id", row.id().toString(), "version", row.version(), "createdAt", row.createdAt().toString())));
    }

    @GetMapping("/{modelId}")
    public ApiResponse<Object> list(@PathVariable UUID appId, @PathVariable String modelId,
                                    @RequestParam(required = false) String page,
                                    @RequestParam(required = false) String limit,
                                    @RequestParam(required = false) List<String> filter,
                                    @RequestParam(required = false) String sort) {
        guard();
        authorizer.require(RoleAuthorizer.PermissionPoint.DATA_READ, appId);
        return ApiResponse.ok(service.list(appId, modelId, page, limit, filter, sort));
    }

    @GetMapping("/{modelId}/{rowId}")
    public ResponseEntity<ApiResponse<Object>> get(@PathVariable UUID appId, @PathVariable String modelId,
                                                    @PathVariable UUID rowId) {
        guard();
        authorizer.require(RoleAuthorizer.PermissionPoint.DATA_READ, appId);
        RowView row = service.get(appId, modelId, rowId);
        return ResponseEntity.ok().header(HttpHeaders.ETAG, ETag.format(row.version()))
                .body(ApiResponse.ok(view(row)));
    }

    @PatchMapping("/{modelId}/{rowId}")
    public ResponseEntity<ApiResponse<Object>> patch(
            @PathVariable UUID appId, @PathVariable String modelId, @PathVariable UUID rowId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @RequestBody WriteRequest req) {
        guard();
        authorizer.require(RoleAuthorizer.PermissionPoint.DATA_WRITE, appId);
        RowView updated = service.patch(appId, modelId, rowId, ifMatch, req.data());
        return ResponseEntity.ok().header(HttpHeaders.ETAG, ETag.format(updated.version()))
                .body(ApiResponse.ok(Map.of("id", updated.id().toString(), "version", updated.version(),
                        "updatedAt", updated.updatedAt() == null ? "" : updated.updatedAt().toString())));
    }

    @DeleteMapping("/{modelId}/{rowId}")
    public ApiResponse<Object> delete(@PathVariable UUID appId, @PathVariable String modelId,
                                      @PathVariable UUID rowId) {
        guard();
        authorizer.require(RoleAuthorizer.PermissionPoint.DATA_WRITE, appId);
        return ApiResponse.ok(Map.of("id", service.delete(appId, modelId, rowId).toString()));
    }

    /** env 模式数据面不可用（P4-SPEC-DATA §4.1，与 C7 同源纪律）；不指名端点存在性。 */
    private void guard() {
        if (authModeGuard.mode() == AuthModeGuard.Mode.ENV) throw BusinessException.notFound();
    }

    private static Map<String, Object> view(RowView row) {
        return Map.of("id", row.id().toString(), "data", row.data(), "version", row.version(),
                "createdAt", row.createdAt() == null ? "" : row.createdAt().toString(),
                "updatedAt", row.updatedAt() == null ? "" : row.updatedAt().toString());
    }
}
