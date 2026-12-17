package dev.dimlu.core.data.application;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.api.ErrorCode;
import dev.dimlu.core.app.port.AppRepository;
import dev.dimlu.core.common.json.StructuralValidator.Issue;
import dev.dimlu.core.data.domain.DataConnection;
import dev.dimlu.core.data.port.ActiveReleaseDocumentPort;

/**
 * 统一查询端点 #27（P4-SPEC-DATA §4.3/§5.1）：model/sql/http 三执行器同一响应形状，
 * 服务端 Java 执行（凭据不出服务端）；整体 5s 预算（外部执行器内部 3s），
 * 最多 1000 行 + truncated=true 显式标记；外部不可达 503，模板非法 422。
 * 只读取声明，不复制 TS 语义校验规则（§5.2）。
 */
@Service
public class DataQueryService {

    /** 契约常量：行数上限与查询总预算（§4.3，代码常量不开 env 口）。 */
    public static final int MAX_ROWS = 1000;
    public static final long QUERY_BUDGET_SECONDS = 5;

    private final DataModelResolver resolver;
    private final ActiveReleaseDocumentPort documents;
    private final DataRowService rows;
    private final SqlTemplateExecutor sql;
    private final HttpQueryExecutor http;
    private final AppRepository apps;
    private final ConnectionCredentialResolver credentials;
    private final ObjectMapper mapper = new ObjectMapper();

    public DataQueryService(DataModelResolver resolver, ActiveReleaseDocumentPort documents,
                            DataRowService rows, SqlTemplateExecutor sql, HttpQueryExecutor http,
                            AppRepository apps, ConnectionCredentialResolver credentials) {
        this.resolver = resolver;
        this.documents = documents;
        this.rows = rows;
        this.sql = sql;
        this.http = http;
        this.apps = apps;
        this.credentials = credentials;
    }

    public record QueryResult(List<Object> rows, Long total, boolean truncated, String source) {}

    /** transportId 解析到当前 active release 声明；未命中 -> 422 connection.missing。 */
    public QueryResult query(UUID appId, String transportId, JsonNode input) {
        // 归属校验沿用 P1 #2：app 不存在/跨租户统一 404（AC-DA-04）
        if (apps.findById(appId).isEmpty()) throw dev.dimlu.core.common.api.BusinessException.notFound();
        if (transportId == null || transportId.isBlank()) {
            throw DataModelResolver.issue("/transportId", "connection.missing", "transportId required");
        }
        JsonNode declaration = resolver.query(appId, transportId);
        String kind = declaration.path("kind").asText();
        // TenantContext/MDC 为 ThreadLocal：异步预算线程须显式继承请求上下文，
        // 否则租户拦截器拒绝裸查询（真库冒烟实证）；用户态数据 API 只需 tid/sub/requestId 三元组。
        // C3 流程执行链路（P4-SPEC-ORCHESTRATION §5.4）：无 userId，subject = "flow:<flowId>:<runId>"
        // 原样传播（userIdOrNull + setFull，不破坏既有 subject 语义）。
        UUID tenantId = dev.dimlu.core.common.context.TenantContext.tenantId();
        UUID tenantUser = dev.dimlu.core.common.context.TenantContext.userIdOrNull();
        String tenantSubject = dev.dimlu.core.common.context.TenantContext.subjectOrNull();
        String tenantRequestId = dev.dimlu.core.common.context.TenantContext.requestId();
        CompletableFuture<List<Object>> future = CompletableFuture.supplyAsync(() -> {
            dev.dimlu.core.common.context.TenantContext.setFull(tenantId, tenantUser, tenantSubject, tenantRequestId);
            org.slf4j.MDC.put("requestId", tenantRequestId);
            try {
                return executeDeclaration(appId, declaration, input);
            } finally {
                dev.dimlu.core.common.context.TenantContext.clear();
                org.slf4j.MDC.remove("requestId");
            }
        });
        try {
            List<Object> all = future.get(QUERY_BUDGET_SECONDS, TimeUnit.SECONDS);
            boolean truncated = all.size() > MAX_ROWS;
            List<Object> page = truncated ? new ArrayList<>(all.subList(0, MAX_ROWS)) : all;
            Long total = "model".equals(kind) ? (long) all.size() : null;
            return new QueryResult(page, total, truncated, kind);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw unavailable("query timeout");
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw unavailable("query interrupted");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof BusinessException be) throw be;
            org.slf4j.LoggerFactory.getLogger(DataQueryService.class).warn(
                    "data_query_execution_failed cause={} message={}", cause == null ? "unknown" : cause.getClass().getSimpleName(),
                    cause == null ? "" : cause.getMessage());
            throw unavailable("query execution failed");
        }
    }

    private List<Object> executeDeclaration(UUID appId, JsonNode declaration, JsonNode input) {
        String kind = declaration.path("kind").asText();
        return switch (kind) {
            case "model" -> {
                int limit = declaration.path("limit").asInt(MAX_ROWS);
                if (limit > MAX_ROWS) limit = MAX_ROWS;
                // RowView 含 Instant，显式转字符串（不依赖 JSR-310 module 的 ObjectMapper 配置）
                ArrayList<Object> modelRows = new ArrayList<>();
                for (var r : rows.queryRows(appId, declaration, limit + 1)) {
                    com.fasterxml.jackson.databind.node.ObjectNode n = mapper.createObjectNode();
                    n.put("id", r.id().toString());
                    n.set("data", r.data());
                    n.put("version", r.version());
                    n.put("createdAt", r.createdAt() == null ? "" : r.createdAt().toString());
                    n.put("updatedAt", r.updatedAt() == null ? "" : r.updatedAt().toString());
                    modelRows.add(n);
                }
                yield modelRows;
            }
            case "sql" -> {
                String connectionId = declaration.path("connectionId").asText();
                if (connectionId.isEmpty()) throw issue("/connectionId", "connection.missing", "connectionId required");
                DataConnection connection = resolver.connection(appId, connectionId);
                if (!"postgres".equals(connection.kind())) {
                    throw issue("/connectionId", "query.template", "SQL query requires postgres connection");
                }
                yield new ArrayList<>(sql.execute(declaration.path("template").asText(), input,
                        () -> resolveCredential(appId, connection, connectionId),
                        connection.endpoint(), connectionId).stream()
                        .map(mapper::valueToTree).toList());
            }
            case "http" -> {
                if (!"GET".equals(declaration.path("method").asText("GET"))) {
                    throw issue("/method", "query.template", "only GET is allowed for HTTP queries");
                }
                String connectionId = declaration.path("connectionId").asText();
                DataConnection connection = resolver.connection(appId, connectionId);
                if (!"http".equals(connection.kind())) {
                    throw issue("/connectionId", "query.template", "HTTP query requires http connection");
                }
                yield new ArrayList<>(http.execute(connection.endpoint(),
                        declaration.path("pathTemplate").asText("/"), input,
                        () -> resolveCredential(appId, connection, connectionId)).stream()
                        .map(mapper::valueToTree).toList());
            }
            default -> throw issue("/kind", "query.template", "unsupported query kind: " + kind);
        };
    }

    /**
     * C5 双轨凭据解析（§15.3，AC-INT-17/20）：env 模式缺失 = 422 connection.missing
     * （C2 语义逐字节不变：message 含 env 引用名不含值）；加密模式解密失败 = 503 credential_decrypt
     * 指名连接（不入错误码表）。
     */
    private String resolveCredential(UUID appId, DataConnection connection, String connectionRef) {
        try {
            return credentials.resolve(appId, connection, connectionRef);
        } catch (dev.dimlu.core.common.vault.CredentialMissingException e) {
            // C2 既有 env 缺失语义：issue 路径/码/message 逐字节保留
            throw issue("/credentialEnv", "connection.missing", e.getMessage());
        } catch (dev.dimlu.core.common.vault.CredentialDecryptException e) {
            throw new BusinessException(ErrorCode.STORAGE_UNSUPPORTED, "data source unavailable",
                    Map.of("issues", List.of(new Issue("/connectionId", "credential_decrypt",
                            "connection credential decrypt failed: " + connectionRef))));
        }
    }

    private static BusinessException issue(String path, String code, String message) {
        return BusinessException.dataQueryInvalid(List.of(new Issue(path, code, message)));
    }

    private static BusinessException unavailable(String message) {
        return new BusinessException(ErrorCode.STORAGE_UNSUPPORTED, "data source unavailable",
                Map.of("issues", List.of(new Issue("/transportId", "connection.missing", message))));
    }
}
