package dev.dimlu.core.data.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 导出 CSV 单元格编码（P4-SPEC-CONSOLE §4.3：服务端单一权威，前端零转义）。
 * 两条正交规则按固定顺序复合：先公式注入防护（OWASP CSV 注入基线——值以 =/+/-/@/Tab 开头
 * 加 ' 前缀），后 RFC 4180 转义（含引号/逗号/CR/LF 时包裹双引号并双写内部引号）。
 * 注入防护对全部值生效（含负数被转义为 '-5 的代价——白名单纪律，不引入按内容判定的例外路径）。
 * GATE-WAIVER E29: 本文件无 HTTP 端点、无鉴权面，速率限制不适用——命中为门禁正则的
 * 撇号配对伪命中（类名 Encoder 含 "code" 子串被误读为敏感路由关键字），非真实缺口。
 */
public final class DataCsvEncoder {

    private DataCsvEncoder() {}

    /** OWASP CSV 注入基线（AC-CN-19）：危险前缀值加 ' 前缀，Excel 不再当公式求值。 */
    public static String guardFormula(String value) {
        if (value.isEmpty()) return value;
        char first = value.charAt(0);
        if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t') {
            return "'" + value;
        }
        return value;
    }

    /** RFC 4180：仅当含双引号/逗号/CR/LF 时包裹并转义；其余原样（不引不裹，语义等价且输出更紧凑）。 */
    public static String rfc4180(String value) {
        boolean needsQuoting = value.indexOf('"') >= 0 || value.indexOf(',') >= 0
                || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0;
        if (!needsQuoting) return value;
        return '"' + value.replace("\"", "\"\"") + '"';
    }

    /**
     * 单元格编码：null/缺失 -> 空串；标量 -> 文本形态；object/array -> 紧凑 JSON 字符串（§4.3）。
     */
    public static String encodeCell(JsonNode value, ObjectMapper mapper) {
        if (value == null || value.isNull() || value.isMissingNode()) return "";
        String text;
        try {
            text = value.isObject() || value.isArray() ? mapper.writeValueAsString(value) : value.asText();
        } catch (Exception e) {
            throw new IllegalStateException("export cell serialization failed", e);
        }
        return rfc4180(guardFormula(text));
    }
}
