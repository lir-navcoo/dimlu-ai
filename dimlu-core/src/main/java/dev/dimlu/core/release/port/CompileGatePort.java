package dev.dimlu.core.release.port;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;

import dev.dimlu.core.capability.domain.CapabilityDescriptor;

/**
 * 编译门禁端口（§6.2）：P1 = StructuralCompileGate；P3 切 NodeCompileGate，端点与前端零改动。
 * C3（P4-SPEC-ORCHESTRATION §3.3/§6.2）：flowHashes = 翻译产物 bpmnHash（flowId→sha256，
 * 内容寻址随 bundle 签名冻结）；无流程声明时为空 map（bundle 不含该字段，存量零 diff）。
 */
public interface CompileGatePort {

    CompileResult compile(JsonNode document);

    record CompileResult(
            String irFormat,
            String irJson,              // P1: canonical(document) 的 JSON 文本
            String schemaHash,
            String compilerVersion,
            String diagnosticsDigest,
            List<CapabilityDescriptor> capabilities,
            String diagnosticsJson,
            Map<String, String> flowHashes) {

        /** 既有 7 参调用方兼容构造：无流程声明场景（flowHashes 恒空）。 */
        public CompileResult(String irFormat, String irJson, String schemaHash, String compilerVersion,
                             String diagnosticsDigest, List<CapabilityDescriptor> capabilities,
                             String diagnosticsJson) {
            this(irFormat, irJson, schemaHash, compilerVersion, diagnosticsDigest,
                    capabilities, diagnosticsJson, Map.of());
        }
    }
}
