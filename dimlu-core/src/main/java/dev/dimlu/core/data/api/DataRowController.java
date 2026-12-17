package dev.dimlu.core.data.api;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.common.json.StructuralValidator.Issue;
import dev.dimlu.core.common.rbac.RoleAuthorizer;
import dev.dimlu.core.data.application.DataExportService;
import dev.dimlu.core.data.application.DataRowService;
import dev.dimlu.core.data.application.DataRowService.RowView;

// E04-WAIVER: 本文件为路由装配层（controller），不自行开启 transaction；写边界在数据行服务与
// 单语句 CAS/软删（自身原子），与 AppController 既有分层纪律一致（ADR-0002）。
/**
 * 自建业务数据行 CRUD（P4-SPEC-DATA §4.2 #22-26）：URL 含 appId（第二隔离维度），
 * 仅 jwt 用户态可用（env 模式数据面不可用 -> 404；key 态由 C7 开放面门 404，AC-DA-12）。
 * RBAC（P4-SPEC-RBAC §4.3）：#22/#25/#26 data:write、#23/#24 data:read，app 域判定
 * （env 404 guard 先行，行为逐字节不变 AC-RBAC-11）。
 * #43 导出（P4-SPEC-CONSOLE §4.3）：data:export（editor+，18→19），同步流式 CSV。
 */
@RestController
@RequestMapping("/api/v1/apps/{appId}/data")
public class DataRowController {

    private static final Logger log = LoggerFactory.getLogger(DataRowController.class);

    /** #43 导出执行预算 8s（Controller 层，§4.3：无外部依赖故高于 #27 查询的 5s）。 */
    private static final long EXPORT_BUDGET_MS = 8_000;

    private final DataRowService service;
    private final DataExportService exportService;
    private final AuthModeGuard authModeGuard;
    private final RoleAuthorizer authorizer;

    /** 既有测试用构造：不接导出（C2 契约测试行为不变）。 */
    public DataRowController(DataRowService service, AuthModeGuard authModeGuard, RoleAuthorizer authorizer) {
        this(service, null, authModeGuard, authorizer);
    }

    /** Spring 装配构造（#43 导出接入）。 */
    @org.springframework.beans.factory.annotation.Autowired
    public DataRowController(DataRowService service, DataExportService exportService,
                             AuthModeGuard authModeGuard, RoleAuthorizer authorizer) {
        this.service = service;
        this.exportService = exportService;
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

    /**
     * #43 导出（P4-SPEC-CONSOLE §4.3）：同步流式 text/csv，上限 50,000 行预检拒绝
     * （EXPORT_LIMIT_EXCEEDED 422 + {limit,total}，在任何字节写出之前，AC-CN-17）；
     * filter/sort 逐字复用 #23 白名单语义；无分页参数（导出 = 全量语义，出现即 400）；
     * 响应头 X-Dimlu-Export-Total = 预检计数，供下载方核对行数一致性（流式无原子性可检测化）。
     * GET 读幂等；key 态 404（与 #22-27 同界，C7 开放面门）；env 模式 404（guard）。
     */
    @GetMapping("/{modelId}/export")
    public void export(@PathVariable UUID appId, @PathVariable String modelId,
                       @RequestParam(required = false) String page,
                       @RequestParam(required = false) String limit,
                       @RequestParam(required = false) List<String> filter,
                       @RequestParam(required = false) String sort,
                       jakarta.servlet.http.HttpServletResponse response) throws java.io.IOException {
        guard();
        authorizer.require(RoleAuthorizer.PermissionPoint.DATA_EXPORT, appId);
        // 导出 = 全量语义：page/limit 属 #23 分页参数，出现即 400（不提供部分导出入口）
        if (page != null || limit != null) {
            throw BusinessException.badRequest(List.of(new Issue("/page", "invalid",
                    "export is full-scope: pagination parameters are not accepted")));
        }
        // 预检（模型校验 + filter/sort 白名单 + count）：全部失败语义发生在写出之前
        var plan = exportService.plan(appId, modelId, filter, sort);
        response.setStatus(HttpStatus.OK.value());
        response.setContentType("text/csv; charset=utf-8");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + modelId + "-"
                + LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE) + ".csv\"");
        // total 头 = 预检计数（不是写出数）：中途超时/断连时 written < total，下载方据此检出重试
        response.setHeader("X-Dimlu-Export-Total", String.valueOf(plan.total()));
        try {
            exportService.writeCsv(plan, response.getOutputStream(), EXPORT_BUDGET_MS);
        } catch (java.io.IOException clientGone) {
            // 客户端中途断连：响应已提交，无 JSON 兜底可写；total 头即核对凭据（§4.3 固有边界）
            log.warn("export stream aborted requestId={} modelId={}", TenantContext.requestId(), modelId);
        }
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
