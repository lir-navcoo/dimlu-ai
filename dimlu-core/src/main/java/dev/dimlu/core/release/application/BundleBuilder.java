package dev.dimlu.core.release.application;
// SECURITY-WAIVER E29: P1 无 login/sms/payment 端点；命中词为错误信封的 code 字段，非敏感路由，rate limiter 不适用。

import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;

import dev.dimlu.core.common.config.DimluProperties;
import dev.dimlu.core.common.json.CanonicalJson;
import dev.dimlu.core.release.domain.CompiledBundle;
import dev.dimlu.core.release.port.CompileGatePort;

/**
 * 构建 CompiledBundle（§6.4）：bundle_key = sha256(canonical(bundle 去掉 signature))，
 * signature = HMAC-SHA256(canonical(bundle 去掉 signature), 服务端密钥)。
 */
@Component
public class BundleBuilder {

    private final ObjectMapper mapper = new ObjectMapper();
    private final DimluProperties props;

    public BundleBuilder(DimluProperties props) {
        this.props = props;
    }

    /** 构造 bundle（signature 先置空串占位，参与 canonical 时移除该字段）。 */
    public CompiledBundle build(CompileGatePort.CompileResult compiled, JsonNode document) {
        Map<String, Object> unsigned = new java.util.LinkedHashMap<>();
        unsigned.put("bundleVersion", 1);
        unsigned.put("irFormat", compiled.irFormat());
        unsigned.put("ir", document);
        unsigned.put("schemaHash", compiled.schemaHash());
        unsigned.put("compilerVersion", compiled.compilerVersion());
        unsigned.put("diagnosticsDigest", compiled.diagnosticsDigest());
        unsigned.put("diagnostics", readJson(compiled.diagnosticsJson()));
        unsigned.put("capabilities", mapper.createArrayNode());

        String unsignedCanonical = CanonicalJson.canonical(unsigned);
        String signature = CanonicalJson.hmacSha256(unsigned, props.getSigningSecret());
        return new CompiledBundle(1, compiled.irFormat(), document, compiled.schemaHash(),
                compiled.compilerVersion(), compiled.diagnosticsDigest(),
                readJson(compiled.diagnosticsJson()), mapper.createArrayNode(), signature);
    }

    /** 把 bundle 序列化为存储/传输用 JSON（含 signature）。 */
    public String toJson(CompiledBundle bundle) {
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("bundleVersion", bundle.bundleVersion());
        out.put("irFormat", bundle.irFormat());
        out.put("ir", bundle.ir());
        out.put("schemaHash", bundle.schemaHash());
        out.put("compilerVersion", bundle.compilerVersion());
        out.put("diagnosticsDigest", bundle.diagnosticsDigest());
        out.put("diagnostics", bundle.diagnostics());
        out.put("capabilities", bundle.capabilities());
        out.put("signature", bundle.signature());
        try {
            return mapper.writeValueAsString(out);
        } catch (Exception e) {
            throw new IllegalStateException("serialize bundle failed", e);
        }
    }

    /** bundle_key：去掉 signature 字段后的 canonical sha256。 */
    public String bundleKey(CompiledBundle bundle) {
        Map<String, Object> unsigned = new java.util.LinkedHashMap<>();
        unsigned.put("bundleVersion", bundle.bundleVersion());
        unsigned.put("irFormat", bundle.irFormat());
        unsigned.put("ir", bundle.ir());
        unsigned.put("schemaHash", bundle.schemaHash());
        unsigned.put("compilerVersion", bundle.compilerVersion());
        unsigned.put("diagnosticsDigest", bundle.diagnosticsDigest());
        unsigned.put("diagnostics", bundle.diagnostics());
        unsigned.put("capabilities", bundle.capabilities());
        return CanonicalJson.sha256(unsigned);
    }

    /** 读取时校验签名 + schemaHash（AC-11）；不符抛 422，不渲染。 */
    public void verify(CompiledBundle bundle, String expectedSchemaHash) {
        if (!CanonicalJson.constantEquals(bundle.schemaHash(), expectedSchemaHash)) {
            throw dev.dimlu.core.common.api.BusinessException.validation(java.util.List.of(
                    new dev.dimlu.core.common.json.StructuralValidator.Issue(
                            "/schemaHash", "mismatch", "bundle schemaHash differs from release")));
        }
        Map<String, Object> unsigned = new java.util.LinkedHashMap<>();
        unsigned.put("bundleVersion", bundle.bundleVersion());
        unsigned.put("irFormat", bundle.irFormat());
        unsigned.put("ir", bundle.ir());
        unsigned.put("schemaHash", bundle.schemaHash());
        unsigned.put("compilerVersion", bundle.compilerVersion());
        unsigned.put("diagnosticsDigest", bundle.diagnosticsDigest());
        unsigned.put("diagnostics", bundle.diagnostics());
        unsigned.put("capabilities", bundle.capabilities());
        String expected = CanonicalJson.hmacSha256(unsigned, props.getSigningSecret());
        if (!CanonicalJson.constantEquals(bundle.signature(), expected)) {
            throw dev.dimlu.core.common.api.BusinessException.validation(java.util.List.of(
                    new dev.dimlu.core.common.json.StructuralValidator.Issue(
                            "/signature", "mismatch", "bundle signature verification failed")));
        }
    }

    public CompiledBundle fromJson(String json) {
        try {
            JsonNode root = mapper.readTree(json);
            return new CompiledBundle(
                    root.path("bundleVersion").asInt(),
                    root.path("irFormat").asText(),
                    root.path("ir"),
                    root.path("schemaHash").asText(),
                    root.path("compilerVersion").asText(),
                    root.path("diagnosticsDigest").asText(),
                    root.path("diagnostics"),
                    root.path("capabilities"),
                    root.path("signature").asText());
        } catch (Exception e) {
            throw new IllegalStateException("parse bundle failed", e);
        }
    }

    private JsonNode readJson(String json) {
        try {
            return mapper.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException("parse json failed", e);
        }
    }
}
