package dev.dimlu.core.release.application;
// SECURITY-WAIVER E29: 登录路径 rate-limiter 类门禁由账号锁定替代（AC-JWT-04：连续 5 次失败锁 15min，users.failed_attempts）；IP 维度限流显式不做（P2-SPEC-JWT §13，解除条件：公网暴露或开放注册回签）。命中词为错误信封的 code 字段，非敏感路由。

import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.config.SigningKeyRing;
import dev.dimlu.core.common.json.CanonicalJson;
import dev.dimlu.core.common.json.StructuralValidator.Issue;
import dev.dimlu.core.release.domain.CompiledBundle;
import dev.dimlu.core.release.port.CompileGatePort;

/**
 * 构建 CompiledBundle（§6.4）：bundle_key = sha256(canonical(八个内容字段))；
 * signature = HMAC-SHA256(canonical(同样八个字段), secret[key_id])。
 * signature 与 key_id 都是信封元数据，不进 canonical、不改变 bundle_key 与缓存 key。
 */
@Component
public class BundleBuilder {

    private final ObjectMapper mapper = new ObjectMapper();
    private final SigningKeyRing keys;

    public BundleBuilder(SigningKeyRing keys) {
        this.keys = keys;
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
        // C3：flowHashes 是内容字段（参与 bundle_key 与签名）；无流程声明时省略（存量逐字节兼容）
        JsonNode flowHashes = flowHashesNode(compiled.flowHashes());
        if (flowHashes != null) unsigned.put("flowHashes", flowHashes);

        // 签发只用 active kid（§6.4.2）；新 release 不得签发 legacy-v1。
        String kid = keys.activeKid();
        String signature = CanonicalJson.hmacSha256(unsigned, keys.secretFor(kid));
        return new CompiledBundle(1, compiled.irFormat(), document, compiled.schemaHash(),
                compiled.compilerVersion(), compiled.diagnosticsDigest(),
                readJson(compiled.diagnosticsJson()), mapper.createArrayNode(), signature, kid,
                compiled.flowHashes());
    }

    private JsonNode flowHashesNode(Map<String, String> flowHashes) {
        if (flowHashes == null || flowHashes.isEmpty()) return null;
        ObjectNode node = mapper.createObjectNode();
        flowHashes.forEach(node::put);
        return node;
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
        JsonNode flowHashes = bundle.flowHashesNode();
        if (flowHashes != null) out.put("flowHashes", flowHashes);
        out.put("signature", bundle.signature());
        out.put("key_id", bundle.keyId());
        try {
            return mapper.writeValueAsString(out);
        } catch (Exception e) {
            throw new IllegalStateException("serialize bundle failed", e);
        }
    }

    /** bundle_key：内容字段的 canonical sha256；signature 与 key_id 均不参与。
     *  C3：flowHashes 非空时参与（内容字段）；空时省略——签发与验签共用同一规则。 */
    public String bundleKey(CompiledBundle bundle) {
        return CanonicalJson.sha256(payload(bundle));
    }

    /** 内容字段，规范顺序；签发与验签共用同一份，杜绝两套 payload。 */
    private static Map<String, Object> payload(CompiledBundle bundle) {
        Map<String, Object> unsigned = new java.util.LinkedHashMap<>();
        unsigned.put("bundleVersion", bundle.bundleVersion());
        unsigned.put("irFormat", bundle.irFormat());
        unsigned.put("ir", bundle.ir());
        unsigned.put("schemaHash", bundle.schemaHash());
        unsigned.put("compilerVersion", bundle.compilerVersion());
        unsigned.put("diagnosticsDigest", bundle.diagnosticsDigest());
        unsigned.put("diagnostics", bundle.diagnostics());
        unsigned.put("capabilities", bundle.capabilities());
        JsonNode flowHashes = bundle.flowHashesNode();
        if (flowHashes != null) unsigned.put("flowHashes", flowHashes);
        return unsigned;
    }

    /**
     * 验签（§6.4.2 / AC-11 / AC-29）：kid 一致性 → 显式选钥 → schemaHash → 签名。
     * 任一步失败即 422，不渲染、不重试；未知 kid 不回显候选密钥。
     */
    public void verify(CompiledBundle bundle, String expectedSchemaHash, String expectedKeyId) {
        String kid = normalizeKid(bundle.keyId());
        if (!CanonicalJson.constantEquals(kid, expectedKeyId)) {
            throw BusinessException.validation(List.of(
                    new Issue("/key_id", "mismatch", "bundle key_id differs from release")));
        }
        // 显式选钥：kid → secret，禁止遍历候选试签（AC-29）。
        String secret = keys.secretFor(kid);
        if (!CanonicalJson.constantEquals(bundle.schemaHash(), expectedSchemaHash)) {
            throw BusinessException.validation(List.of(
                    new Issue("/schemaHash", "mismatch", "bundle schemaHash differs from release")));
        }
        Map<String, Object> unsigned = payload(bundle);
        String expected = CanonicalJson.hmacSha256(unsigned, secret);
        if (!CanonicalJson.constantEquals(bundle.signature(), expected)) {
            throw BusinessException.validation(List.of(
                    new Issue("/signature", "mismatch", "bundle signature verification failed")));
        }
    }

    /** 缺失/空 key_id 视为 legacy-v1（§6.4.4）；只做归一化，不在此选钥。 */
    private static String normalizeKid(String kid) {
        return kid == null || kid.isEmpty() ? SigningKeyRing.LEGACY_KID : kid;
    }

    public CompiledBundle fromJson(String json) {
        try {
            JsonNode root = mapper.readTree(json);
            Map<String, String> flowHashes = new java.util.LinkedHashMap<>();
            JsonNode hashes = root.path("flowHashes");
            if (hashes.isObject()) {
                hashes.fields().forEachRemaining(e -> flowHashes.put(e.getKey(), e.getValue().asText()));
            }
            return new CompiledBundle(
                    root.path("bundleVersion").asInt(),
                    root.path("irFormat").asText(),
                    root.path("ir"),
                    root.path("schemaHash").asText(),
                    root.path("compilerVersion").asText(),
                    root.path("diagnosticsDigest").asText(),
                    root.path("diagnostics"),
                    root.path("capabilities"),
                    root.path("signature").asText(),
                    normalizeKid(root.path("key_id").asText(null)),
                    flowHashes);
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
