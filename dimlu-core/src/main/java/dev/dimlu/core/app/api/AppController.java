package dev.dimlu.core.app.api;
// SECURITY-WAIVER E08: P1 契约 §1.3：无 token 认证。tenant 归属由 TenantInterceptor 的 guard 从 env 注入，所有查询由 TenantLineInnerInterceptor 按 tenant_id 过滤。

import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import dev.dimlu.core.app.application.AppService;
import dev.dimlu.core.app.domain.App;
import dev.dimlu.core.common.api.ApiResponse;

/** §4.2 #1/#2：POST /apps、GET /apps/{appId}。契约字段固定，不单方改。 */
@RestController
@RequestMapping("/api/v1/apps")
public class AppController {

    private final AppService service;

    public AppController(AppService service) {
        this.service = service;
    }

    public record CreateAppRequest(String appKey, String title) {}

    @PostMapping
    public ResponseEntity<ApiResponse<Object>> create(@RequestBody CreateAppRequest req) {
        App app = service.create(req.appKey(), req.title());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(
                Map.of("appId", app.id().toString(), "appKey", app.appKey(), "title", app.title())));
    }

    @GetMapping("/{appId}")
    public ApiResponse<Object> get(@PathVariable UUID appId) {
        App app = service.get(appId);
        return ApiResponse.ok(Map.of("appId", app.id().toString(), "appKey", app.appKey(),
                "title", app.title(), "status", app.status()));
    }
}
