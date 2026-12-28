package dev.dimlu.core.release.api;
// SECURITY-WAIVER E33: 幂等键冲突（同 key 不同 requestHash）由 ReleaseService/DraftImportService 返回 409 conflict；本文件为 DTO/DO/端口，不含请求处理。
// SECURITY-WAIVER E08: 认证由认证拦截器承担（dimlu.auth.mode=jwt 下 Bearer 强制，P2-SPEC-JWT §4.3）（env 模式已退役）；租户隔离由 TenantLineInnerInterceptor 按 tenant_id 过滤（E09）。

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import dev.dimlu.core.common.api.ApiResponse;
import dev.dimlu.core.common.api.PageQuery;
import dev.dimlu.core.common.api.PageResult;
import dev.dimlu.core.common.rbac.RoleAuthorizer;
import dev.dimlu.core.pointer.port.PointerRepository;
import dev.dimlu.core.release.application.ReleaseService;
import dev.dimlu.core.release.domain.Release;
import dev.dimlu.core.release.domain.ReleaseListItem;
import dev.dimlu.core.revision.domain.Revision;
import dev.dimlu.core.revision.port.RevisionRepository;

/** §4.2 #6/#7/#8 + P2-SPEC §3.2 #15（releases 分页列表）。
 * RBAC（P4-SPEC-RBAC §4.1 裁定值）：#6 release:publish 放宽 editor；#7/#8/#15 release:read 三值 Y。 */
@RestController
@RequestMapping("/api/v1/apps/{appId}/releases")
public class ReleaseController {

    private final ReleaseService service;
    private final PointerRepository pointers;
    private final RevisionRepository revisions;
    private final RoleAuthorizer authorizer;
    private final ObjectMapper mapper = new ObjectMapper();

    public ReleaseController(ReleaseService service, PointerRepository pointers,
                             RevisionRepository revisions, RoleAuthorizer authorizer) {
        this.service = service;
        this.pointers = pointers;
        this.revisions = revisions;
        this.authorizer = authorizer;
    }

    public record CreateReleaseRequest(@NotNull UUID revisionId) {}

    @PostMapping
    public ResponseEntity<ApiResponse<Object>> create(
            @PathVariable UUID appId,
            @RequestHeader("Idempotency-Key") String key,
            @Valid @RequestBody CreateReleaseRequest req) {
        authorizer.require(RoleAuthorizer.PermissionPoint.RELEASE_PUBLISH, appId);
        ReleaseService.CreateResult result = service.create(appId, key, req.revisionId());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(Map.of(
                "releaseId", result.releaseId().toString(),
                "releaseNo", result.releaseNo(),
                "bundleKey", result.bundleKey(),
                "irFormat", result.irFormat(),
                "compilerVersion", result.compilerVersion(),
                "keyId", result.keyId())));
    }

    /** #15 releases 分页列表（P2-SPEC §3.2）：无 release 返回 200 空列表，不是 404（AC-P2-12）。 */
    @GetMapping
    public ApiResponse<Object> list(
            @PathVariable UUID appId,
            @RequestParam(required = false) String page,
            @RequestParam(required = false) String limit) {
        PageQuery pq = PageQuery.parse(page, limit);
        authorizer.require(RoleAuthorizer.PermissionPoint.RELEASE_READ, appId);
        PageResult<ReleaseListItem> result = service.listReleases(appId, pq.page(), pq.limit());
        UUID activeReleaseId = pointers.findByApp(appId).map(p -> p.releaseId()).orElse(null);
        List<Map<String, Object>> items = result.items().stream().map(item -> {
            Map<String, Object> view = new java.util.LinkedHashMap<String, Object>();
            view.put("releaseId", item.releaseId().toString());
            view.put("releaseNo", item.releaseNo());
            view.put("revisionNo", item.revisionNo());
            view.put("schemaHash", item.schemaHash());
            view.put("irFormat", item.irFormat());
            view.put("compilerVersion", item.compilerVersion());
            view.put("bundleSize", item.bundleSize());
            view.put("keyId", item.keyId());
            // activated：至多一条 true（uq_pointer_app 不变量，AC-P2-11）
            view.put("activated", activeReleaseId != null && activeReleaseId.equals(item.releaseId()));
            view.put("createdAt", item.createdAt() == null ? "" : item.createdAt().toString());
            return view;
        }).toList();
        return ApiResponse.ok(PageResult.of(items, result.total(), result.page(), result.limit()));
    }

    @GetMapping("/{releaseNo}")
    public ApiResponse<Object> get(@PathVariable UUID appId, @PathVariable long releaseNo) {
        authorizer.require(RoleAuthorizer.PermissionPoint.RELEASE_READ, appId);
        Release r = service.get(appId, releaseNo);
        boolean activated = pointers.findByApp(appId).map(p -> p.releaseId().equals(r.id())).orElse(false);
        long revisionNo = revisions.findById(r.revisionId()).map(Revision::revisionNo).orElse(0L);
        return ApiResponse.ok(Map.of(
                "releaseId", r.id().toString(),
                "releaseNo", r.releaseNo(),
                "revisionNo", revisionNo,
                "bundleKey", r.bundleKey(),
                "schemaHash", r.schemaHash(),
                "irFormat", r.irFormat(),
                "diagnosticsDigest", r.diagnosticsDigest(),
                "capabilities", readJson(r.capabilitiesJson()),
                "activated", activated,
                "keyId", r.keyId()));
    }

    @GetMapping("/{releaseNo}/bundle")
    public ResponseEntity<ApiResponse<Object>> bundle(@PathVariable UUID appId, @PathVariable long releaseNo) {
        authorizer.require(RoleAuthorizer.PermissionPoint.RELEASE_READ, appId);
        ReleaseService.BundleRead read = service.readBundle(appId, releaseNo);
        return ResponseEntity.ok()
                .header("X-Bundle-Cache", read.cache())
                .cacheControl(CacheControl.maxAge(60, TimeUnit.SECONDS).cachePublic()
                        .staleWhileRevalidate(300, TimeUnit.SECONDS))
                .body(ApiResponse.ok(Map.of("bundle", read.bundle())));
    }

    private JsonNode readJson(String json) {
        try {
            return mapper.readTree(json == null ? "[]" : json);
        } catch (Exception e) {
            throw new IllegalStateException("parse capabilities failed", e);
        }
    }
}
