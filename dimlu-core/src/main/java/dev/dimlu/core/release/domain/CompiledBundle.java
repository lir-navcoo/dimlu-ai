package dev.dimlu.core.release.domain;

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** CompiledBundle（§6.4）：P1 ir 直通 ApplicationSchema，capabilities 恒为 []。
 *  C3（P4-SPEC-ORCHESTRATION §3.3）：flowHashes = {flowId: bpmnHash}（内容寻址，进 bundle 随签名）；
 *  无流程声明时为空 map——序列化时省略该字段，存量 bundle 逐字节可读可验签（§9 零 diff）。 */
public record CompiledBundle(
        int bundleVersion,
        String irFormat,
        JsonNode ir,
        String schemaHash,
        String compilerVersion,
        String diagnosticsDigest,
        JsonNode diagnostics,
        JsonNode capabilities,
        String signature,
        /** 签发 kid：信封元数据，不参与 canonical 内容，也不参与 bundle_key。 */
        @JsonProperty("key_id") String keyId,
        Map<String, String> flowHashes) {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 既有 10 参调用方兼容构造：无流程声明场景（flowHashes 恒空）。 */
    public CompiledBundle(int bundleVersion, String irFormat, JsonNode ir, String schemaHash,
                          String compilerVersion, String diagnosticsDigest, JsonNode diagnostics,
                          JsonNode capabilities, String signature, String keyId) {
        this(bundleVersion, irFormat, ir, schemaHash, compilerVersion, diagnosticsDigest,
                diagnostics, capabilities, signature, keyId, Map.of());
    }

    /** flowHashes 非空时产出 {flowId: hash} 对象节点；空时 null（调用方省略字段）。 */
    public JsonNode flowHashesNode() {
        if (flowHashes == null || flowHashes.isEmpty()) return null;
        ObjectNode node = MAPPER.createObjectNode();
        for (Map.Entry<String, String> entry : flowHashes.entrySet()) {
            node.put(entry.getKey(), entry.getValue());
        }
        return node;
    }
}
