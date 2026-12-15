package dev.dimlu.core.flow.infra;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.config.DimluProperties;
import dev.dimlu.core.flow.port.FlowTranslatePort;

/**
 * node sidecar 流程翻译客户端（§6.2）：POST /internal/flows/translate。
 * fail-closed：不可达/超时/非 200/契约违约 → 503 COMPILE_GATE_UNAVAILABLE（激活/冻结链拒绝，
 * 不静默降级）；单次尝试无重试（§7.2 同源纪律）。响应契约：{ok, compilerVersion, diagnostics,
 * flows:[{flowId,bpmnXml,bpmnHash}]}；Java 不读任何 document hash 字段（P3 §5.2 红线不越界）。
 */
@Component
@ConditionalOnProperty(name = "dimlu.compile.mode", havingValue = "node")
public class FlowTranslateClient implements FlowTranslatePort {

    private static final Logger log = LoggerFactory.getLogger(FlowTranslateClient.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final HttpClient http;
    private final URI endpoint;
    private final Duration readTimeout;

    public FlowTranslateClient(DimluProperties props) {
        DimluProperties.Compile c = props.getCompile();
        String base = c.getCompilerUrl().trim();
        if (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        this.endpoint = URI.create(base + "/internal/flows/translate");
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(c.getConnectTimeoutMs()))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.readTimeout = Duration.ofMillis(c.getReadTimeoutMs());
    }

    @Override
    public FlowTranslation translate(JsonNode document) {
        ObjectNode body = MAPPER.createObjectNode();
        body.set("document", document);
        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .timeout(readTimeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(bytes(body)))
                .build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (java.net.http.HttpTimeoutException timeout) {
            throw unavailable("timeout after " + readTimeout.toMillis() + "ms");
        } catch (IOException io) {
            throw unavailable("connect/io failure: " + io.getClass().getSimpleName());
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw unavailable("interrupted");
        }
        if (response.statusCode() != 200) {
            throw unavailable("http status " + response.statusCode());
        }
        JsonNode parsed;
        try {
            parsed = MAPPER.readTree(response.body());
        } catch (IOException badBody) {
            throw unavailable("response body not parseable JSON");
        }
        if (!parsed.isObject() || !parsed.path("ok").isBoolean() || !parsed.path("diagnostics").isArray()
                || !parsed.path("flows").isArray()) {
            throw unavailable("response contract violation");
        }
        JsonNode diagnostics = parsed.path("diagnostics");
        List<TranslatedFlow> flows = new ArrayList<>();
        if (diagnostics.isEmpty()) {
            for (JsonNode flow : parsed.path("flows")) {
                String flowId = flow.path("flowId").asText(null);
                String bpmnXml = flow.path("bpmnXml").asText(null);
                String bpmnHash = flow.path("bpmnHash").asText(null);
                if (flowId == null || bpmnXml == null || bpmnHash == null) {
                    throw unavailable("response flow entry contract violation");
                }
                flows.add(new TranslatedFlow(flowId, bpmnXml, bpmnHash));
            }
        }
        return new FlowTranslation(diagnostics, flows);
    }

    private byte[] bytes(ObjectNode body) {
        try {
            return MAPPER.writeValueAsBytes(body);
        } catch (IOException e) {
            throw new IllegalStateException("serialize translate request failed", e);
        }
    }

    private BusinessException unavailable(String reason) {
        log.warn("FLOW_TRANSLATE_UNAVAILABLE endpoint={} reason={}", endpoint, reason);
        return BusinessException.compileGateUnavailable();
    }
}
