package dev.dimlu.core.data.application;

import java.net.URI;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.statement.select.Select;

import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.config.DataModeGuard;
import dev.dimlu.core.common.json.StructuralValidator.Issue;

/**
 * 外部 Postgres 只读查询执行器（P4-SPEC-DATA §2.4/§4.3/§8）：只接受单条 SELECT 模板，
 * :param 占位绑定（PreparedStatement）、禁 ${}/多语句/DDL/DML（parser + 关键字双闸），
 * 凭据值由 ConnectionCredentialResolver 双轨解析后传入（env/加密列，§15.3；值永不入日志），
 * 查询 3s 超时 + 最多 1001 行（1000 上限 + 截断标记，Service 层裁断）。
 */
@Component
public class SqlTemplateExecutor {

    private static final Logger log = LoggerFactory.getLogger(SqlTemplateExecutor.class);
    private static final Pattern PARAM = Pattern.compile(":([A-Za-z_][A-Za-z0-9_]*)");
    private static final Pattern FORBIDDEN = Pattern.compile(
            "(?i)\\b(insert|update|delete|drop|alter|create|truncate|grant|revoke|copy|call|execute|merge)\\b");
    private static final int MAX_ROWS = 1001;

    public SqlTemplateExecutor() {
        DriverManager.setLoginTimeout(3); // 外部 DB 连接预算 3s（§4.3）
    }

    /** 返回最多 1001 行（调用方按 1000 截断）；模板非法 422，不可达 503（AC-DA-06/08）。
     *  C5 双轨（§15.3）：凭据值由 ConnectionCredentialResolver 解析（env/加密列），以 Supplier
     *  惰性传入（解析点与既有 env 读取点逐字节同位——allowlist/模板校验先行语义不变），
     *  值只进 JDBC 连接参数，绝不入日志（connectionRef 只指名连接，E16）。 */
    public List<Map<String, Object>> execute(String template, JsonNode input,
                                             java.util.function.Supplier<String> credential,
                                             String endpoint, String connectionRef) {
        String sql = validateTemplate(template);
        StringBuilder bound = new StringBuilder();
        List<String> names = new ArrayList<>();
        replacePlaceholders(sql, bound, names);
        JsonNode params = input == null ? null : input.path("params");
        if (params == null || !params.isObject()) params = input; // 兼容 input 直接给参数（#27 input:{...}）
        String credentials = credential.get();
        if (credentials == null || credentials.isBlank()) {
            // 防御分支：解析器已 fail-fast；此处为直接调用兜底（不回显值）
            throw DataModelResolver.issue("/credentialEnv", "connection.missing",
                    "credential not resolvable for connection: " + connectionRef);
        }
        String url = jdbcUrl(credentials, endpoint);
        try (java.sql.Connection conn = DriverManager.getConnection(url);
             PreparedStatement ps = conn.prepareStatement(bound.toString())) {
            ps.setQueryTimeout(3); // 外部 DB 3s（§4.3 逐层递减）
            ps.setMaxRows(MAX_ROWS);
            for (int i = 0; i < names.size(); i++) {
                JsonNode value = params.get(names.get(i));
                ps.setObject(i + 1, toSqlValue(value));
            }
            try (ResultSet rs = ps.executeQuery()) {
                return readRows(rs);
            }
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            // 只记异常类型与连接引用名，不记 URL/凭据/SQL 值（E16）
            log.warn("data_sql_query_failed connection={} cause={}", connectionRef,
                    e.getClass().getSimpleName());
            throw new BusinessException(dev.dimlu.core.common.api.ErrorCode.STORAGE_UNSUPPORTED,
                    "data source unavailable", Map.of("issues", List.of(
                            new Issue("/connectionId", "connection.missing", "external data source unavailable"))));
        }
    }

    /** 校验：禁 ${}、禁多语句、parser 仅 SELECT、关键字黑名单；返回规范化 SQL（无尾分号）。 */
    public static String validateTemplate(String template) {
        if (template == null || template.isBlank()) {
            throw issue("/template", "query.template", "SQL template required");
        }
        if (template.contains("${")) {
            throw issue("/template", "query.template", "template interpolation not allowed");
        }
        String sql = template.trim();
        while (sql.endsWith(";")) sql = sql.substring(0, sql.length() - 1).trim();
        if (sql.contains(";")) {
            throw issue("/template", "query.template", "multiple statements not allowed");
        }
        if (FORBIDDEN.matcher(sql).find()) {
            throw issue("/template", "query.template", "DDL/DML not allowed");
        }
        try {
            if (!(CCJSqlParserUtil.parse(sql) instanceof Select)) {
                throw issue("/template", "query.template", "only SELECT is allowed");
            }
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw issue("/template", "query.template", "SQL template parse failed");
        }
        return sql;
    }

    /** :name -> ?（跳过单引号字符串字面量），收集参数名（顺序即绑定顺序）。 */
    private static void replacePlaceholders(String sql, StringBuilder out, List<String> names) {
        boolean quoted = false;
        int i = 0;
        while (i < sql.length()) {
            char c = sql.charAt(i);
            if (c == '\'') {
                quoted = !quoted;
                out.append(c);
                i++;
                continue;
            }
            if (!quoted && c == ':') {
                Matcher m = PARAM.matcher(sql.substring(i));
                if (m.find() && m.start() == 0) {
                    out.append('?');
                    names.add(m.group(1));
                    i += m.group(0).length();
                    continue;
                }
            }
            out.append(c);
            i++;
        }
    }

    private static Object toSqlValue(JsonNode value) {
        if (value == null || value.isNull() || value.isMissingNode()) return null;
        if (value.isNumber()) return value.numberValue();
        if (value.isBoolean()) return value.booleanValue();
        return value.asText();
    }

    private static List<Map<String, Object>> readRows(ResultSet rs) throws java.sql.SQLException {
        List<Map<String, Object>> rows = new ArrayList<>();
        ResultSetMetaData meta = rs.getMetaData();
        while (rs.next() && rows.size() < MAX_ROWS) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (int col = 1; col <= meta.getColumnCount(); col++) {
                Object value = rs.getObject(col);
                row.put(meta.getColumnLabel(col), value instanceof java.sql.Timestamp ts
                        ? ts.toInstant().toString() : value);
            }
            rows.add(row);
        }
        return rows;
    }

    /** JDBC 环境变量优先（标准 JDBC URL）；libpq 串按 user/password/host/port/dbname 转换为 JDBC。 */
    static String jdbcUrl(String credentials, String endpoint) {
        String value = credentials.trim();
        if (value.startsWith("jdbc:postgresql:")) return value;
        if (value.startsWith("postgresql://") || value.startsWith("postgres://")) {
            try {
                URI u = URI.create(value);
                String port = u.getPort() > 0 ? ":" + u.getPort() : ":5432";
                String path = u.getPath() == null || u.getPath().isEmpty() ? "/dimlu" : u.getPath();
                String url = "jdbc:postgresql://" + u.getHost() + port + path;
                String info = u.getUserInfo();
                if (info != null) {
                    String[] parts = info.split(":", 2);
                    url += "?user=" + java.net.URLEncoder.encode(parts[0], java.nio.charset.StandardCharsets.UTF_8);
                    if (parts.length == 2) {
                        url += "&password=" + java.net.URLEncoder.encode(parts[1], java.nio.charset.StandardCharsets.UTF_8);
                    }
                }
                return url;
            } catch (RuntimeException bad) {
                throw issue("/credentialEnv", "query.template", "credential env value is not a valid libpq URL");
            }
        }
        // 声明 endpoint 可作 JDBC URL 兜底（凭据值由 env 提供；格式错误在连接时 503，不生成默认值）
        return endpoint;
    }

    private static BusinessException issue(String path, String code, String message) {
        return BusinessException.dataQueryInvalid(List.of(new Issue(path, code, message)));
    }
}
