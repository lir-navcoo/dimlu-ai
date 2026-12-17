package dev.dimlu.core.connection.api;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import dev.dimlu.core.common.api.ApiResponse;
import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.api.PageQuery;
import dev.dimlu.core.common.api.PageResult;
import dev.dimlu.core.common.config.AuthModeGuard;
import dev.dimlu.core.common.rbac.RoleAuthorizer;
import dev.dimlu.core.connection.application.ConnectionService;
import dev.dimlu.core.connection.application.ConnectionTester;
import dev.dimlu.core.connection.application.ConnectionService.ConnectionView;

/**
 * 连接管理面端点（P4-SPEC-INTEGRATION §5.2，#38–42）：CRUD 四端点鉴权/幂等/软删形态逐字复用
 * C4 #35–37 裁决（admin 门控 connection:manage / 软删 / DELETE 二次 404 / 跨租户 404）；
 * #42 只测已存连接（内联 endpoint 探测形态 422 拒绝——防开放 SSRF 探针面，AC-INT-06）。
 * 认证面（§5.1）：仅 jwt 用户态；env 模式 404（RoleAuthorizer 直通语义不变）；key 态经
 * ApiKeyOpenApiGate 404（连接管理是人的配置面，不纳入 C7 开放面）。
 */
@RestController
@RequestMapping("/api/v1/apps/{appId}/connections")
public class ConnectionController {

    private final ConnectionService service;
    private final ConnectionTester tester;
    private final AuthModeGuard authModeGuard;
    private final RoleAuthorizer authorizer;

    public ConnectionController(ConnectionService service, ConnectionTester tester,
                                AuthModeGuard authModeGuard, RoleAuthorizer authorizer) {
        this.service = service;
        this.tester = tester;
        this.authModeGuard = authModeGuard;
        this.authorizer = authorizer;
    }

    /** #38：200 分页 {items,total,page,limit,hasMore}；query page/limit/kind。 */
    @GetMapping
    public ApiResponse<Object> list(@PathVariable UUID appId,
                                    @RequestParam(required = false) String page,
                                    @RequestParam(required = false) String limit,
                                    @RequestParam(required = false) String kind) {
        envModeForbidden();
        authorizer.require(RoleAuthorizer.PermissionPoint.CONNECTION_READ, appId);
        PageResult<ConnectionView> result = service.list(appId, kind, PageQuery.parse(page, limit));
        return ApiResponse.ok(result);
    }

    /** #39：201 {id,name,kind,endpoint,credentialSource,createdAt}；凭据二选一/重名 422。 */
    @PostMapping
    public org.springframework.http.ResponseEntity<ApiResponse<Object>> create(
            @PathVariable UUID appId, @RequestBody ConnectionService.CreateRequest req) {
        envModeForbidden();
        authorizer.require(RoleAuthorizer.PermissionPoint.CONNECTION_MANAGE, appId);
        ConnectionView view = service.create(appId, req);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", view.id());
        data.put("name", view.name());
        data.put("kind", view.kind());
        data.put("endpoint", view.endpoint());
        data.put("credentialSource", view.credentialSource());
        data.put("createdAt", view.createdAt());
        return org.springframework.http.ResponseEntity.status(
                org.springframework.http.HttpStatus.CREATED).body(ApiResponse.ok(data));
    }

    /** #40：200 部分更新（凭据轮换 = 重加密，写后不可读回）；422/403/404。 */
    @PatchMapping("/{connectionId}")
    public ApiResponse<Object> patch(@PathVariable UUID appId, @PathVariable UUID connectionId,
                                     @RequestBody ConnectionService.PatchRequest req) {
        envModeForbidden();
        authorizer.require(RoleAuthorizer.PermissionPoint.CONNECTION_MANAGE, appId);
        ConnectionView view = service.patch(appId, connectionId, req);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", view.id());
        data.put("name", view.name());
        data.put("kind", view.kind());
        data.put("endpoint", view.endpoint());
        data.put("credentialSource", view.credentialSource());
        data.put("createdAt", view.createdAt());
        data.put("updatedAt", view.updatedAt());
        return ApiResponse.ok(data);
    }

    /** #41：200 {id}（软删）；第二次删除 404（AC-OA-04 先例）。 */
    @DeleteMapping("/{connectionId}")
    public ApiResponse<Object> remove(@PathVariable UUID appId, @PathVariable UUID connectionId) {
        envModeForbidden();
        authorizer.require(RoleAuthorizer.PermissionPoint.CONNECTION_MANAGE, appId);
        service.delete(appId, connectionId);
        return ApiResponse.ok(Map.of("id", connectionId.toString()));
    }

    /**
     * #42：200 {ok, reason?, latencyMs}；只测已存连接——请求体非空 = ad-hoc 内联探测形态，
     * 构造上 422 拒绝（AC-INT-06）；reason 只含分类不含 host/凭据（E16）。
     */
    @PostMapping("/{connectionId}/test")
    public ApiResponse<Object> test(@PathVariable UUID appId, @PathVariable UUID connectionId,
                                    @RequestBody(required = false) Map<String, Object> body) {
        envModeForbidden();
        authorizer.require(RoleAuthorizer.PermissionPoint.CONNECTION_MANAGE, appId);
        if (body != null && !body.isEmpty()) {
            throw BusinessException.validation(java.util.List.of(Map.of(
                    "path", "/body", "code", "field.unsupported",
                    "message", "connection test only accepts an existing connection id;"
                            + " inline endpoint probing is not allowed")));
        }
        var connection = service.requireActive(appId, connectionId);
        var result = tester.test(appId, connection);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("ok", result.ok());
        if (!result.ok()) data.put("reason", result.reason());
        data.put("latencyMs", result.latencyMs());
        return ApiResponse.ok(data);
    }

    /** env 模式 404（连接管理是人的配置面，对齐 #27/#35–37 env 弃用态纪律；直通语义不变）。 */
    private void envModeForbidden() {
        if (authModeGuard.mode() == AuthModeGuard.Mode.ENV) throw BusinessException.notFound();
    }
}
