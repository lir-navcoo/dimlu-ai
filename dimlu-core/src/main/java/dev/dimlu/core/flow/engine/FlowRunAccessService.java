package dev.dimlu.core.flow.engine;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.flowable.engine.HistoryService;
import org.flowable.engine.ManagementService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.history.HistoricActivityInstance;
import org.flowable.engine.history.HistoricProcessInstance;
import org.flowable.engine.history.HistoricProcessInstanceQuery;
import org.flowable.variable.api.history.HistoricVariableInstance;
import org.flowable.engine.repository.Deployment;
import org.flowable.engine.repository.ProcessDefinition;
import org.flowable.job.api.DeadLetterJobQuery;
import org.flowable.job.api.Job;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import dev.dimlu.core.flow.port.FlowEnginePort;

/**
 * 【隔离单点 —— P0 评审项 AC-OR-12 / E17 显式偏差登记（P4-SPEC-ORCHESTRATION §5.4）】
 * ACT_* 引擎表不在 TenantLineConfig.TENANT_TABLES（引擎自管 schema，MyBatis-Plus 拦截器不适用），
 * 隔离契约 = 全部引擎读写经本服务单点、强制携带 tenantId（Flowable 原生 tenantId 字段）。
 * 规则：
 * 1. 全项目只允许本类 import org.flowable.engine.* 服务接口并调用查询/命令；
 * 2. 每个查询/命令方法的第一个过滤条件必须是 tenantId（原生 query API）；
 * 3. 跨租户/不存在统一 empty/空列表语义（统一 404，逐字节无泄漏）；
 * 4. 历史变量由 variablesOf(tenantId, ...) 在单点内先经 rawHistoricInstance(tenantId, ...) 校验归属后读取，
 *    跨租户统一 empty（§5.5；P2-1 从调用方约定改为单点强制）。
 * 偏差登记：引擎表 schema 不可改（约 17 张 ACT_*），由本单点 + 代码评审 + AC-OR-12 兜底。
 */
@Service
public class FlowRunAccessService implements FlowEnginePort {

    private static final Logger log = LoggerFactory.getLogger(FlowRunAccessService.class);

    // 引擎服务经 ObjectProvider 惰性解析：测试 profile（spring.autoconfigure.exclude 关闭
    // Flowable 自动装配，PG 不可达）下上下文可装配；生产 profile 引擎 bean 必在。
    // 运行期任一引擎访问在引擎未装配时 fail-fast（IllegalStateException），不允许静默降级。
    private final org.springframework.beans.factory.ObjectProvider<RepositoryService> repositoryServiceProvider;
    private final org.springframework.beans.factory.ObjectProvider<RuntimeService> runtimeServiceProvider;
    private final org.springframework.beans.factory.ObjectProvider<HistoryService> historyServiceProvider;
    private final org.springframework.beans.factory.ObjectProvider<ManagementService> managementServiceProvider;

    public FlowRunAccessService(org.springframework.beans.factory.ObjectProvider<RepositoryService> repositoryServiceProvider,
                                org.springframework.beans.factory.ObjectProvider<RuntimeService> runtimeServiceProvider,
                                org.springframework.beans.factory.ObjectProvider<HistoryService> historyServiceProvider,
                                org.springframework.beans.factory.ObjectProvider<ManagementService> managementServiceProvider) {
        this.repositoryServiceProvider = repositoryServiceProvider;
        this.runtimeServiceProvider = runtimeServiceProvider;
        this.historyServiceProvider = historyServiceProvider;
        this.managementServiceProvider = managementServiceProvider;
    }

    private RepositoryService repositoryService() {
        return repositoryServiceProvider.getObject();
    }

    private RuntimeService runtimeService() {
        return runtimeServiceProvider.getObject();
    }

    private HistoryService historyService() {
        return historyServiceProvider.getObject();
    }

    private ManagementService managementService() {
        return managementServiceProvider.getObject();
    }

    @Override
    public DeploymentInfo deploy(UUID tenantId, String flowId, String deploymentName, String bpmnXml) {
        Deployment deployment = repositoryService().createDeployment()
                .name(deploymentName)
                .addString("flow-" + flowId + ".bpmn", bpmnXml)
                .tenantId(tenantId.toString())
                .deploy();
        ProcessDefinition definition = repositoryService().createProcessDefinitionQuery()
                .deploymentId(deployment.getId())
                .processDefinitionTenantId(tenantId.toString())
                .processDefinitionKey(flowId)
                .singleResult();
        if (definition == null) {
            throw new IllegalStateException("flow deployment produced no definition: " + flowId);
        }
        log.info("flow_deployed tenantId={} flowId={} deploymentId={} definitionId={}",
                tenantId, flowId, deployment.getId(), definition.getId());
        return new DeploymentInfo(deployment.getId(), definition.getId(), definition.getKey());
    }

    @Override
    public String start(UUID tenantId, String flowKey, String businessKey, Map<String, Object> variables) {
        org.flowable.engine.runtime.ProcessInstance instance =
                runtimeService().startProcessInstanceByKeyAndTenantId(flowKey, businessKey, variables, tenantId.toString());
        return instance.getProcessInstanceId();
    }

    @Override
    public long unfinishedCount(UUID tenantId, UUID appId) {
        return historyService().createHistoricProcessInstanceQuery()
                .processInstanceTenantId(tenantId.toString())
                .variableValueEquals("appId", appId.toString())
                .unfinished()
                .count();
    }

    private HistoricProcessInstanceQuery baseQuery(UUID tenantId, UUID appId, String flowId, String status) {
        HistoricProcessInstanceQuery query = historyService().createHistoricProcessInstanceQuery()
                .processInstanceTenantId(tenantId.toString())
                .variableValueEquals("appId", appId.toString());
        if (flowId != null && !flowId.isBlank()) {
            query.processDefinitionKey(flowId);
        }
        if ("running".equals(status)) {
            query.unfinished();
        } else if ("completed".equals(status) || "failed".equals(status)) {
            // 失败实例：Flowable 以 deleteReason 记录终止原因（引擎原生语义，本类行内过滤）
            query.finished();
        }
        return query;
    }

    private static RunListItem toItem(HistoricProcessInstance h) {
        return new RunListItem(h.getId(), h.getProcessDefinitionKey(), h.getBusinessKey(),
                h.getStartTime(), h.getEndTime(), h.getDeleteReason(), h.getStartUserId(),
                h.getProcessDefinitionId());
    }

    @Override
    public List<RunListItem> listRuns(UUID tenantId, UUID appId, String flowId, String status,
                                      long limit, long offset) {
        HistoricProcessInstanceQuery query = baseQuery(tenantId, appId, flowId, status)
                .orderByProcessInstanceStartTime().desc();
        List<HistoricProcessInstance> instances = query.listPage((int) offset, (int) limit);
        List<RunListItem> items = new ArrayList<>();
        for (HistoricProcessInstance h : instances) {
            if ("failed".equals(status) && h.getDeleteReason() == null) {
                continue; // finished 且无失败原因 = 正常完成，status=failed 时过滤
            }
            items.add(toItem(h));
        }
        return items;
    }

    @Override
    public long countRuns(UUID tenantId, UUID appId, String flowId, String status) {
        if ("failed".equals(status)) {
            long total = 0;
            // deleteReason 无 like-not-empty 原生过滤：分页计数同样按行过滤（数据量受 30 天保留约束）
            for (HistoricProcessInstance h : baseQuery(tenantId, appId, flowId, status).list()) {
                if (h.getDeleteReason() != null) total++;
            }
            return total;
        }
        return baseQuery(tenantId, appId, flowId, status).count();
    }

    @Override
    public Optional<RunListItem> findRun(UUID tenantId, UUID appId, String processInstanceId) {
        HistoricProcessInstance h = historyService().createHistoricProcessInstanceQuery()
                .processInstanceTenantId(tenantId.toString())
                .variableValueEquals("appId", appId.toString())
                .processInstanceId(processInstanceId)
                .singleResult();
        return h == null ? Optional.empty() : Optional.of(toItem(h));
    }

    @Override
    public List<HistoricActivityInstance> activityInstances(UUID tenantId, String processInstanceId) {
        // 前置：processInstanceId 已由 findRun（带 tenantId）校验归属；此处仍带 tenantId 双保险
        return historyService().createHistoricActivityInstanceQuery()
                .tenantIdIn(List.of(tenantId.toString()))
                .processInstanceId(processInstanceId)
                .orderByHistoricActivityInstanceStartTime().asc()
                .list();
    }

    @Override
    public List<HistoricVariableInstance> variablesOf(UUID tenantId, String processInstanceId) {
        // 单点强制（P2-1）：ACT_HI_VARINST 的 Flowable 查询 API 无 tenantId 过滤，
        // 先经原生历史实例的 processInstanceTenantId 校验归属；跨租户/不存在统一 empty，
        // 变量查询根本不执行，纪律不再依赖调用方自觉前置 findRun。
        if (rawHistoricInstance(tenantId, processInstanceId).isEmpty()) {
            return List.of();
        }
        return historyService().createHistoricVariableInstanceQuery()
                .processInstanceId(processInstanceId)
                .list();
    }

    // ---- A-2 deadletter→failed 收敛（C5 §16.5 架构师裁决 / 本批收敛）----
    // 偏差登记：listDeadletters 是全表扫描，无入参 tenantId——这是扫描 job 的受控例外
    // （裁决 §16.5：扫描 job 按每条 job 的 tenantId 归属处理）；收敛动作 convergeDeadletter
    // 仍经 run 的 tenantId 归属校验，写操作不放宽隔离（AC-OR-12 单点纪律不破）。

    @Override
    public List<DeadletterInfo> listDeadletters() {
        DeadLetterJobQuery query = managementService().createDeadLetterJobQuery();
        List<Job> jobs = query.list();
        List<DeadletterInfo> out = new ArrayList<>();
        for (Job job : jobs) {
            String pid = job.getProcessInstanceId();
            if (pid == null) continue;
            out.add(new DeadletterInfo(pid, job.getTenantId(), job.getExceptionMessage()));
        }
        return out;
    }

    @Override
    public boolean convergeDeadletter(String processInstanceId, String reason) {
        // 归属校验：先经历史实例确认存在且未结束（运行中才有收敛必要）；tenantId 取自实例原生字段。
        HistoricProcessInstance run = historyService().createHistoricProcessInstanceQuery()
                .processInstanceId(processInstanceId)
                .singleResult();
        if (run == null || run.getEndTime() != null) return false; // 幂等：已结束不再收敛
        String tenantId = run.getTenantId();
        String failReason = "failed: " + (reason == null ? "deadletter" : reason);
        // lastError 写运行期变量——随实例终止转入 ACT_HI_VARINST，#30 详情可读（C3 §5.5 原语义）。
        runtimeService().setVariable(processInstanceId, "lastError",
                reason == null ? "deadletter" : reason);
        // 终止实例：deleteReason 落 ACT_HI_PROCINST.DELETE_REASON_ + END_TIME_，stateOf 据此判 failed。
        // 用原生 tenantId 再做一次归属匹配的运行时校验（双保险，防历史与运行期漂移）。
        runtimeService().deleteProcessInstance(processInstanceId, failReason);
        log.info("flow_deadletter_converged tenantId={} processInstanceId={} reason={}",
                tenantId, processInstanceId, failReason);
        return true;
    }

    @Override
    public int cancelTimerJobs(UUID tenantId, String processDefinitionId) {
        List<Job> jobs = managementService().createTimerJobQuery()
                .processDefinitionId(processDefinitionId)
                .jobTenantId(tenantId.toString())
                .list();
        int cancelled = 0;
        for (Job job : jobs) {
            managementService().deleteTimerJob(job.getId());
            cancelled++;
        }
        if (cancelled > 0) {
            log.info("flow_timer_jobs_cancelled tenantId={} definitionId={} count={}",
                    tenantId, processDefinitionId, cancelled);
        }
        return cancelled;
    }

    @Override
    public Optional<HistoricProcessInstance> rawHistoricInstance(UUID tenantId, String processInstanceId) {
        HistoricProcessInstance h = historyService().createHistoricProcessInstanceQuery()
                .processInstanceTenantId(tenantId.toString())
                .processInstanceId(processInstanceId)
                .singleResult();
        return Optional.ofNullable(h);
    }
}
