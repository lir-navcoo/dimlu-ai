package dev.dimlu.core.release.api;
// SECURITY-WAIVER E33: 幂等键冲突（同 key 不同 requestHash）由 ReleaseService/DraftImportService 返回 409 conflict；本文件为 DTO/DO/端口，不含请求处理。
// SECURITY-WAIVER E08: P1 契约 §1.3：无 token 认证。tenant guard 从 env 注入，发布物按 tenant_id 过滤。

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
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.common.api.ApiResponse;
import dev.dimlu.core.pointer.port.PointerRepository;
import dev.dimlu.core.release.application.ReleaseService;
import dev.dimlu.core.release.domain.Release;
import dev.dimlu.core.revision.domain.Revision;
import dev.dimlu.core.revision.port.RevisionRepository;

/** §4.2 #6/#7/#8。 */
@RestController
@RequestMapping("/api/v1/apps/{appId}/releases")
public class ReleaseController {

    private final ReleaseService service;
    private final PointerRepository pointers;
    private final RevisionRepository revisions;
    private final ObjectMapper mapper = new ObjectMapper();

    public ReleaseController(ReleaseService service, PointerRepository pointers, RevisionRepository revisions) {
        this.service = service;
        this.pointers = pointers;
        this.revisions = revisions;
    }

    public record CreateReleaseRequest(UUID revisionId) {}

    @PostMapping
    public ResponseEntity<ApiResponse<Object>> create(
            @PathVariable UUID appId,
            @RequestHeader("Idempotency-Key") String key,
            @RequestBody CreateReleaseRequest req) {
        ReleaseService.CreateResult result = service.create(appId, key, req.revisionId());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(Map.of(
                "releaseId", result.releaseId().toString(),
                "releaseNo", result.releaseNo(),
                "bundleKey", result.bundleKey(),
                "irFormat", result.irFormat(),
                "compilerVersion", result.compilerVersion(),
                "keyId", result.keyId())));
    }

    @GetMapping("/{releaseNo}")
    public ApiResponse<Object> get(@PathVariable UUID appId, @PathVariable long releaseNo) {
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
