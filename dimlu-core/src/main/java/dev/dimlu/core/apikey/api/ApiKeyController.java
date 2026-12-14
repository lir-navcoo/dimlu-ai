package dev.dimlu.core.apikey.api;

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

import dev.dimlu.core.apikey.application.ApiKeyService;
import dev.dimlu.core.common.api.ApiResponse;
import dev.dimlu.core.common.api.PageQuery;

/**
 * 凭据管理端点（P4-SPEC §4.2 #19-21，契约字段固定）：全部仅 Bearer JWT 用户态可调
 * （key 不能造 key——key 态由 ApiKeyOpenApiGate 404 隐藏，AC-OA-02）。
 * #19 响应体携带 key 明文仅此一次；#20 不含 key/hash；#21 吊销即刻生效。
 */
@RestController
@RequestMapping("/api/v1/api-keys")
public class ApiKeyController {

    private final ApiKeyService service;

    public ApiKeyController(ApiKeyService service) {
        this.service = service;
    }

    public record CreateApiKeyRequest(String name) {}

    /** #19：201 {id, name, key, keyPrefix, createdAt}——key 明文仅此一次返回（AC-OA-03）。 */
    @PostMapping
    public ResponseEntity<ApiResponse<Object>> create(@RequestBody CreateApiKeyRequest req) {
        ApiKeyService.CreatedKey created = service.create(req.name());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(Map.of(
                "id", created.id().toString(), "name", created.name(),
                "key", created.key(), "keyPrefix", created.keyPrefix(),
                "createdAt", created.createdAt().toString())));
    }

    /** #20：200 {items, total, page, limit, hasMore}，items 不含 key/hash（§4.2 #20）。 */
    @GetMapping
    public ApiResponse<Object> list(
            @RequestParam(required = false) String page,
            @RequestParam(required = false) String limit) {
        PageQuery pq = PageQuery.parse(page, limit);
        var result = service.list(pq.page(), pq.limit());
        return ApiResponse.ok(result);
    }

    /** #21：200 {id}；重复吊销/跨租户/不存在统一 404（AC-OA-04）。 */
    @DeleteMapping("/{id}")
    public ApiResponse<Object> revoke(@PathVariable UUID id) {
        return ApiResponse.ok(Map.of("id", service.revoke(id).toString()));
    }
}
