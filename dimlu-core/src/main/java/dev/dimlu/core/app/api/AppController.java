package dev.dimlu.core.app.api;
// SECURITY-WAIVER E08: 认证由认证拦截器承担（dimlu.auth.mode=jwt 下 Bearer 强制，P2-SPEC-JWT §4.3）；mode=env 沿用 P1 §1.3 显式风险；租户隔离由 TenantLineInnerInterceptor 按 tenant_id 过滤（E09）。
// E04-WAIVER: 本文件为路由装配层，自身不开事务；全部写路径的事务边界在 AppService（@Transactional rename/delete，E04 app+pointer 同事务），分层单向依赖见 ADR-0002。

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

import dev.dimlu.core.app.application.AppService;
import dev.dimlu.core.app.domain.App;
import dev.dimlu.core.common.api.ApiResponse;
import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.api.ETag;
import dev.dimlu.core.common.api.PageQuery;
import dev.dimlu.core.common.rbac.RoleAuthorizer;

/**
 * §4.2 #1/#2 + P2-SPEC §3.2 #12/#13/#14。契约字段固定，不单方改。
 * 乐观锁输入二取一：If-Match 头或 body.expectedVersion；同时出现且不一致 -> 400（AC-P2-07）。
 * RBAC（P4-SPEC-RBAC §4.3）：#1/#12 租户级判定；#2/#13/#14 app 域 effective role 判定。
 */
@RestController
@RequestMapping("/api/v1/apps")
public class AppController {

    private final AppService service;
    private final RoleAuthorizer authorizer;

    public AppController(AppService service, RoleAuthorizer authorizer) {
        this.service = service;
        this.authorizer = authorizer;
    }

    public record CreateAppRequest(String appKey, String title) {}
    public record RenameAppRequest(String title, Long expectedVersion) {}

    @PostMapping
    public ResponseEntity<ApiResponse<Object>> create(@RequestBody CreateAppRequest req) {
        authorizer.require(RoleAuthorizer.PermissionPoint.APP_MANAGE);
        App app = service.create(req.appKey(), req.title());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(Map.of(
                "appId", app.id().toString(), "appKey", app.appKey(), "title", app.title(),
                "version", app.version())));  // P2-SPEC §3.3：201 新增 version 字段（纯增量）
    }

    /** #12 目录列表：分页越界 400 不 clamp（AC-P2-02）；appKey 精确过滤，未命中空列表非 404。 */
    @GetMapping
    public ApiResponse<Object> list(
            @RequestParam(required = false) String page,
            @RequestParam(required = false) String limit,
            @RequestParam(required = false) String appKey) {
        PageQuery pq = PageQuery.parse(page, limit);
        authorizer.require(RoleAuthorizer.PermissionPoint.APP_READ); // #12 租户级：目录不受 membership 限制（§4.3）
        var result = service.list(appKey, pq.page(), pq.limit());
        return ApiResponse.ok(result);
    }

    @GetMapping("/{appId}")
    public ApiResponse<Object> get(@PathVariable UUID appId) {
        authorizer.require(RoleAuthorizer.PermissionPoint.APP_READ, appId);
        App app = service.get(appId);
        return ApiResponse.ok(Map.of("appId", app.id().toString(), "appKey", app.appKey(),
                "title", app.title(), "status", app.status(),
                "version", app.version()));  // P2-SPEC §3.3：200 新增 version 字段（纯增量）
    }

    /** #13 目录改名：只进 title；CAS 失败 409 + currentVersion（AC-P2-06），成功回 ETag。 */
    @PatchMapping("/{appId}")
    public ResponseEntity<ApiResponse<Object>> rename(
            @PathVariable UUID appId,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestBody RenameAppRequest req) {
        long expectedVersion = resolveExpectedVersion(ifMatch, req.expectedVersion());
        authorizer.require(RoleAuthorizer.PermissionPoint.APP_MANAGE, appId);
        App app = service.rename(appId, req.title(), expectedVersion);
        return ResponseEntity.ok()
                .header(HttpHeaders.ETAG, ETag.format(app.version()))
                .body(ApiResponse.ok(Map.of("appId", app.id().toString(), "appKey", app.appKey(),
                        "title", app.title(), "status", app.status(), "version", app.version())));
    }

    /** #14 目录删除：软删 app+pointer 同事务；重复删除第二次 404（AC-P2-10），无二次副作用。 */
    @DeleteMapping("/{appId}")
    public ApiResponse<Object> delete(@PathVariable UUID appId) {
        authorizer.require(RoleAuthorizer.PermissionPoint.APP_MANAGE, appId);
        service.delete(appId);
        return ApiResponse.ok(Map.of("appId", appId.toString()));
    }

    /** If-Match 与 expectedVersion 二取其一：都缺 -> 400；同给且不一致 -> 400（P2-SPEC §3.1）。 */
    private static long resolveExpectedVersion(String ifMatch, Long expectedVersion) {
        if (ifMatch != null) {
            long fromHeader = ETag.parse(ifMatch);
            if (expectedVersion != null && expectedVersion != fromHeader) {
                throw BusinessException.badRequest(java.util.List.of(java.util.Map.of(
                        "path", "/expectedVersion", "code", "invalid", "message",
                        "If-Match and expectedVersion must match when both present")));
            }
            return fromHeader;
        }
        if (expectedVersion == null) {
            throw BusinessException.badRequest(java.util.List.of(java.util.Map.of(
                    "path", "/expectedVersion", "code", "invalid", "message",
                    "If-Match header or expectedVersion is required")));
        }
        return expectedVersion;
    }
}
