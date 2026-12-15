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
import dev.dimlu.core.data.domain.DataRow;

/**
 * 白名单 delegate：createRow 步骤（§4.2/§5.3）。经 DataRowService.create 同一条
 * 校验/版本/软删链（跳 HTTP 层）；data 字段支持字面量与 $path 引用（§3.2）。
 * 失败语义：校验失败 → run 失败（BusinessException 归一为 lastError + 引擎失败）。
 */
@Component("flowCreateRowDelegate")
@Scope("prototype")
public class FlowCreateRowDelegate implements JavaDelegate {

    private Expression stepJson;

    private final DataRowService rows;

    @Autowired
    public FlowCreateRowDelegate(DataRowService rows) {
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
                ObjectNode data = FlowStepSupport.resolveDataFields(execution, step.path("data"), stepId);
                DataRow created = rows.create(appId, modelId, data);
                ObjectNode result = FlowStepSupport.MAPPER.createObjectNode();
                result.put("rowId", created.id().toString());
                result.put("version", created.version());
                FlowStepSupport.setStepResult(execution, stepId, result);
            } catch (FlowStepSupport.FlowStepException e) {
                execution.setVariable(FlowStepSupport.VAR_LAST_ERROR, e.getMessage());
                throw e;
            } catch (dev.dimlu.core.common.api.BusinessException e) {
                throw FlowStepSupport.fail(execution,
                        "step " + stepId + " createRow rejected: " + e.getMessage());
            } catch (Exception e) {
                throw FlowStepSupport.fail(execution,
                        "step " + stepId + " createRow failed: " + e.getClass().getSimpleName());
            }
            return null;
        });
    }
}
