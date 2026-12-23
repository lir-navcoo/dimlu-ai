package dev.dimlu.core.flow.port;

import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.flowable.engine.history.HistoricActivityInstance;
import org.flowable.engine.history.HistoricProcessInstance;
import org.flowable.variable.api.history.HistoricVariableInstance;

/**
 * 引擎访问端口（P4-SPEC-ORCHESTRATION §5.4 / AC-OR-12）：唯一实现 = FlowRunAccessService
 * （隔离单点，强制携带 tenantId）。任何代码绕过该端口直调引擎 Service = P0 缺陷。
 * 测试以 fake 实现注入（部署台账/触发器/API 契约测试不依赖真引擎）。
 */
public interface FlowEnginePort {

    record DeploymentInfo(String deploymentId, String definitionId, String processDefinitionKey) {}

    /** 部署 BPMN（tenantId 强制；部署入口唯一——只允许部署器调用）。 */
    DeploymentInfo deploy(UUID tenantId, String flowId, String deploymentName, String bpmnXml);

    /** 启动实例（tenantId 强制；businessKey 语义见 §4.1 各触发器行）。 */
    String start(UUID tenantId, String flowKey, String businessKey, Map<String, Object> variables);

    /** app 级未完成实例数（配额 500 封顶用，§8.2/§10.4）。 */
    long unfinishedCount(UUID tenantId, UUID appId);

    record RunListItem(String processInstanceId, String flowId, String businessKey,
                       Date startTime, Date endTime, String deleteReason, String startUserId,
                       String definitionId) {}

    /** 执行历史分页（tenantId 强制；状态过滤：running/completed/failed）。 */
    List<RunListItem> listRuns(UUID tenantId, UUID appId, String flowId, String status,
                               long limit, long offset);

    long countRuns(UUID tenantId, UUID appId, String flowId, String status);

    /** 单实例详情（tenantId 不符 → empty，统一 404 语义，逐字节无泄漏）。 */
    Optional<RunListItem> findRun(UUID tenantId, UUID appId, String processInstanceId);

    /** 步骤明细（ACT_HI_ACTINST 投影；先经 findRun 租户校验后按 processInstanceId 查询）。 */
    List<HistoricActivityInstance> activityInstances(UUID tenantId, String processInstanceId);

    /**
     * 流程变量（供 lastError/initiator 回显；tenantId 强制）。
     * ACT_HI_VARINST 无原生租户查询条件，单点内先经 rawHistoricInstance(tenantId, ...) 校验实例归属；
     * 跨租户/不存在统一 empty，不依赖调用方前置校验。
     */
    List<HistoricVariableInstance> variablesOf(UUID tenantId, String processInstanceId);

    /** A-2 收敛：deadletter 作业投影（processInstanceId + 失败原因），供后台扫描 job 消费。 */
    record DeadletterInfo(String processInstanceId, String tenantId, String exceptionMessage) {}

    /** A-2 收敛：列出全部 deadletter 作业（无租户过滤——扫描 job 按每条的 tenantId 归属处理）。 */
    List<DeadletterInfo> listDeadletters();

    /**
     * A-2 收敛：把 deadletter 对应的运行实例标记为 failed——写 lastError 变量 + 终止实例
     * （deleteReason 落 ACT_HI，stateOf 据此判 failed）。返回 true=本次收敛；false=实例已结束/不存在（幂等）。
     */
    boolean convergeDeadletter(String processInstanceId, String reason);

    /** 取消旧定义的 timer start event job（发布切换裁定 A：旧版跑完 + 旧 timer 取消）。 */
    int cancelTimerJobs(UUID tenantId, String processDefinitionId);

    /** 关闭实例（engine 不可用降级路径无此需求——保留给未来审批域，MVP 不接线）。 */
    Optional<HistoricProcessInstance> rawHistoricInstance(UUID tenantId, String processInstanceId);
}
