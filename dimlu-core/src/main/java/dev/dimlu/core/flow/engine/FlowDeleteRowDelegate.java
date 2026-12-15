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
 * 白名单 delegate：deleteRow 步骤（§4.2/§5.3）。软删；重复删第二次 = run 失败不静默吞
 * （BusinessException 404 → lastError + 引擎失败语义）。
 */
@Component("flowDeleteRowDelegate")
@Scope("prototype")
public class FlowDeleteRowDelegate implements JavaDelegate {

    private Expression stepJson;

    private final DataRowService rows;

    @Autowired
    public FlowDeleteRowDelegate(DataRowService rows) {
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
                UUID deleted = rows.delete(appId, modelId, rowId);
                ObjectNode result = FlowStepSupport.MAPPER.createObjectNode();
                result.put("rowId", deleted.toString());
                FlowStepSupport.setStepResult(execution, stepId, result);
            } catch (FlowStepSupport.FlowStepException e) {
                execution.setVariable(FlowStepSupport.VAR_LAST_ERROR, e.getMessage());
                throw e;
            } catch (dev.dimlu.core.common.api.BusinessException e) {
                throw FlowStepSupport.fail(execution,
                        "step " + stepId + " deleteRow rejected: " + e.getMessage());
            } catch (Exception e) {
                throw FlowStepSupport.fail(execution,
                        "step " + stepId + " deleteRow failed: " + e.getClass().getSimpleName());
            }
            return null;
        });
    }
}
