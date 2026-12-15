package dev.dimlu.core.flow.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;

import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.json.StructuralValidator.Issue;
import dev.dimlu.core.flow.infra.FlowDeclarationSchemaValidator;
import dev.dimlu.core.flow.port.ActiveReleaseFlowBundle;

/**
 * 流程声明读取（P4-SPEC-ORCHESTRATION §3.1/§5.2）：从 active release bundle 取
 * extensions["dimlu:flows"] 载荷 + flowHashes（bundle 内容字段，随签名冻结）。
 * structural 形状校验在此加载唯一签发文件；语义规则（flow.*）零复刻——TS 权威在冻结链已闭环，
 * 本服务只做部署前的形状兜底与按 id 查找。
 */
@Service
public class FlowDeclarationService {

    public static final String FLOWS_KEY = "dimlu:flows";

    private final ActiveReleaseFlowBundle bundles;
    private final FlowDeclarationSchemaValidator validator;

    public FlowDeclarationService(ActiveReleaseFlowBundle bundles, FlowDeclarationSchemaValidator validator) {
        this.bundles = bundles;
        this.validator = validator;
    }

    /** 声明读取结果：无 active release → empty；有 release 无流程声明 → 空载荷。 */
    public Optional<ActiveFlows> activeFlows(UUID appId) {
        ActiveReleaseFlowBundle.ReleaseBundle bundle = bundles.load(appId);
        if (bundle == null) return Optional.empty();
        JsonNode payload = bundle.document().path("extensions").path(FLOWS_KEY);
        List<JsonNode> flows = new ArrayList<>();
        if (payload.isObject() && payload.path("flows").isArray()) {
            payload.path("flows").forEach(flows::add);
        }
        List<Issue> issues = payload.isMissingNode() || payload.isNull()
                ? List.of() : validator.validateDeclaration(payload);
        if (!issues.isEmpty()) {
            throw BusinessException.validation(issues);
        }
        Map<String, String> hashes = new LinkedHashMap<>();
        bundle.flowHashes().forEach(hashes::put);
        return Optional.of(new ActiveFlows(bundle.releaseId(), bundle.document(), flows, hashes));
    }

    /** 按 flowId 查 active release 声明；不存在 → empty（调用方统一 404，§4.3）。 */
    public Optional<JsonNode> activeFlow(UUID appId, String flowId) {
        return activeFlows(appId).flatMap(active -> active.flows().stream()
                .filter(f -> flowId.equals(f.path("id").asText()))
                .findFirst());
    }

    /** active release 流程集（含冻结 bpmnHash 与完整 document——部署链翻译输入）。 */
    public record ActiveFlows(UUID releaseId, JsonNode document, List<JsonNode> flows,
                              Map<String, String> flowHashes) {}

    public record FlowDeclaration(String flowId, String title, JsonNode trigger, JsonNode steps) {
        public String triggerType() {
            return trigger.path("type").asText();
        }
    }

    /** JsonNode → 声明投影（形状已由 schema 校验）。 */
    public static FlowDeclaration toDeclaration(JsonNode flow) {
        return new FlowDeclaration(flow.path("id").asText(), flow.path("title").asText(),
                flow.path("trigger"), flow.path("steps"));
    }
}
