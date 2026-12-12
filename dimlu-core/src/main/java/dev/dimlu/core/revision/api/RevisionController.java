package dev.dimlu.core.revision.api;
// SECURITY-WAIVER E08: P1 契约 §1.3：无 token 认证。tenant guard 从 env 注入，Revision 按 tenant_id 过滤。

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import dev.dimlu.core.common.api.ApiResponse;
import dev.dimlu.core.revision.application.RevisionService;

/** §4.2 #5：POST /revisions。 */
@RestController
@RequestMapping("/api/v1/apps/{appId}/revisions")
public class RevisionController {

    private final RevisionService service;

    public RevisionController(RevisionService service) {
        this.service = service;
    }

    public record CreateRevisionRequest(long draftVersion) {}

    @PostMapping
    public ResponseEntity<ApiResponse<Object>> create(@PathVariable UUID appId,
                                                        @RequestBody CreateRevisionRequest req) {
        RevisionService.CreateResult result = service.create(appId, req.draftVersion());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(java.util.Map.of(
                "revisionId", result.revisionId().toString(),
                "revisionNo", result.revisionNo(),
                "schemaHash", result.schemaHash(),
                "gateResult", result.gateResult())));
    }
}
