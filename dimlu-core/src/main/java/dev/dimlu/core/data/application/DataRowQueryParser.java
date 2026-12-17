package dev.dimlu.core.data.application;

import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;

import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.json.StructuralValidator.Issue;
import dev.dimlu.core.data.port.DataRowRepository.Filter;

/**
 * #23 filter/sort 白名单解析（P4-SPEC-DATA §4.2 语义细则）：唯一实现路径，由 #23 行列表、
 * #27 行查询与 #43 导出共用（P4-SPEC-CONSOLE §4.3「同一 parseFilters 路径」逐字复用纪律）。
 * field 必须是 active release 模型已声明字段；操作符按字段 type 限定；非法组合显式 400（不静默忽略）。
 */
final class DataRowQueryParser {

    private DataRowQueryParser() {}

    /**
     * sort 解析结果：field 已白名单校验；numeric = 按字段声明 type 权威分派（P4-SPEC-DATA §4.2
     * 活规格澄清 2026-12-17：number/integer 走 ::numeric cast，jsonb->> 纯文本序是缺陷语义）；
     * 缺省 created_at:desc（与 #23 缺省一致）。
     */
    record Sort(String field, boolean desc, boolean numeric) {}

    /** field:eq|contains|gt:值，多条件 AND；contains 仅 string、gt 仅 number/integer 字段。 */
    static List<Filter> parseFilters(JsonNode model, List<String> raw) {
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
    static Sort parseSort(JsonNode model, String raw) {
        if (raw == null || raw.isBlank()) return new Sort("created_at", true, false);
        String[] parts = raw.split(":", 2);
        if (parts.length != 2 || !("asc".equals(parts[1]) || "desc".equals(parts[1]))) {
            throw BusinessException.badRequest(List.of(new Issue("/sort", "invalid", "sort must be declared field:asc|desc")));
        }
        JsonNode field = findField(model, parts[0]);
        if (field == null) {
            throw BusinessException.badRequest(List.of(new Issue("/sort", "invalid", "sort must be declared field:asc|desc")));
        }
        // 类型权威分派（不做类型嗅探）：number/integer 数值序；string/boolean 维持文本序
        boolean numeric = "number".equals(field.path("type").asText())
                || "integer".equals(field.path("type").asText());
        return new Sort(parts[0], "desc".equals(parts[1]), numeric);
    }

    static JsonNode findField(JsonNode model, String id) {
        for (JsonNode f : model.path("fields")) {
            if (id.equals(f.path("id").asText())) return f;
        }
        return null;
    }
}
