package dev.dimlu.core.flow.engine;

import org.flowable.common.engine.api.delegate.Expression;
import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.delegate.JavaDelegate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.UUID;

import dev.dimlu.core.data.application.DataRowService;

/**
 * 白名单 delegate：updateRow 步骤（§4.2/§5.3）。经 DataRowService.updateByFlow
 * （无 If-Match CAS，版本照常递增——契约声明的已知竞态限制）；rowId 为 $path 引用。
 */
@Component("flowUpdateRowDelegate")
@Scope("prototype")
public class FlowUpdateRowDelegate implements JavaDelegate {

    private Expression stepJson;

    private final DataRowService rows;

    @Autowired
    public FlowUpdateRowDelegate(DataRowService rows) {
        this.rows = rows;
    }

    @Override
    public void execute(DelegateExecution execution) {
        FlowStepSupport.withinFlowContext(execution, () -> {
            JsonNode step = FlowStepSupport.readStepJson(stepJson).path("step");
            String stepId = step.path("id").asText();
            try {
                UUID appId = UUID.fromString(
                        String.valueOf(execution.getVariable(FlowStepSupport.VAR_APP_ID)));
                String modelId = step.path("modelId").asText();
                UUID rowId = FlowStepSupport.resolveRowId(execution, step.path("rowId"), stepId);
                ObjectNode data = FlowStepSupport.resolveDataFields(execution, step.path("data"), stepId);
                DataRowService.RowView updated = rows.updateByFlow(appId, modelId, rowId, data);
                ObjectNode result = FlowStepSupport.MAPPER.createObjectNode();
                result.put("rowId", updated.id().toString());
                result.put("version", updated.version());
                FlowStepSupport.setStepResult(execution, stepId, result);
            } catch (FlowStepSupport.FlowStepException e) {
                execution.setVariable(FlowStepSupport.VAR_LAST_ERROR, e.getMessage());
                throw e;
            } catch (dev.dimlu.core.common.api.BusinessException e) {
                throw FlowStepSupport.fail(execution,
                        "step " + stepId + " updateRow rejected: " + e.getMessage());
            } catch (Exception e) {
                throw FlowStepSupport.fail(execution,
                        "step " + stepId + " updateRow failed: " + e.getClass().getSimpleName());
            }
            return null;
        });
    }
}
