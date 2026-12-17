package dev.dimlu.core.data.application;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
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
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.api.ErrorCode;
import dev.dimlu.core.common.config.DataModeGuard;
import dev.dimlu.core.common.json.StructuralValidator.Issue;

/**
 * 外部 HTTP GET 执行器（P4-SPEC-DATA §2.4/§4.3/§8）：host 必须在 allowlist（默认空=全拒，SSRF），
 * 仅 GET、禁重定向到非白名单 host、3s 超时、响应体 ≤2MB；凭据值只作请求头，不入日志。
 */
@Component
public class HttpQueryExecutor {

    private static final Logger log = LoggerFactory.getLogger(HttpQueryExecutor.class);
    private static final Pattern PARAM = Pattern.compile(":([A-Za-z_][A-Za-z0-9_]*)");
    private static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;

    private final DataModeGuard modeGuard;
    private final ObjectMapper mapper = new ObjectMapper();

    public HttpQueryExecutor(DataModeGuard modeGuard) {
        this.modeGuard = modeGuard;
    }

    /** 返回响应中的 rows（数组或 {rows:[...]}）；host 不在白名单 -> 422 query.ssrf（不发包）。
     *  C5 双轨（§15.3）：凭据值由 ConnectionCredentialResolver 解析，以 Supplier 惰性传入
     *  （解析点与既有 env 读取点逐字节同位——allowlist 先行语义不变），只进请求头不入日志。 */
    public List<Map<String, Object>> execute(String endpoint, String pathTemplate, JsonNode input,
                                             java.util.function.Supplier<String> credential) {
        if (endpoint == null || endpoint.isBlank()) {
            throw DataModelResolver.issue("/endpoint", "query.template", "HTTP endpoint required");
        }
        URI base;
        try {
            base = URI.create(endpoint.trim());
        } catch (RuntimeException bad) {
            throw DataModelResolver.issue("/endpoint", "query.template", "HTTP endpoint invalid");
        }
        String host = base.getHost();
        if (!modeGuard.allowsHost(host)) {
            // 默认全拒：不发起请求、不回显 allowlist 内容（SSRF 防拓扑探测）
            throw DataModelResolver.issue("/connectionId", "query.ssrf", "HTTP host not in allowlist");
        }
        String path = bindPath(pathTemplate, input);
        URI target;
        try {
            target = base.resolve(path);
        } catch (RuntimeException bad) {
            throw DataModelResolver.issue("/pathTemplate", "query.template", "HTTP path invalid");
        }
        if (!modeGuard.allowsHost(target.getHost())) {
            throw DataModelResolver.issue("/pathTemplate", "query.ssrf", "redirect/host not in allowlist");
        }
        String credentialValue = credential.get();
        if (credentialValue == null || credentialValue.isBlank()) {
            // 防御分支：解析器已 fail-fast；此处为直接调用兜底（不回显值）
            throw DataModelResolver.issue("/credentialEnv", "connection.missing", "credential not resolvable");
        }
        HttpRequest.Builder req = HttpRequest.newBuilder(target)
                .timeout(Duration.ofSeconds(3))
                .GET();
        if (credentialValue.startsWith("Bearer ")) {
            // 值只进请求头，绝不入日志/DB/schema/bundle（§2.4/C4）
            req.header("Authorization", credentialValue.trim());
        } else {
            req.header("X-Api-Key", credentialValue.trim());
        }
        HttpClient client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(3))
                .build();
        try {
            HttpResponse<byte[]> response = client.send(req.build(), HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() == 413) {
                throw BusinessException.dataQueryInvalid(List.of(new Issue("/response", "query.limit",
                        "HTTP response exceeds 2MB")));
            }
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                // 只记状态码，不记 host/路径/响应体（E16 + SSRF 边界）
                log.warn("data_http_query_failed status={}", response.statusCode());
                throw new BusinessException(ErrorCode.STORAGE_UNSUPPORTED, "data source unavailable",
                        Map.of("issues", List.of(new Issue("/connectionId", "connection.missing",
                                "external data source unavailable"))));
            }
            byte[] body = response.body();
            if (body == null || body.length > MAX_RESPONSE_BYTES) {
                throw BusinessException.dataQueryInvalid(List.of(new Issue("/response", "query.limit",
                        "HTTP response exceeds 2MB")));
            }
            return toRows(mapper.readTree(body));
        } catch (BusinessException e) {
            throw e;
        } catch (java.io.IOException e) {
            log.warn("data_http_query_io_failed cause={}", e.getClass().getSimpleName());
            throw new BusinessException(ErrorCode.STORAGE_UNSUPPORTED, "data source unavailable",
                    Map.of("issues", List.of(new Issue("/connectionId", "connection.missing",
                            "external data source unavailable"))));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.STORAGE_UNSUPPORTED, "data source unavailable",
                    Map.of("issues", List.of(new Issue("/connectionId", "connection.missing",
                            "external data source query interrupted"))));
        }
    }

    /** pathTemplate 中的 :param 用 input 参数 URL 编码替换（值不进日志）。 */
    public static String bindPath(String pathTemplate, JsonNode input) {
        String path = pathTemplate == null ? "/" : pathTemplate;
        Matcher m = PARAM.matcher(path);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String name = m.group(1);
            JsonNode value = input == null ? null : input.get(name);
            String encoded = URLEncoder.encode(value == null || value.isNull() ? "" : value.asText(),
                    StandardCharsets.UTF_8);
            m.appendReplacement(out, Matcher.quoteReplacement(encoded));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** 响应形状：数组直接当 rows；对象取 rows 数组；其余 422。 */
    static List<Map<String, Object>> toRows(JsonNode body) {
        JsonNode rowsNode = body != null && body.isArray() ? body
                : body == null ? null : body.path("rows");
        if (rowsNode == null || !rowsNode.isArray()) {
            throw BusinessException.dataQueryInvalid(List.of(new Issue("/response", "query.template",
                    "HTTP response must be an array or {rows:[...]}")));
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (JsonNode row : rowsNode) {
            if (!row.isObject()) {
                throw BusinessException.dataQueryInvalid(List.of(new Issue("/response", "query.template",
                        "each row must be an object")));
            }
            Map<String, Object> item = new LinkedHashMap<>();
            final ObjectMapper rowMapper = new ObjectMapper();
            row.fields().forEachRemaining(e -> item.put(e.getKey(), rowMapper.convertValue(e.getValue(), Object.class)));
            rows.add(item);
        }
        return rows;
    }
}
