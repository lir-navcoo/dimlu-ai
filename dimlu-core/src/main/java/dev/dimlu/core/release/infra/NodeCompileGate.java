package dev.dimlu.core.release.infra;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.config.DimluProperties;
import dev.dimlu.core.common.json.CanonicalJson;
import dev.dimlu.core.common.json.StructuralValidator;
import dev.dimlu.core.flow.port.FlowTranslatePort;
import dev.dimlu.core.release.port.CompileGateContract;
import dev.dimlu.core.release.port.CompileGatePort;

/**
 * P3 node 编译门禁（P3-SPEC §6.2 契约 C4/C6、§7.2、AC-08）：
 * 序列 = Java structural 校验（与 P1 同一份 StructuralValidator）→ POST /internal/compile
 * → canonical/schemaHash/diagnosticsDigest 仍由 Java CanonicalJson 唯一实现（能力缝红线，§5.2：
 * node 响应不含任何 hash 字段，本实现也绝不读它）。
 * C3（P4-SPEC-ORCHESTRATION §6.2）：文档含 dimlu:flows 时追加 POST /internal/flows/translate
 * → flowHashes（bpmnHash 翻译产物哈希，翻译权威在 TS；无流程声明零调用零 diff）。
 * 降级 fail-closed：不可达/超时/非 200/响应契约违约/版本不在白名单 → 503 COMPILE_GATE_UNAVAILABLE，
 * 绝不静默降级 structural；无自动重试（§7.2）。
 */
@Component
@ConditionalOnProperty(name = "dimlu.compile.mode", havingValue = "node")
public class NodeCompileGate implements CompileGatePort {

    private static final Logger log = LoggerFactory.getLogger(NodeCompileGate.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** C3 翻译产物哈希键（bundle flowHashes 内容字段的来源）。 */
    public static final String FLOWS_EXTENSION_KEY = "dimlu:flows";

    private final StructuralValidator validator;
    private final HttpClient http;
    private final URI compileEndpoint;
    private final URI flowTranslateEndpoint;
    private final Duration readTimeout;
    private final ObjectProvider<FlowTranslatePort> flowTranslator;

    /** 测试兼容构造：不接流程翻译端口（无 dimlu:flows 文档的既有测试零改动）。 */
    public NodeCompileGate(StructuralValidator validator, DimluProperties props) {
        this(validator, props, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public NodeCompileGate(StructuralValidator validator, DimluProperties props,
                           ObjectProvider<FlowTranslatePort> flowTranslator) {
        this.validator = validator;
        this.flowTranslator = flowTranslator;
        DimluProperties.Compile c = props.getCompile();
        String base = c.getCompilerUrl().trim();
        if (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        this.compileEndpoint = URI.create(base + "/internal/compile");
        this.flowTranslateEndpoint = URI.create(base + "/internal/flows/translate");
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(c.getConnectTimeoutMs()))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.readTimeout = Duration.ofMillis(c.getReadTimeoutMs());
    }

    @Override
    public CompileResult compile(JsonNode document) {
        // 步骤 1：Java structural 校验（逐字节同一份，AC-01/§4：node 模式 = structural 全集 + 深度全集）
        List<StructuralValidator.Issue> issues = validator.validate(document);
        if (!issues.isEmpty()) throw BusinessException.validation(issues);

        // 步骤 2：POST /internal/compile（连接 1s / 读取 3s，无自动重试）
        JsonNode response = callCompile(compileEndpoint, document);

        JsonNode diagnostics = response.path("diagnostics");
        if (!diagnostics.isArray()) throw unavailable("response.diagnostics missing or not an array");

        // 200 + diagnostics 非空 → 422 VALIDATION_FAILED + issues 原样映射（§6.2；message 不二次加工）
        if (!diagnostics.isEmpty()) {
            List<StructuralValidator.Issue> mapped = new ArrayList<>();
            for (JsonNode d : diagnostics) {
                mapped.add(new StructuralValidator.Issue(
                        textOrEmpty(d.path("path")), textOrEmpty(d.path("code")), textOrEmpty(d.path("message"))));
            }
            throw BusinessException.validation(mapped);
        }

        // 200 + diagnostics=[] 但 ok!=true → 契约违约，fail-closed
        if (!response.path("ok").asBoolean(false)) {
            throw unavailable("response.ok=false with empty diagnostics violates §5.2 contract");
        }

        String irFormat = response.path("irFormat").isTextual() ? response.path("irFormat").textValue() : null;
        if (irFormat == null || irFormat.isBlank()) throw unavailable("response.irFormat missing or blank");

        String compilerVersion = response.path("compilerVersion").isTextual()
                ? response.path("compilerVersion").textValue() : null;
        // 版本锚定纪律（§12-4）：声明版本不在白名单 → 按 COMPILE_GATE_UNAVAILABLE 处理
        if (compilerVersion == null || !CompileGateContract.ALLOWED_COMPILER_VERSIONS.contains(compilerVersion)) {
            throw unavailable("response.compilerVersion not in whitelist");
        }

        // 步骤 2b（C3）：含流程声明时翻译 + bpmnHash（翻译权威在 TS，Java 只消费哈希值）；
        // 翻译诊断同样原样映射为 422（flow.* issue code 仍只有 TS 产地）。
        Map<String, String> flowHashes = new LinkedHashMap<>();
        if (document.has("extensions") && document.path("extensions").has(FLOWS_EXTENSION_KEY)) {
            FlowTranslatePort translator = flowTranslator == null ? null : flowTranslator.getIfAvailable();
            if (translator == null) throw unavailable("flow translator bean unavailable");
            FlowTranslatePort.FlowTranslation translation = translator.translate(document);
            if (!translation.diagnostics().isEmpty()) {
                List<StructuralValidator.Issue> mapped = new ArrayList<>();
                for (JsonNode d : translation.diagnostics()) {
                    mapped.add(new StructuralValidator.Issue(
                            textOrEmpty(d.path("path")), textOrEmpty(d.path("code")), textOrEmpty(d.path("message"))));
                }
                throw BusinessException.validation(mapped);
            }
            translation.flows().forEach(f -> flowHashes.put(f.flowId(), f.bpmnHash()));
        }

        // 步骤 3：canonical/hash 全部 Java 唯一实现（P1 §6.3 能力缝红线）
        String canonical = CanonicalJson.canonical(document);
        String schemaHash = CanonicalJson.sha256Hex(canonical);
        String diagnosticsJson = CanonicalJson.canonical(diagnostics);
        String diagnosticsDigest = CanonicalJson.sha256Hex(diagnosticsJson);

        return new CompileResult(irFormat, canonical, schemaHash, compilerVersion,
                diagnosticsDigest, List.of(), diagnosticsJson, flowHashes);
    }

    /** 编译调用：超时/连接失败/非 200 → 503 fail-closed（§6.2），单次尝试、无重试。 */
    private JsonNode callCompile(URI endpoint, JsonNode document) {
        ObjectNode body = MAPPER.createObjectNode();
        body.set("document", document);
        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .timeout(readTimeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(bodyBytes(body)))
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
            // 非 200（含 400/413/5xx）统一 fail-closed；message 固定文案，不透传 node 堆栈（§7.2）
            throw unavailable("http status " + response.statusCode());
        }
        try {
            JsonNode parsed = MAPPER.readTree(response.body());
            if (!parsed.isObject()) throw unavailable("response body is not a JSON object");
            return parsed;
        } catch (IOException badBody) {
            throw unavailable("response body not parseable JSON");
        }
    }

    private byte[] bodyBytes(ObjectNode body) {
        try {
            return MAPPER.writeValueAsBytes(body);
        } catch (IOException e) {
            throw new IllegalStateException("serialize compile request failed", e);
        }
    }

    /** 统一 fail-closed 出口：日志只记原因分类，不记文档内容（E16）；对外 503 固定文案。 */
    private BusinessException unavailable(String reason) {
        log.warn("COMPILE_GATE_UNAVAILABLE endpoint={} reason={}", compileEndpoint, reason);
        return BusinessException.compileGateUnavailable();
    }

    private static String textOrEmpty(JsonNode node) {
        return node.isTextual() ? node.textValue() : "";
    }
}
