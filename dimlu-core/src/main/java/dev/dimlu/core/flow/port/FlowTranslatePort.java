package dev.dimlu.core.flow.port;

import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 流程声明翻译端口（P4-SPEC-ORCHESTRATION §5.2/§6.2）：实现 = FlowTranslateClient
 * （node sidecar /internal/flows/translate，compile.mode=node 装配）。
 * bpmnHash 是翻译产物内容寻址哈希——翻译权威在 TS（§6.1 三判据），Java 只消费哈希值做比对。
 */
public interface FlowTranslatePort {

    record TranslatedFlow(String flowId, String bpmnXml, String bpmnHash) {}

    /** 校验 + 确定性翻译：diagnostics 非空时不产出翻译（冻结链：校验不过不发布）。 */
    FlowTranslation translate(JsonNode document);

    record FlowTranslation(JsonNode diagnostics, List<TranslatedFlow> flows) {}
}
