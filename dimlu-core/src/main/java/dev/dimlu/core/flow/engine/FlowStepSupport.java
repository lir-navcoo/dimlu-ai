package dev.dimlu.core.flow.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.UUID;

import org.flowable.engine.delegate.DelegateExecution;

import dev.dimlu.core.common.context.TenantContext;

/**
 * 步骤执行支撑（白名单 delegate 共用）：$path 机械解析（§3.2：不可解析 → run 失败指名，
 * fail-fast 不静默 null）、步骤结果变量 IO、lastError 记录、flow subject 注入。
 * 变量纪律（§5.5）：变量只存步骤结果摘要与有限行集；E16——凭据/外部响应全文不入变量。
 */
public final class FlowStepSupport {

    public static final ObjectMapper MAPPER = new ObjectMapper();

    public static final String VAR_APP_ID = "appId";
    public static final String VAR_FLOW_ID = "flowId";
    public static final String VAR_TRIGGER = "trigger";
    public static final String VAR_TRIGGER_TYPE = "triggerType";
    public static final String VAR_INITIATOR = "initiator";
    public static final String VAR_LAST_ERROR = "lastError";
    public static final String VAR_LOOP_ITEM = "loopItem";
    public static final String VAR_LOOP_INDEX = "loopCounter";

    private FlowStepSupport() {}

    /** run 失败异常：引擎将实例标记失败（deleteReason），变量 lastError 留存供 #30 回显。 */
    public static class FlowStepException extends RuntimeException {
        public FlowStepException(String message) { super(message); }
    }

    /** delegate 入口统一装配：flow subject（§5.4，无 userId）+ MDC，执行后清理。 */
    public static <T> T withinFlowContext(DelegateExecution execution, java.util.function.Supplier<T> body) {
        String tenantId = execution.getTenantId();
        String flowId = String.valueOf(execution.getVariable(VAR_FLOW_ID));
        String processInstanceId = execution.getProcessInstanceId();
        TenantContext.setForFlow(
                tenantId == null ? null : UUID.fromString(tenantId), flowId, processInstanceId, processInstanceId);
        org.slf4j.MDC.put("requestId", processInstanceId);
        try {
            return body.get();
        } finally {
            TenantContext.clear();
            org.slf4j.MDC.remove("requestId");
        }
    }

    private static UUID appIdOf(DelegateExecution execution) {
        Object appId = execution.getVariable(VAR_APP_ID);
        if (appId == null) throw new FlowStepException("missing process variable appId");
        return UUID.fromString(String.valueOf(appId));
    }

    public static JsonNode readStepJson(org.flowable.common.engine.api.delegate.Expression stepJson) {
        try {
            return MAPPER.readTree(String.valueOf(stepJson.getValue(null)));
        } catch (FlowStepException e) {
            throw e;
        } catch (Exception e) {
            throw new FlowStepException("stepJson unreadable");
        }
    }

    public static void setStepResult(DelegateExecution execution, String stepId, JsonNode result) {
        execution.setVariable("steps_" + stepId, result.toString());
    }

    public static JsonNode stepResult(DelegateExecution execution, String stepId) {
        Object raw = execution.getVariable("steps_" + stepId);
        if (raw == null) {
            throw new FlowStepException("path unresolvable: steps." + stepId + " (step result missing)");
        }
        try {
            return MAPPER.readTree(String.valueOf(raw));
        } catch (Exception e) {
            throw new FlowStepException("path unresolvable: steps." + stepId + " (unreadable result)");
        }
    }

    private static JsonNode triggerPayload(DelegateExecution execution) {
        Object raw = execution.getVariable(VAR_TRIGGER);
        try {
            return raw == null ? MAPPER.createObjectNode() : MAPPER.readTree(String.valueOf(raw));
        } catch (Exception e) {
            throw new FlowStepException("path unresolvable: $trigger (unreadable payload)");
        }
    }

    /**
     * $path 机械解析（§3.2）：根 = $trigger / $loop / steps.&lt;stepId&gt;；
     * 中间段 = 字段名或数字下标；叶子不可解析 → FlowStepException 指名路径。
     */
    public static JsonNode resolvePath(DelegateExecution execution, String path) {
        String[] segments = path.split("\\.");
        JsonNode current;
        String root = segments[0];
        int from = 1;
        if ("$trigger".equals(root)) {
            current = triggerPayload(execution);
        } else if ("$loop".equals(root)) {
            if (segments.length < 2) {
                throw new FlowStepException("path unresolvable: " + path + " ($loop needs .item/.index)");
            }
            if ("item".equals(segments[1])) {
                Object item = execution.getVariable(VAR_LOOP_ITEM);
                if (item == null) throw new FlowStepException("path unresolvable: " + path + " (outside forEach body)");
                current = MAPPER.valueToTree(item);
            } else if ("index".equals(segments[1])) {
                Object index = execution.getVariable(VAR_LOOP_INDEX);
                if (index == null) throw new FlowStepException("path unresolvable: " + path + " (outside forEach body)");
                current = MAPPER.valueToTree(index);
            } else {
                throw new FlowStepException("path unresolvable: " + path + " ($loop 根下只允许 item/index)");
            }
            from = 2;
        } else if ("steps".equals(root)) {
            if (segments.length < 2) {
                throw new FlowStepException("path unresolvable: " + path + " (steps needs a step id)");
            }
            current = stepResult(execution, segments[1]);
            from = 2;
        } else {
            throw new FlowStepException("path unresolvable: " + path + " (根必须是 $trigger/$loop/steps)");
        }
        for (int i = from; i < segments.length; i++) {
            String segment = segments[i];
            if (current == null || current.isMissingNode() || current.isNull()) {
                throw new FlowStepException("path unresolvable: " + path + " (segment '" + segment + "' of null)");
            }
            current = navigate(current, segment, path);
        }
        if (current == null || current.isMissingNode() || current.isNull()) {
            throw new FlowStepException("path unresolvable: " + path);
        }
        return current;
    }

    private static JsonNode navigate(JsonNode node, String segment, String path) {
        if (node.isArray()) {
            try {
                int index = Integer.parseInt(segment);
                return node.get(index);
            } catch (NumberFormatException e) {
                throw new FlowStepException("path unresolvable: " + path + " (segment '" + segment + "' on array)");
            }
        }
        if (node.isObject()) {
            return node.get(segment);
        }
        throw new FlowStepException("path unresolvable: " + path + " (segment '" + segment + "' on scalar)");
    }

    /** 字面量或 $path 引用归一（createRow/updateRow data 字段、condition right 操作数）。 */
    public static JsonNode resolveOperand(DelegateExecution execution, JsonNode operand) {
        if (operand != null && operand.isObject() && operand.has("$path") && operand.size() == 1) {
            return resolvePath(execution, operand.get("$path").asText());
        }
        return operand;
    }

    /** data 字段集解析：{field: literal|$path} → 全字面量 ObjectNode（DataRowService 校验链入口）。 */
    public static ObjectNode resolveDataFields(DelegateExecution execution, JsonNode data, String stepId) {
        if (data == null || !data.isObject()) {
            throw new FlowStepException("step " + stepId + ": data must be an object");
        }
        ObjectNode resolved = MAPPER.createObjectNode();
        data.fields().forEachRemaining(field -> resolved.set(
                field.getKey(), resolveOperand(execution, field.getValue())));
        return resolved;
    }

    /** 行 id 解析：updateRow/deleteRow 的 rowId 必须解析为 uuid 形状字符串。 */
    public static UUID resolveRowId(DelegateExecution execution, JsonNode rowId, String stepId) {
        JsonNode resolved = resolveOperand(execution, rowId);
        if (resolved == null || !resolved.isTextual()) {
            throw new FlowStepException("step " + stepId + ": rowId path must resolve to a uuid string");
        }
        try {
            return UUID.fromString(resolved.asText());
        } catch (IllegalArgumentException e) {
            throw new FlowStepException("step " + stepId + ": rowId path resolved to a non-uuid value");
        }
    }

    /** 失败留痕（§5.5：lastError 存流程变量，供 #30 回显），随后抛出走引擎失败语义。 */
    public static FlowStepException fail(DelegateExecution execution, String message) {
        execution.setVariable(VAR_LAST_ERROR, message);
        return new FlowStepException(message);
    }
}
