package dev.dimlu.core.flow.engine;

import org.flowable.common.engine.api.delegate.Expression;
import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.delegate.JavaDelegate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.UUID;

import dev.dimlu.core.data.application.DataQueryService;
import dev.dimlu.core.flow.config.FlowEngineConstants;

/**
 * 白名单 delegate：query 步骤（P4-SPEC-ORCHESTRATION §4.2/§5.3）。
 * 复用 DataQueryService（#27 三执行器：注入防护/allowlist/超时/1000 行截断逐字复用，零新执行语义）。
 * 变量纪律（§5.5/E16）：model 类查询保留前 {@value FlowEngineConstants#QUERY_VARIABLE_MAX_ROWS} 行
 * 供 $path 引用；sql/http 类查询只存 {rowCount,truncated} 摘要——外部响应全文不入变量。
 */
@Component("flowQueryDelegate")
@Scope("prototype")
public class FlowQueryDelegate implements JavaDelegate {

    private Expression stepJson;

    private final DataQueryService queries;

    @Autowired
    public FlowQueryDelegate(DataQueryService queries) {
        this.queries = queries;
    }

    @Override
    public void execute(DelegateExecution execution) {
        FlowStepSupport.withinFlowContext(execution, () -> {
            JsonNode step = FlowStepSupport.readStepJson(stepJson).path("step");
            String stepId = step.path("id").asText();
            try {
                executeStep(execution, step, stepId);
            } catch (FlowStepSupport.FlowStepException e) {
                execution.setVariable(FlowStepSupport.VAR_LAST_ERROR, e.getMessage());
                throw e;
            } catch (Exception e) {
                throw FlowStepSupport.fail(execution,
                        "step " + stepId + " query failed: " + e.getClass().getSimpleName());
            }
            return null;
        });
    }

    private void executeStep(DelegateExecution execution, JsonNode step, String stepId) {
        UUID appId = UUID.fromString(
                String.valueOf(execution.getVariable(FlowStepSupport.VAR_APP_ID)));
        String transportId = step.path("transportId").asText();
        JsonNode input = step.path("input");
        DataQueryService.QueryResult result = queries.query(appId, transportId, input);

        ObjectNode summary = FlowStepSupport.MAPPER.createObjectNode();
        summary.put("rowCount", result.rows() == null ? 0 : result.rows().size());
        summary.put("truncated", result.truncated());
        if ("model".equals(result.source()) && result.rows() != null
                && !result.rows().isEmpty()) {
            ArrayNode rows = summary.putArray("rows");
            int kept = 0;
            for (Object row : result.rows()) {
                if (kept >= FlowEngineConstants.QUERY_VARIABLE_MAX_ROWS) break;
                rows.add(FlowStepSupport.MAPPER.valueToTree(row));
                kept++;
            }
        }
        FlowStepSupport.setStepResult(execution, stepId, summary);
    }
}
