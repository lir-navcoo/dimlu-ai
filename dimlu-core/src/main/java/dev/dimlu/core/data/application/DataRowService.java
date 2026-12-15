package dev.dimlu.core.data.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.app.port.AppRepository;
import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.api.ETag;
import dev.dimlu.core.common.api.PageQuery;
import dev.dimlu.core.common.api.PageResult;
import dev.dimlu.core.common.json.StructuralValidator.Issue;
import dev.dimlu.core.data.domain.DataRow;
import dev.dimlu.core.data.port.DataRowRepository;
import dev.dimlu.core.data.port.DataRowRepository.Filter;

/**
 * 自建业务行 CRUD（P4-SPEC-DATA §4.2 #22-26）：写入只认当前 active release 模型定义
 * （草稿态不收数据，AC-DA-03）；PATCH 乐观锁 CAS；DELETE 软删；越权统一 404。
 * tenant 由拦截器注入，app_id 来自 URL 并显式校验存在（第二隔离维度，E09）。
 */
@Service
public class DataRowService {

    private final DataRowRepository rows;
    private final DataModelResolver models;
    private final DataRowValidator validator;
    private final AppRepository apps;
    /** C3 data.changed 触发钩子（P4-SPEC-ORCHESTRATION §4.1）：写事务内原子启动；测试用 NO_OP。 */
    private final dev.dimlu.core.flow.port.RowChangeTrigger rowChangeTrigger;
    private final ObjectMapper mapper = new ObjectMapper();

    /** 既有测试用构造：不接触发钩子（C2 契约测试行为不变）。 */
    public DataRowService(DataRowRepository rows, DataModelResolver models,
                          DataRowValidator validator, AppRepository apps) {
        this(rows, models, validator, apps, NO_OP_TRIGGER);
    }

    /** Spring 装配构造（C3 data.changed 同事务触发接入）。 */
    @org.springframework.beans.factory.annotation.Autowired
    public DataRowService(DataRowRepository rows, DataModelResolver models,
                          DataRowValidator validator, AppRepository apps,
                          dev.dimlu.core.flow.port.RowChangeTrigger rowChangeTrigger) {
        this.rows = rows;
        this.models = models;
        this.validator = validator;
        this.apps = apps;
        this.rowChangeTrigger = rowChangeTrigger;
    }

    private static final dev.dimlu.core.flow.port.RowChangeTrigger NO_OP_TRIGGER = (appId, modelId, rowId, op, version) -> { };

    public record RowView(UUID id, JsonNode data, long version, Instant createdAt, Instant updatedAt) {}

    /** #22：201 {id, version, createdAt}；无幂等键（重试产生两行，§4.2 声明）。 */
    public DataRow create(UUID appId, String modelId, JsonNode data) {
        assertApp(appId);
        JsonNode model = models.model(appId, modelId);
        checkData(model, data);
        Instant now = Instant.now();
        DataRow row = new DataRow(UUID.randomUUID(), appId, modelId, writeJson(data), 1L, now, now, null);
        DataRow inserted = rows.insert(row);
        // data.changed 同事务触发（引擎共享事务管理器 → 原子提交/回滚，AC-OR-07/E04）
        rowChangeTrigger.onRowChanged(appId, modelId, inserted.id(), "create", inserted.version());
        return inserted;
    }

    /** #23：分页 + filter 白名单 + sort 单字段；越界 400 不 clamp。 */
    public PageResult<RowView> list(UUID appId, String modelId, String pageRaw, String limitRaw,
                                    List<String> filterRaw, String sortRaw) {
        assertApp(appId);
        JsonNode model = models.model(appId, modelId);
        PageQuery pq = PageQuery.parse(pageRaw, limitRaw);
        if (pq.limit() > 100) {
            throw BusinessException.badRequest(List.of(new Issue("/limit", "invalid", "limit must be <= 100")));
        }
        List<Filter> filters = parseFilters(model, filterRaw);
        String[] sort = parseSort(model, sortRaw);
        var found = rows.findPage(appId, modelId, filters, sort[0], Boolean.parseBoolean(sort[1]),
                pq.limit(), (pq.page() - 1) * pq.limit());
        long total = rows.count(appId, modelId, filters);
        List<RowView> items = found.stream().map(this::view).toList();
        return PageResult.of(items, total, pq.page(), pq.limit());
    }

    /** #24：单行读取；模型不匹配也 404（防跨模型探测）。 */
    public RowView get(UUID appId, String modelId, UUID rowId) {
        assertApp(appId);
        models.model(appId, modelId);
        DataRow row = rows.findById(appId, rowId).orElseThrow(BusinessException::notFound);
        if (!modelId.equals(row.modelId())) throw BusinessException.notFound();
        return view(row);
    }

    /** #25：If-Match CAS；不符 409 + currentVersion（不自动覆盖）。 */
    public RowView patch(UUID appId, String modelId, UUID rowId, String ifMatch, JsonNode data) {
        assertApp(appId);
        JsonNode model = models.model(appId, modelId);
        DataRow current = rows.findById(appId, rowId).orElseThrow(BusinessException::notFound);
        if (!modelId.equals(current.modelId())) throw BusinessException.notFound();
        long expected = ETag.parse(ifMatch);
        checkData(model, data);
        if (!rows.casUpdate(appId, rowId, expected, writeJson(data))) {
            DataRow fresh = rows.findById(appId, rowId).orElseThrow(BusinessException::notFound);
            throw BusinessException.conflict(java.util.Map.of("currentVersion", fresh.version()));
        }
        RowView updated = view(rows.findById(appId, rowId).orElseThrow(BusinessException::notFound));
        rowChangeTrigger.onRowChanged(appId, modelId, rowId, "update", updated.version());
        return updated;
    }

    /** #26：软删；重复删除第二次 404（重试安全）；跨模型 id 统一 404（QA-2 P1-2）。 */
    public UUID delete(UUID appId, String modelId, UUID rowId) {
        assertApp(appId);
        models.model(appId, modelId);
        DataRow current = rows.findById(appId, rowId).orElseThrow(BusinessException::notFound);
        if (!modelId.equals(current.modelId())) throw BusinessException.notFound();
        if (!rows.softDelete(appId, rowId)) throw BusinessException.notFound();
        rowChangeTrigger.onRowChanged(appId, modelId, rowId, "delete", current.version());
        return rowId;
    }

    /**
     * 流程 updateRow 步骤专用（P4-SPEC-ORCHESTRATION §4.2）：无 If-Match CAS——顺序编排无并发
     * 竞争方（契约声明），版本照常递增（读当前版本做 CAS 提交，竞态登记为已知限制）。
     * 校验/归属/越权语义与 #25 完全同链。
     */
    public RowView updateByFlow(UUID appId, String modelId, UUID rowId, JsonNode data) {
        assertApp(appId);
        JsonNode model = models.model(appId, modelId);
        DataRow current = rows.findById(appId, rowId).orElseThrow(BusinessException::notFound);
        if (!modelId.equals(current.modelId())) throw BusinessException.notFound();
        checkData(model, data);
        if (!rows.casUpdate(appId, rowId, current.version(), writeJson(data))) {
            throw BusinessException.notFound(); // 并发删除窗口：软删已发生，对流程即资源不存在
        }
        return view(rows.findById(appId, rowId).orElseThrow(BusinessException::notFound));
    }

    /** 查询端点复用：已声明字段白名单 + ≤1000 行（由调用方限制），返回截断标记。 */
    public List<RowView> queryRows(UUID appId, JsonNode query, int limit) {
        String modelId = query.path("modelId").asText();
        if (modelId.isEmpty()) throw DataModelResolver.issue("/modelId", "dataModel.missing", "modelId required");
        JsonNode model = models.model(appId, modelId);
        List<Filter> filters = parseFilters(model, textList(query.path("filter")));
        String[] sort = parseSort(model, query.path("sort").asText(null));
        return rows.findPage(appId, modelId, filters, sort[0], Boolean.parseBoolean(sort[1]), limit, 0)
                .stream().map(this::view).toList();
    }

    private void assertApp(UUID appId) {
        if (apps.findById(appId).isEmpty()) throw BusinessException.notFound();
    }

    private void checkData(JsonNode model, JsonNode data) {
        List<Issue> issues = validator.validate(model, data);
        if (!issues.isEmpty()) throw BusinessException.dataQueryInvalid(issues);
    }

    private RowView view(DataRow row) {
        try {
            return new RowView(row.id(), mapper.readTree(row.dataJson()), row.version(),
                    row.createdAt(), row.updatedAt());
        } catch (Exception e) {
            throw new IllegalStateException("parse data row failed", e);
        }
    }

    private String writeJson(JsonNode data) {
        try {
            return mapper.writeValueAsString(data);
        } catch (Exception e) {
            throw new IllegalStateException("serialize data row failed", e);
        }
    }

    /** field:eq|contains|gt:值，多条件 AND；操作符按字段 type 限定（§4.2）。 */
    private List<Filter> parseFilters(JsonNode model, List<String> raw) {
        List<Filter> filters = new ArrayList<>();
        if (raw == null) return filters;
        for (String expr : raw) {
            if (expr == null || expr.isBlank()) continue;
            String[] parts = expr.split(":", 3);
            if (parts.length != 3) {
                throw BusinessException.badRequest(List.of(new Issue("/filter", "invalid", "filter must be field:op:value")));
            }
            JsonNode field = findField(model, parts[0]);
            String type = field == null ? "" : field.path("type").asText();
            Filter.Op op = switch (parts[1]) {
                case "eq" -> Filter.Op.EQ;
                case "contains" -> "string".equals(type) ? Filter.Op.CONTAINS : null;
                case "gt" -> ("number".equals(type) || "integer".equals(type)) ? Filter.Op.GT : null;
                default -> null;
            };
            if (field == null || op == null) {
                throw BusinessException.badRequest(List.of(new Issue("/filter", "invalid",
                        "filter field or operator not allowed: " + expr)));
            }
            // QA-2 P1-1：gt 值必须是数字字面量——SQL 中 (data->>?)::numeric 对非法值会抛
            // PSQLException 冒泡成 500；按字段 type 在入口显式 400（P4-SPEC-DATA §4.2 #23）。
            if (op == Filter.Op.GT) {
                try {
                    new java.math.BigDecimal(parts[2]);
                } catch (NumberFormatException badValue) {
                    throw BusinessException.badRequest(List.of(new Issue("/filter", "invalid",
                            "filter value must be numeric for gt operator: " + expr)));
                }
            }
            filters.add(new Filter(parts[0], op, parts[2]));
        }
        return filters;
    }

    /** sort 仅已声明字段，单字段 field:asc|desc；缺省 created_at:desc。 */
    private String[] parseSort(JsonNode model, String raw) {
        if (raw == null || raw.isBlank()) return new String[] {"created_at", "true"};
        String[] parts = raw.split(":", 2);
        if (parts.length != 2 || !("asc".equals(parts[1]) || "desc".equals(parts[1]))
                || findField(model, parts[0]) == null) {
            throw BusinessException.badRequest(List.of(new Issue("/sort", "invalid", "sort must be declared field:asc|desc")));
        }
        return new String[] {parts[0], "desc".equals(parts[1]) ? "true" : "false"};
    }

    private static JsonNode findField(JsonNode model, String id) {
        for (JsonNode f : model.path("fields")) {
            if (id.equals(f.path("id").asText())) return f;
        }
        return null;
    }

    private static List<String> textList(JsonNode node) {
        List<String> values = new ArrayList<>();
        if (node == null || node.isMissingNode()) return values;
        if (node.isTextual()) {
            values.add(node.asText());
        } else if (node.isArray()) {
            for (JsonNode item : node) values.add(item.asText());
        }
        return values;
    }
}
