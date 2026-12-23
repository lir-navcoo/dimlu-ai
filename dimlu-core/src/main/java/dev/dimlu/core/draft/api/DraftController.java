package dev.dimlu.core.draft.api;
// SECURITY-WAIVER E33: 幂等键冲突（同 key 不同 requestHash）由 ReleaseService/DraftImportService 返回 409 conflict；本文件为 DTO/DO/端口，不含请求处理。
// SECURITY-WAIVER E08: 认证由认证拦截器承担（dimlu.auth.mode=jwt 下 Bearer 强制，P2-SPEC-JWT §4.3）（env 模式已退役）；租户隔离由 TenantLineInnerInterceptor 按 tenant_id 过滤（E09）。

import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.databind.JsonNode;

import dev.dimlu.core.common.api.ApiResponse;
import dev.dimlu.core.common.rbac.RoleAuthorizer;
import dev.dimlu.core.draft.application.DraftImportService;
import dev.dimlu.core.draft.application.DraftService;
import dev.dimlu.core.draft.domain.Draft;

/** §4.2 #3/#4/#11。If-Match 与 body expectedVersion 取其一（draft 只用 If-Match）。
 * RBAC（P4-SPEC-RBAC §4.3）：#3/#11 draft:write、#4 draft:read，全部 app 域 effective role
 * 判定（viewer 可读共享草稿，§8.1）。 */
@RestController
@RequestMapping("/api/v1/apps/{appId}/draft")
public class DraftController {

    private final DraftService service;
    private final DraftImportService importService;
    private final RoleAuthorizer authorizer;

    public DraftController(DraftService service, DraftImportService importService, RoleAuthorizer authorizer) {
        this.service = service;
        this.importService = importService;
        this.authorizer = authorizer;
    }

    public record SaveDraftRequest(JsonNode schema) {}
    public record ImportDraftRequest(String savedAt, JsonNode schema, String localHash) {}

    @PutMapping
    public ResponseEntity<ApiResponse<Object>> save(
            @PathVariable UUID appId,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestBody SaveDraftRequest req) {
        authorizer.require(RoleAuthorizer.PermissionPoint.DRAFT_WRITE, appId);
        long expectedVersion = service.parseIfMatch(ifMatch);
        DraftService.SaveResult result;
        try {
            result = service.save(appId, expectedVersion, req.schema());
        } catch (org.springframework.dao.DuplicateKeyException dupe) {
            // P2-3：真并发双设备首次 PUT 撞 uq_draft_app（与 /import 同形转译）——
            // 转 409 + currentVersion；其他 DataAccessException 不属于唯一约束，不在此吞。
            throw service.concurrentCreateConflict(appId);
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.ETAG, DraftService.etag(result.version()))  // RFC7232 规范：ETag: "vN"
                .body(ApiResponse.ok(Map.of("version", result.version(),
                        "documentHash", result.documentHash(),
                        "updatedAt", java.time.Instant.now().toString())));
    }

    @GetMapping
    public ResponseEntity<ApiResponse<Object>> get(@PathVariable UUID appId) {
        authorizer.require(RoleAuthorizer.PermissionPoint.DRAFT_READ, appId);
        Draft draft = service.get(appId);
        JsonNode schema;
        try {
            schema = new com.fasterxml.jackson.databind.ObjectMapper().readTree(draft.documentJson());
        } catch (Exception e) {
            throw new IllegalStateException("parse draft document failed", e);
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.ETAG, DraftService.etag(draft.version()))  // RFC7232 规范：ETag: "vN"
                .body(ApiResponse.ok(Map.of("version", draft.version(), "schema", schema,
                        "documentHash", draft.documentHash(), "updatedAt",
                        draft.updatedAt() == null ? "" : draft.updatedAt().toString())));
    }

    @PostMapping("/import")
    public ApiResponse<Object> importDraft(
            @PathVariable UUID appId,
            @RequestHeader("Idempotency-Key") String key,
            @RequestBody ImportDraftRequest req) {
        authorizer.require(RoleAuthorizer.PermissionPoint.DRAFT_WRITE, appId);
        DraftImportService.ImportResult result;
        try {
            result = importService.importDraft(appId, key, req.schema(), req.localHash());
        } catch (org.springframework.dao.DuplicateKeyException dupe) {
            // F-3b（QA P2-D）：真并发同 app 首建撞 uq_draft_app（P4-B5 换绑）—— importService 事务已回滚，
            // 此处按既有 409 三选一语义转译（P2-SPEC §5.4）；其他 PSQLException 不属于唯一约束，不在此吞。
            throw importService.concurrentCreateConflict(appId, req.localHash());
        }
        return ApiResponse.ok(Map.of("version", result.version(), "documentHash", result.documentHash(),
                "resolution", result.resolution()));
    }
}
