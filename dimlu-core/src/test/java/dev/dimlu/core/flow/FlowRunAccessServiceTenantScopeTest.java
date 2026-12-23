package dev.dimlu.core.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.flowable.engine.HistoryService;
import org.flowable.engine.history.HistoricProcessInstance;
import org.flowable.engine.history.HistoricProcessInstanceQuery;
import org.flowable.variable.api.history.HistoricVariableInstance;
import org.flowable.variable.api.history.HistoricVariableInstanceQuery;
import org.junit.jupiter.api.Test;

import dev.dimlu.core.flow.engine.FlowRunAccessService;

/**
 * P2-1 回归（GLOBAL-REVIEW P2-1）：ACT_HI_VARINST 不在自动租户隔离射程，variablesOf 必须在
 * 单点内强制 tenantId 校验，不允许"靠调用方先 findRun"的隐式契约。
 * 复现记录：修复前 variablesOf(String) 无 tenantId，跨租户调用返回了变量（assertThat(...).isEmpty() FAIL）。
 */
class FlowRunAccessServiceTenantScopeTest {

    private static final String RUN_ID = "run-1";

    @Test
    void crossTenantVariablesOfReturnsEmptyWithoutTouchingVariableQuery() {
        UUID tenant = UUID.randomUUID();
        HistoryService history = mock(HistoryService.class);
        HistoricProcessInstanceQuery instanceQuery = mock(HistoricProcessInstanceQuery.class);
        HistoricVariableInstanceQuery varQuery = mock(HistoricVariableInstanceQuery.class);
        HistoricVariableInstance variable = mock(HistoricVariableInstance.class);
        // 该租户下无此实例；但变量表仍有同 processInstanceId 的行（跨租户视角）
        wire(history, instanceQuery, varQuery, null, List.of(variable));

        FlowRunAccessService service = new FlowRunAccessService(
                null, null, FlowFakes.providerOf(history), null);

        assertThat(service.variablesOf(tenant, RUN_ID)).isEmpty();
        verify(instanceQuery).processInstanceTenantId(tenant.toString());
        verify(history, never()).createHistoricVariableInstanceQuery();
    }

    @Test
    void ownedTenantVariablesOfReturnsInstanceVariables() {
        UUID tenant = UUID.randomUUID();
        HistoryService history = mock(HistoryService.class);
        HistoricProcessInstanceQuery instanceQuery = mock(HistoricProcessInstanceQuery.class);
        HistoricVariableInstanceQuery varQuery = mock(HistoricVariableInstanceQuery.class);
        HistoricVariableInstance variable = mock(HistoricVariableInstance.class);
        when(variable.getVariableName()).thenReturn("lastError");
        when(variable.getValue()).thenReturn("boom");
        wire(history, instanceQuery, varQuery, mock(HistoricProcessInstance.class), List.of(variable));

        FlowRunAccessService service = new FlowRunAccessService(
                null, null, FlowFakes.providerOf(history), null);

        List<HistoricVariableInstance> vars = service.variablesOf(tenant, RUN_ID);
        assertThat(vars).containsExactly(variable);
        verify(instanceQuery).processInstanceTenantId(tenant.toString());
        verify(varQuery).processInstanceId(RUN_ID);
    }

    private static void wire(HistoryService history, HistoricProcessInstanceQuery instanceQuery,
                             HistoricVariableInstanceQuery varQuery,
                             HistoricProcessInstance instance,
                             List<HistoricVariableInstance> variables) {
        when(history.createHistoricProcessInstanceQuery()).thenReturn(instanceQuery);
        when(instanceQuery.processInstanceTenantId(anyString())).thenReturn(instanceQuery);
        when(instanceQuery.processInstanceId(RUN_ID)).thenReturn(instanceQuery);
        when(instanceQuery.singleResult()).thenReturn(instance);
        when(history.createHistoricVariableInstanceQuery()).thenReturn(varQuery);
        when(varQuery.processInstanceId(RUN_ID)).thenReturn(varQuery);
        when(varQuery.list()).thenReturn(variables);
    }
}
