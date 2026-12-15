package dev.dimlu.core.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;

import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.flow.application.FlowDeclarationService;
import dev.dimlu.core.flow.application.FlowTriggerService;
import dev.dimlu.core.flow.infra.FlowDeclarationSchemaValidator;
import dev.dimlu.core.flow.port.FlowEnginePort;

/**
 * 触发器契约（P4-SPEC-ORCHESTRATION §4.1）：data.changed 模型/操作过滤、businessKey 形状、
 * 变量注入（§5.4/§5.5）、app 配额（data.changed 跳过+告警；manual 422）、触发器类型核对。
 */
class FlowTriggerServiceTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID APP = UUID.randomUUID();
    private static final UUID ROW = UUID.randomUUID();

    private FlowFakes.FakeEngine engine;
    private FlowFakes.FakeBundles bundles;
    private FlowTriggerService triggers;

    @BeforeEach
    void setUp() {
        engine = new FlowFakes.FakeEngine();
        bundles = new FlowFakes.FakeBundles();
        bundles.document = document("""
                {"schemaVersion":"0.1.0","extensions":{"dimlu:flows":{"schemaVersion":"0.1.0","flows":[
                  {"id":"followup","title":"跟进","trigger":{"type":"data.changed","modelId":"orders","ops":["create","update"]},"steps":[]},
                  {"id":"nightly","title":"夜间","trigger":{"type":"scheduled","intervalMinutes":15},"steps":[]},
                  {"id":"inbound","title":"入站","trigger":{"type":"webhook"},"steps":[]}]}}}""");
        var declarations = new FlowDeclarationService(bundles, new FlowDeclarationSchemaValidator());
        triggers = new FlowTriggerService(declarations, engine);
        TenantContext.set(TENANT, UUID.randomUUID(), "req-trigger");
    }

    private static JsonNode document(String json) {
        return FlowFakes.document(json);
    }

    @Test
    void dataChangedStartsMatchingFlowAtomicallyInBusinessWrite() {
        triggers.onRowChanged(APP, "orders", ROW, "create", 3);
        assertThat(engine.startedInstances).hasSize(1);
        Map.Entry<String, String> started = engine.startedInstances.entrySet().iterator().next();
        assertThat(started.getValue()).isEqualTo("followup|row:" + ROW + ":create:3");
        Map<String, Object> vars = engine.startedVariables.get(0);
        assertThat(vars.get("appId")).isEqualTo(APP.toString());
        assertThat(vars.get("flowId")).isEqualTo("followup");
        assertThat(vars.get("triggerType")).isEqualTo("data.changed");
        assertThat(String.valueOf(vars.get("trigger"))).contains("\"rowId\":\"" + ROW + "\"").contains("\"op\":\"create\"");
    }

    @Test
    void nonMatchingModelOrOperationIsZeroBranch() {
        triggers.onRowChanged(APP, "ghost", ROW, "create", 1);
        triggers.onRowChanged(APP, "orders", ROW, "delete", 1);
        assertThat(engine.startedInstances).isEmpty();
    }

    @Test
    void quotaExceededSkipsDataChangedStartWithoutBreakingBusinessWrite() {
        engine.unfinishedCount = 500;
        triggers.onRowChanged(APP, "orders", ROW, "create", 1);
        assertThat(engine.startedInstances).isEmpty(); // 跳过启动 + 告警，业务写不受影响
    }

    @Test
    void manualStartExceedingQuotaThrows422WithQuotaIssue() {
        engine.unfinishedCount = 500;
        assertThatThrownBy(() -> triggers.startFlow(APP, "followup", "k1", "manual", "{}", "user"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).data().toString())
                .asString().contains("quota.exceeded");
    }

    @Test
    void activeFlowOr404RejectsWrongTriggerTypeWith422() {
        // manual 端点对 data.changed 流程 → 422（#28 表）
        assertThatThrownBy(() -> triggers.activeFlowOr404(APP, "followup", "manual"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).data().toString())
                .asString().contains("trigger.type.invalid");
        assertThat(triggers.activeFlowOr404(APP, "inbound", "webhook")).isNotNull();
    }

    @Test
    void unknownFlowIs404() {
        assertThatThrownBy(() -> triggers.activeFlowOr404(APP, "ghost", "manual"))
                .isInstanceOf(BusinessException.class);
    }
}
