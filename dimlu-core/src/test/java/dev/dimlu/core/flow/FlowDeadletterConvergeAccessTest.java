package dev.dimlu.core.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.flowable.engine.HistoryService;
import org.flowable.engine.ManagementService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.history.HistoricProcessInstance;
import org.flowable.engine.history.HistoricProcessInstanceQuery;
import org.flowable.job.api.DeadLetterJobQuery;
import org.flowable.job.api.Job;
import org.junit.jupiter.api.Test;

import dev.dimlu.core.flow.engine.FlowRunAccessService;
import dev.dimlu.core.flow.port.FlowEnginePort;

/**
 * A-2 收敛单点（FlowRunAccessService）行为：deadletter 投影 + 实例终止写 deleteReason
 * + lastError 变量。用 mock 引擎服务验证，不依赖真 Flowable 实例。
 */
class FlowDeadletterConvergeAccessTest {

    private static final UUID TENANT = UUID.randomUUID();

    private FlowRunAccessService service(RepositoryService repo, RuntimeService runtime,
                                         HistoryService history, ManagementService mgmt) {
        return new FlowRunAccessService(
                FlowFakes.providerOf(repo), FlowFakes.providerOf(runtime),
                FlowFakes.providerOf(history), FlowFakes.providerOf(mgmt));
    }

    @Test
    void convergeWritesLastErrorAndTerminatesWithFailedReason() {
        RuntimeService runtime = mock(RuntimeService.class);
        HistoryService history = mock(HistoryService.class);
        HistoricProcessInstanceQuery query = mock(HistoricProcessInstanceQuery.class);
        HistoricProcessInstance run = mock(HistoricProcessInstance.class);
        when(history.createHistoricProcessInstanceQuery()).thenReturn(query);
        when(query.processInstanceId("pid-1")).thenReturn(query);
        when(query.singleResult()).thenReturn(run);
        when(run.getEndTime()).thenReturn(null); // 运行中
        when(run.getTenantId()).thenReturn(TENANT.toString());

        FlowRunAccessService svc = service(mock(RepositoryService.class), runtime, history,
                mock(ManagementService.class));

        assertThat(svc.convergeDeadletter("pid-1", "boom")).isTrue();
        verify(runtime).setVariable("pid-1", "lastError", "boom");
        verify(runtime).deleteProcessInstance(eq("pid-1"), anyString());
    }

    @Test
    void alreadyEndedInstanceIsIdempotentNoop() {
        RuntimeService runtime = mock(RuntimeService.class);
        HistoryService history = mock(HistoryService.class);
        HistoricProcessInstanceQuery query = mock(HistoricProcessInstanceQuery.class);
        HistoricProcessInstance run = mock(HistoricProcessInstance.class);
        when(history.createHistoricProcessInstanceQuery()).thenReturn(query);
        when(query.processInstanceId("pid-2")).thenReturn(query);
        when(query.singleResult()).thenReturn(run);
        when(run.getEndTime()).thenReturn(new java.util.Date()); // 已结束

        FlowRunAccessService svc = service(mock(RepositoryService.class), runtime, history,
                mock(ManagementService.class));

        assertThat(svc.convergeDeadletter("pid-2", "boom")).isFalse();
        verify(runtime, never()).deleteProcessInstance(anyString(), anyString());
        verify(runtime, never()).setVariable(anyString(), anyString(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void listDeadlettersProjectsPidTenantAndException() {
        ManagementService mgmt = mock(ManagementService.class);
        DeadLetterJobQuery query = mock(DeadLetterJobQuery.class);
        Job job = mock(Job.class);
        when(mgmt.createDeadLetterJobQuery()).thenReturn(query);
        when(query.list()).thenReturn(List.of(job));
        when(job.getProcessInstanceId()).thenReturn("pid-3");
        when(job.getTenantId()).thenReturn(TENANT.toString());
        when(job.getExceptionMessage()).thenReturn("boom-msg");

        FlowRunAccessService svc = service(mock(RepositoryService.class), mock(RuntimeService.class),
                mock(HistoryService.class), mgmt);

        List<FlowEnginePort.DeadletterInfo> infos = svc.listDeadletters();
        assertThat(infos).hasSize(1);
        assertThat(infos.get(0).processInstanceId()).isEqualTo("pid-3");
        assertThat(infos.get(0).tenantId()).isEqualTo(TENANT.toString());
        assertThat(infos.get(0).exceptionMessage()).isEqualTo("boom-msg");
    }
}
