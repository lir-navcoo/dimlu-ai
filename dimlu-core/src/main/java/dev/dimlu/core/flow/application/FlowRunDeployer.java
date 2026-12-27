package dev.dimlu.core.flow.application;

import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.databind.JsonNode;

import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.common.json.StructuralValidator.Issue;
import dev.dimlu.core.flow.port.FlowDeploymentLedger;
import dev.dimlu.core.flow.port.FlowEnginePort;
import dev.dimlu.core.flow.port.FlowTranslatePort;

/**
 * 部署与激活（P4-SPEC-ORCHESTRATION §5.2，ADR-0002 §9 恢复 + ADR-0016 #4 部署器直调）：
 * pointer 切换事务内执行——①旧 release 台账记录的 timer job 取消（裁定 A：旧版跑完+旧 timer
 * 取消，在途实例不挂起）；②新 release 流程声明 TS 翻译产物与 bundle.flowHashes[flowId]（即该 flow 的 bpmnHash）内容寻址比对（ADR-0022）
 * （判据②：引擎只收 TS 翻译产物，部署入口唯一）；③引擎部署（tenantId 强制）+ 台账落库
 * （同 release 重激活幂等）。任何一步失败 → 激活事务回滚（指针与部署原子）。
 */
@Service
public class FlowRunDeployer implements dev.dimlu.core.pointer.application.PointerService.FlowActivationHook {

    private final FlowDeclarationService declarations;
    private final FlowEnginePort engine;
    private final FlowDeploymentLedger ledger;
    // 翻译端口惰性解析：structural 模式无该 bean（node 模式装配 FlowTranslateClient）；
    // structural 模式下含流程声明的激活走 flowHashes 空分支先失败，不会触达 translator。
    private final org.springframework.beans.factory.ObjectProvider<FlowTranslatePort> translatorProvider;

    public FlowRunDeployer(FlowDeclarationService declarations, FlowEnginePort engine,
                           FlowDeploymentLedger ledger,
                           org.springframework.beans.factory.ObjectProvider<FlowTranslatePort> translatorProvider) {
        this.declarations = declarations;
        this.engine = engine;
        this.ledger = ledger;
        this.translatorProvider = translatorProvider;
    }

    /**
     * pointer 切换钩子：oldReleaseId 为 null 表示首次激活。在 PointerService 切换事务内调用
     * （同事务原子：指针写 + 引擎部署写 + 台账写全在同一 PG 事务，E04）。
     */
    @Transactional
    public void onPointerSwitch(UUID appId, UUID oldReleaseId, UUID newReleaseId) {
        UUID tenantId = TenantContext.tenantId();
        // ① 旧 timer 取消：旧定义的 timer start event job 全部删除（在途实例不动）
        if (oldReleaseId != null) {
            for (var record : ledger.listByRelease(tenantId, appId, oldReleaseId)) {
                engine.cancelTimerJobs(tenantId, record.definitionId());
            }
        }
        // ② 新 release 流程部署（无声明 = 零部署零触发，存量升级零行为变化 AC-OR-17）
        var active = declarations.activeFlows(appId).orElse(null);
        if (active == null || active.flows().isEmpty()) {
            return;
        }
        if (active.flowHashes().isEmpty()) {
            // structural 模式冻结（无双模式翻译）→ bundle 无 bpmnHash：登记的既有语义差距
            // （§6.2：structural 模式激活部署失败，实例不启动）
            throw BusinessException.validation(java.util.List.of(new Issue("/extensions/dimlu:flows",
                    "compile_gate_required",
                    "flow declaration present but bundle lacks bpmnHash (translate at freeze requires compile.mode=node)")));
        }
        // ③ 一次性翻译全部流程（确定性翻译，AC-OR-02：与冻结时逐字节一致）
        FlowTranslatePort translator = translatorProvider.getObject();
        FlowTranslatePort.FlowTranslation translation = translator.translate(active.document());
        if (!translation.diagnostics().isEmpty()) {
            throw BusinessException.validation(translation.diagnostics());
        }
        Map<String, FlowTranslatePort.TranslatedFlow> translated = new java.util.HashMap<>();
        translation.flows().forEach(f -> translated.put(f.flowId(), f));

        for (JsonNode flowNode : active.flows()) {
            String flowId = flowNode.path("id").asText();
            deployOne(tenantId, appId, active.releaseId(), flowId, active.flowHashes(), translated);
        }
    }

    private void deployOne(UUID tenantId, UUID appId, UUID releaseId, String flowId,
                           Map<String, String> flowHashes,
                           Map<String, FlowTranslatePort.TranslatedFlow> translated) {
        String expectedHash = flowHashes.get(flowId);
        FlowTranslatePort.TranslatedFlow product = translated.get(flowId);
        if (expectedHash == null || product == null) {
            throw BusinessException.validation(java.util.List.of(new Issue(
                    "/extensions/dimlu:flows/flows", "bpmn_hash_mismatch",
                    "flow missing from translation product or bundle flowHashes: " + flowId)));
        }
        // 判据②硬门禁：部署前 bpmnHash 内容寻址比对（Java 重算翻译产物 sha256）
        String actualHash = dev.dimlu.core.auth.application.TokenGenerator.sha256Hex(product.bpmnXml());
        if (!dev.dimlu.core.common.json.CanonicalJson.constantEquals(actualHash, expectedHash)) {
            throw BusinessException.validation(java.util.List.of(new Issue(
                    "/extensions/dimlu:flows/flowHashes/" + flowId, "bpmn_hash_mismatch",
                    "translation product hash differs from frozen bundle bpmnHash")));
        }
        // 部署幂等：同 release 重激活按台账去重（§5.2）
        if (ledger.find(tenantId, appId, releaseId, flowId).isPresent()) {
            return;
        }
        FlowEnginePort.DeploymentInfo info = engine.deploy(tenantId, flowId,
                "release:" + releaseId + ":" + flowId, product.bpmnXml());
        ledger.insert(new dev.dimlu.core.flow.domain.FlowDeploymentRecord(
                UUID.randomUUID(), tenantId, appId, releaseId, flowId,
                info.deploymentId(), info.definitionId(), expectedHash,
                java.time.Instant.now()));
    }
}
