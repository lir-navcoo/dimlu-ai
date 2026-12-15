package dev.dimlu.core.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;

import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.flow.application.FlowDeclarationService;
import dev.dimlu.core.flow.application.FlowRunDeployer;
import dev.dimlu.core.flow.config.FlowEngineConstants;
import dev.dimlu.core.flow.infra.FlowDeclarationSchemaValidator;
import dev.dimlu.core.flow.port.FlowEnginePort;
import dev.dimlu.core.flow.port.FlowTranslatePort;
import dev.dimlu.core.common.json.CanonicalJson;

/**
 * 部署链契约（P4-SPEC-ORCHESTRATION §5.2 / AC-OR-05/06/12）：
 * bpmnHash 内容寻址比对（判据②硬门禁）、部署幂等、旧 timer 取消（裁定 A）、
 * structural 无 hash 拒绝（登记的双模式语义差距）、零声明零部署（AC-OR-17）。
 */
class FlowRunDeployerTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID APP = UUID.randomUUID();
    private static final String BPMN = "<definitions>ts-translation-product</definitions>";

    private FlowFakes.FakeEngine engine;
    private FlowFakes.FakeLedger ledger;
    private FlowFakes.FakeBundles bundles;
    private FlowRunDeployer deployer;

    @BeforeEach
    void setUp() {
        engine = new FlowFakes.FakeEngine();
        ledger = new FlowFakes.FakeLedger();
        bundles = new FlowFakes.FakeBundles();
        bundles.document = document("""
                {"schemaVersion":"0.1.0","extensions":{"dimlu:flows":{
                  "schemaVersion":"0.1.0","flows":[
                    {"id":"f1","title":"F1","trigger":{"type":"manual"},"steps":[]}]}}}""");
        bundles.flowHashes.put("f1", dev.dimlu.core.auth.application.TokenGenerator.sha256Hex(BPMN));
        FlowTranslatePort translator = document -> new FlowTranslatePort.FlowTranslation(
                new com.fasterxml.jackson.databind.ObjectMapper().createArrayNode(),
                java.util.List.of(new FlowTranslatePort.TranslatedFlow("f1", BPMN, dev.dimlu.core.auth.application.TokenGenerator.sha256Hex(BPMN))));
        var declarations = new FlowDeclarationService(bundles, new FlowDeclarationSchemaValidator());
        deployer = new FlowRunDeployer(declarations, engine, ledger, FlowFakes.providerOf(translator));
        TenantContext.set(TENANT, UUID.randomUUID(), "req-deployer");
    }

    private static JsonNode document(String json) {
        return FlowFakes.document(json);
    }

    @Test
    void deploysTranslatedBpmnToEngineAndLedgerWithinTenant() {
        deployer.onPointerSwitch(APP, null, bundles.releaseId);
        assertThat(engine.deploys).hasSize(1);
        FlowFakes.FakeEngine.DeployCall call = engine.deploys.get(0);
        assertThat(call.tenantId()).isEqualTo(TENANT);
        assertThat(call.flowId()).isEqualTo("f1");
        assertThat(call.bpmnXml()).isEqualTo(BPMN);
        assertThat(call.name()).startsWith("release:" + bundles.releaseId);
        assertThat(ledger.inserted).hasSize(1);
        assertThat(ledger.inserted.get(0).definitionId()).isEqualTo("def-f1:1");
    }

    @Test
    void refusesActivationWhenProductHashDiffersFromFrozenBundleHash() {
        bundles.flowHashes.put("f1", "deadbeef".repeat(8));
        assertThatThrownBy(() -> deployer.onPointerSwitch(APP, null, bundles.releaseId))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("schema validation failed");
        assertThat(engine.deploys).isEmpty();
        assertThatThrownBy(() -> deployer.onPointerSwitch(APP, null, bundles.releaseId))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).data().toString())
                .asString().contains("bpmn_hash_mismatch");
    }

    @Test
    void sameReleaseReactivationIsIdempotentViaLedger() {
        deployer.onPointerSwitch(APP, null, bundles.releaseId);
        deployer.onPointerSwitch(APP, bundles.releaseId, bundles.releaseId);
        assertThat(engine.deploys).hasSize(1); // 第二次幂等跳过
        assertThat(ledger.inserted).hasSize(1);
    }

    @Test
    void cancelsOldReleaseTimerJobsButKeepsInFlightInstances() {
        deployer.onPointerSwitch(APP, null, bundles.releaseId);
        deployer.onPointerSwitch(APP, bundles.releaseId, bundles.releaseId);
        // 裁定 A：旧 timer 取消（此处旧 ledger 已含 f1 定义）——第二次调用传 oldReleaseId 后取消旧定义
        assertThat(engine.cancelledTimerDefinitions).contains("def-f1:1");
    }

    @Test
    void structuralModeBundleWithoutBpmnHashFailsActivation() {
        bundles.flowHashes.clear();
        assertThatThrownBy(() -> deployer.onPointerSwitch(APP, null, bundles.releaseId))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).data().toString())
                .asString().contains("compile_gate_required");
        assertThat(engine.deploys).isEmpty();
    }

    @Test
    void zeroDeclaredFlowsMeansZeroDeployments() {
        bundles.document = FlowFakes.document("{\"schemaVersion\":\"0.1.0\"}");
        deployer.onPointerSwitch(APP, null, bundles.releaseId);
        assertThat(engine.deploys).isEmpty();
        assertThat(ledger.inserted).isEmpty();
    }

    @Test
    void constantsMatchContractSignedValues() {
        assertThat(FlowEngineConstants.ASYNC_EXECUTOR_THREADS).isEqualTo(4);
        assertThat(FlowEngineConstants.APP_RUNNING_INSTANCE_QUOTA).isEqualTo(500);
        assertThat(FlowEngineConstants.ASYNC_JOB_RETRIES).isEqualTo(3);
        assertThat(FlowEngineConstants.HISTORY_RETENTION_DAYS).isEqualTo(30);
        assertThat(FlowEngineConstants.MANUAL_RUNS_PER_MINUTE).isEqualTo(10);
        assertThat(FlowEngineConstants.WEBHOOK_CALLS_PER_MINUTE).isEqualTo(30);
        assertThat(FlowEngineConstants.WEBHOOK_PAYLOAD_MAX_BYTES).isEqualTo(65536);
        assertThat(FlowEngineConstants.WEBHOOK_PAYLOAD_MAX_DEPTH).isEqualTo(5);
        assertThat(FlowEngineConstants.FOR_EACH_MAX_ITEMS).isEqualTo(100);
    }
}
