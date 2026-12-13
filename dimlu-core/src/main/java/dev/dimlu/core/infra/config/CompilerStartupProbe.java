package dev.dimlu.core.infra.config;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.common.config.DimluProperties;
import dev.dimlu.core.release.port.CompileGateContract;

/**
 * 编译服务启动探测（P3-SPEC §6.1 / AC-03，对齐 RustFS 探测纪律 §7.2 P1）：
 * 仅 compile.mode=node 时装配；探测 GET /internal/compile/health（连接 1s/读取 3s，重试 3 次），
 * 失败即启动退出，日志 COMPILER_PROBE {"ok":false,"expected":"...","actual":"..."}。
 * mode=structural 不探测（Bean 不装配）。
 */
@Component
@ConditionalOnProperty(name = "dimlu.compile.mode", havingValue = "node")
public class CompilerStartupProbe implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(CompilerStartupProbe.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_ATTEMPTS = 3;
    private static final int BODY_SNIPPET = 200;

    static final String EXPECTED_HEALTH =
            "{\"status\":\"ok\",\"compilerVersion\":\"" + CompileGateContract.NODE_COMPILER_VERSION + "\"}";

    private final HttpClient http;
    private final URI healthEndpoint;
    private final Duration readTimeout;

    public CompilerStartupProbe(DimluProperties props) {
        DimluProperties.Compile c = props.getCompile();
        String base = c.getCompilerUrl().trim();
        if (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        this.healthEndpoint = URI.create(base + "/internal/compile/health");
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(c.getConnectTimeoutMs()))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.readTimeout = Duration.ofMillis(c.getReadTimeoutMs());
    }

    @Override
    public void run(ApplicationArguments args) {
        String actual = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            actual = attemptProbe();
            if (actual == null) {
                log.info("COMPILER_PROBE {{\"ok\":true,\"endpoint\":\"{}\",\"attempt\":{}}}",
                        healthEndpoint, attempt);
                return;
            }
            log.warn("COMPILER_PROBE attempt {}/{} failed: {}", attempt, MAX_ATTEMPTS, actual);
        }
        // 三次全败：先输出契约规定的探测日志，再以异常终止启动（对齐 RUSTFS_PROBE fail-fast）。
        String verdict;
        try {
            verdict = MAPPER.writeValueAsString(java.util.Map.of(
                    "ok", false, "expected", EXPECTED_HEALTH, "actual", actual));
        } catch (IOException never) {
            verdict = "{\"ok\":false}";
        }
        log.error("COMPILER_PROBE {}", verdict);
        throw new IllegalStateException("COMPILER_PROBE " + verdict);
    }

    /** 单次探测；返回 null 表示通过，返回字符串为失败原因（actual）。 */
    private String attemptProbe() {
        HttpRequest request = HttpRequest.newBuilder(healthEndpoint)
                .timeout(readTimeout)
                .GET()
                .build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (java.net.http.HttpTimeoutException timeout) {
            return "read timeout after " + readTimeout.toMillis() + "ms";
        } catch (IOException io) {
            return "connect/io failure: " + io.getClass().getSimpleName();
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            return "interrupted";
        }
        if (response.statusCode() != 200) {
            return "http status " + response.statusCode();
        }
        try {
            JsonNode body = MAPPER.readTree(response.body());
            boolean ok = body.path("status").asText("").equals("ok")
                    && CompileGateContract.NODE_COMPILER_VERSION.equals(body.path("compilerVersion").asText(""));
            if (!ok) {
                return "http status 200 body=" + snippet(response.body());
            }
            return null;
        } catch (IOException badBody) {
            return "body not parseable JSON: " + snippet(response.body());
        }
    }

    private static String snippet(String body) {
        String flat = body == null ? "" : body.replaceAll("\\s+", " ").trim();
        return flat.length() <= BODY_SNIPPET ? flat : flat.substring(0, BODY_SNIPPET) + "...";
    }
}
