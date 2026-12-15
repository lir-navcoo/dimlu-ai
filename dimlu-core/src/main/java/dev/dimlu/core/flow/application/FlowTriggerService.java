package dev.dimlu.core.flow.application;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.common.json.StructuralValidator.Issue;
import dev.dimlu.core.flow.config.FlowEngineConstants;
import dev.dimlu.core.flow.engine.FlowStepSupport;
import dev.dimlu.core.flow.port.FlowEnginePort;
import dev.dimlu.core.flow.port.RowChangeTrigger;

/**
 * 触发器服务（P4-SPEC-ORCHESTRATION §4.1）：data.changed（本类实现 RowChangeTrigger——
 * 业务写事务内原子启动，businessKey = row:&lt;rowId&gt;:&lt;op&gt;:&lt;version&gt;）+ 手动/Webhook
 * 共用的启动入口（同语义：同步启动 202，执行异步；quota 封顶 §8.2）。
 * app 级未完成实例配额 500（代码常量，§15 H）：超限 data.changed 跳过启动并告警（业务写不受影响）；
 * manual/webhook 422 指名（触发前置不满足）。
 */
@Service
public class FlowTriggerService implements RowChangeTrigger {

    private static final Logger log = LoggerFactory.getLogger(FlowTriggerService.class);

    private final FlowDeclarationService declarations;
    private final FlowEnginePort engine;

    public FlowTriggerService(FlowDeclarationService declarations, @Lazy FlowEnginePort engine) {
        this.declarations = declarations;
        this.engine = engine;
    }

    /** data.changed（§4.1）：业务写事务内调用；模型/操作不匹配的流程零分支。 */
    @Override
    public void onRowChanged(UUID appId, String modelId, UUID rowId, String op, long version) {
        var active = declarations.activeFlows(appId).orElse(null);
        if (active == null) return;
        for (JsonNode flow : active.flows()) {
            JsonNode trigger = flow.path("trigger");
            if (!"data.changed".equals(trigger.path("type").asText())) continue;
            if (!modelId.equals(trigger.path("modelId").asText())) continue;
            boolean opMatches = false;
            for (JsonNode declared : trigger.path("ops")) {
                if (op.equals(declared.asText())) { opMatches = true; break; }
            }
            if (!opMatches) continue;
            String flowId = flow.path("id").asText();
            String businessKey = "row:" + rowId + ":" + op + ":" + version;
            ObjectNode triggerPayload = FlowStepSupport.MAPPER.createObjectNode();
            triggerPayload.put("modelId", modelId);
            triggerPayload.put("rowId", rowId.toString());
            triggerPayload.put("op", op);
            triggerPayload.put("version", version);
            try {
                startFlow(appId, flowId, businessKey, "data.changed", triggerPayload.toString(), null);
            } catch (BusinessException quotaExceeded) {
                log.warn("flow_data_changed_skipped_quota tenantId={} appId={} flowId={} businessKey={}",
                        TenantContext.tenantIdOrNull(), appId, flowId, businessKey);
            }
        }
    }

    /**
     * 共用启动入口（manual #28 / webhook #34 / data.changed）：变量按 §5.4/§5.5 注入——
     * appId/flowId/triggerType/trigger（JSON 变量）；initiator 仅 manual（#30 回显）。
     * tenantId 显式传入（#34 无会话入站面无 TenantContext，单点纪律：engine.start 内部强制携带）。
     * quota 超限抛 422（BusinessException，issue code quota.exceeded——错误码零新增，E15）。
     */
    public String startFlow(UUID tenantId, UUID appId, String flowId, String businessKey,
                            String triggerType, String triggerJson, String initiator) {
        long running = engine.unfinishedCount(tenantId, appId);
        if (running >= FlowEngineConstants.APP_RUNNING_INSTANCE_QUOTA) {
            throw BusinessException.validation(List.of(new Issue("/flowId", "quota.exceeded",
                    "app running flow instances reached quota " + FlowEngineConstants.APP_RUNNING_INSTANCE_QUOTA)));
        }
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put(FlowStepSupport.VAR_APP_ID, appId.toString());
        variables.put(FlowStepSupport.VAR_FLOW_ID, flowId);
        variables.put(FlowStepSupport.VAR_TRIGGER_TYPE, triggerType);
        variables.put(FlowStepSupport.VAR_TRIGGER, triggerJson);
        if (initiator != null) {
            variables.put(FlowStepSupport.VAR_INITIATOR, initiator);
        }
        variables.put("startedAt", Instant.now().toString());
        String processInstanceId = engine.start(tenantId, flowId, businessKey, variables);
        log.info("flow_started tenantId={} appId={} flowId={} runId={} triggerType={} businessKey={}",
                tenantId, appId, flowId, processInstanceId, triggerType,
                businessKey == null ? "" : businessKey);
        return processInstanceId;
    }

    /** 用户态便捷入口（#28 / data.changed：TenantContext 已注入）。 */
    public String startFlow(UUID appId, String flowId, String businessKey, String triggerType,
                            String triggerJson, String initiator) {
        return startFlow(TenantContext.tenantId(), appId, flowId, businessKey, triggerType,
                triggerJson, initiator);
    }

    /** active release 中触发器类型核对（#28：type≠manual → 422；#34：非 webhook → 404）。 */
    public JsonNode activeFlowOr404(UUID appId, String flowId, String expectedTriggerType) {
        JsonNode flow = declarations.activeFlow(appId, flowId).orElseThrow(BusinessException::notFound);
        String type = flow.path("trigger").path("type").asText();
        if (!expectedTriggerType.equals(type)) {
            throw BusinessException.validation(List.of(new Issue("/flowId", "trigger.type.invalid",
                    "flow trigger type is " + type + ", expected " + expectedTriggerType)));
        }
        return flow;
    }
}
