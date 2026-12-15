package dev.dimlu.core.flow.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.flowable.common.engine.api.delegate.Expression;
import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.delegate.JavaDelegate;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;

import dev.dimlu.core.flow.config.FlowEngineConstants;

/**
 * 白名单 delegate：condition 门 + forEach items 解析（§4.2/§5.3/§6.3）。
 * 双模式（mode 内嵌 stepJson）：
 * 1. predicate —— 平台谓词求值器（白名单 7 操作符，禁 UEL §6.3）：求值结果写路由变量
 *    gate_&lt;stepId&gt;（"true"/"false"），排他网关 conditionExpression 只引用该变量作路由标记；
 * 2. forEachItems —— $path 解析 items（须为数组）并写入集合变量 items_&lt;stepId&gt;；
 *    这是平台路径解析权威的复用（与 predicate 同源）。长度 &gt;100 → run 失败指名（§15 F：
 *    显式失败不静默截断）。
 * 该 bean 是 5 个固定白名单 delegate 之一（闭合集合，§5.3——不新增 bean 即不扩注入面）。
 */
@Component("flowConditionDelegate")
@Scope("prototype")
public class FlowConditionDelegate implements JavaDelegate {

    private Expression stepJson;

    @Override
    public void execute(DelegateExecution execution) {
        FlowStepSupport.withinFlowContext(execution, () -> {
            JsonNode step = FlowStepSupport.readStepJson(stepJson);
            String mode = step.path("mode").asText();
            String stepId = step.path("step").path("id").asText();
            try {
                if ("forEachItems".equals(mode)) {
                    resolveItems(execution, step);
                } else {
                    evaluatePredicate(execution, step);
                }
            } catch (FlowStepSupport.FlowStepException e) {
                execution.setVariable(FlowStepSupport.VAR_LAST_ERROR, e.getMessage());
                throw e;
            } catch (Exception e) {
                throw FlowStepSupport.fail(execution,
                        "step " + stepId + " condition failed: " + e.getClass().getSimpleName());
            }
            return null;
        });
    }

    /** predicate：7 操作符求值；类型不可比/路径不可解析 → run 失败指名（§4.2）。 */
    private void evaluatePredicate(DelegateExecution execution, JsonNode step) {
        String stepId = step.path("step").path("id").asText();
        String op = step.path("step").path("op").asText();
        JsonNode left = FlowStepSupport.resolvePath(execution,
                step.path("step").path("left").path("$path").asText());
        JsonNode rightNode = step.path("step").path("right");
        JsonNode right = rightNode.isMissingNode() ? null
                : FlowStepSupport.resolveOperand(execution, rightNode);
        boolean outcome = switch (op) {
            case "exists" -> left != null && !left.isNull() && !left.isMissingNode();
            case "eq", "ne" -> {
                boolean eq = compareScalar(left, right, stepId, "eq/ne");
                yield "eq".equals(op) == eq;
            }
            case "gt", "lt", "gte", "lte" -> {
                int cmp = compareNumeric(left, right, stepId, op);
                yield switch (op) {
                    case "gt" -> cmp > 0;
                    case "lt" -> cmp < 0;
                    case "gte" -> cmp >= 0;
                    default -> cmp <= 0;
                };
            }
            default -> throw FlowStepSupport.fail(execution,
                    "step " + stepId + ": op 白名单外: " + op);
        };
        execution.setVariable("gate_" + stepId, outcome ? "true" : "false");
    }

    private static boolean compareScalar(JsonNode left, JsonNode right, String stepId, String ops) {
        if (left == null || right == null) return left == right
                || (left != null && left.isNull() && right.isNull());
        if (left.isTextual() && right.isTextual()) return left.asText().equals(right.asText());
        if (left.isBoolean() && right.isBoolean()) return left.asBoolean() == right.asBoolean();
        if (left.isNumber() && right.isNumber()) return left.decimalValue().compareTo(right.decimalValue()) == 0;
        throw new FlowStepSupport.FlowStepException("step " + stepId + ": " + ops + " 类型不可比");
    }

    private static int compareNumeric(JsonNode left, JsonNode right, String stepId, String op) {
        if (left == null || right == null || !left.isNumber() || !right.isNumber()) {
            throw new FlowStepSupport.FlowStepException("step " + stepId + ": " + op
                    + " 操作数必须是数字（路径解析值: "
                    + (left == null ? "null" : left.getNodeType()) + "）");
        }
        return left.decimalValue().compareTo(right.decimalValue());
    }

    /** forEachItems：items 须解析为数组；&gt;100 → run 失败指名步骤（不静默截断）。 */
    private void resolveItems(DelegateExecution execution, JsonNode step) {
        String stepId = step.path("step").path("id").asText();
        JsonNode itemsRef = step.path("step").path("items");
        JsonNode items = FlowStepSupport.resolvePath(execution, itemsRef.path("$path").asText());
        if (!items.isArray()) {
            throw FlowStepSupport.fail(execution,
                    "step " + stepId + ": forEach items 必须解析为数组（实际 "
                            + items.getNodeType() + "）");
        }
        if (items.size() > FlowEngineConstants.FOR_EACH_MAX_ITEMS) {
            throw FlowStepSupport.fail(execution,
                    "step " + stepId + ": forEach items 长度 " + items.size()
                            + " 超上限 " + FlowEngineConstants.FOR_EACH_MAX_ITEMS + "（run 失败，不截断）");
        }
        List<Object> list = new ArrayList<>(items.size());
        for (JsonNode item : items) {
            list.add(item.isValueNode() ? rawValue(item) : item);
        }
        execution.setVariable("items_" + stepId, list);
    }

    private static Object rawValue(JsonNode node) {
        if (node.isTextual()) return node.asText();
        if (node.isBoolean()) return node.asBoolean();
        if (node.isNumber()) return node.decimalValue();
        if (node.isNull()) return null;
        return JsonNodeFactory.instance.textNode(node.toString());
    }
}
