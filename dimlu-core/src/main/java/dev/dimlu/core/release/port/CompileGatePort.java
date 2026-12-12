package dev.dimlu.core.release.port;

import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;

import dev.dimlu.core.capability.domain.CapabilityDescriptor;

/**
 * 编译门禁端口（§6.2）：P1 = StructuralCompileGate；P3 切 NodeCompileGate，端点与前端零改动。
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
            String diagnosticsJson) {}
}
