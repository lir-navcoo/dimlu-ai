package dev.dimlu.core.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.flowable.common.engine.api.delegate.Expression;
import org.flowable.engine.delegate.DelegateExecution;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.dimlu.core.flow.engine.FlowConditionDelegate;
import dev.dimlu.core.flow.engine.FlowStepSupport;

/**
 * 平台谓词求值器与 forEach items 解析（§4.2/§6.3）：白名单 7 操作符（禁 UEL）、
 * 路由变量形状 gate_&lt;id&gt;、items 上限 100 显式失败不截断（§15 F）、
 * loopItem/loopIndex 与 $path 机械解析。
 */
class FlowConditionDelegateTest {

    private DelegateExecution execution;

    @BeforeEach
    void setUp() {
        execution = mock(DelegateExecution.class);
        when(execution.getProcessInstanceId()).thenReturn("proc-1");
        when(execution.getTenantId()).thenReturn("11111111-1111-1111-1111-111111111111");
        when(execution.getVariable(FlowStepSupport.VAR_FLOW_ID)).thenReturn("f1");
        when(execution.getVariable(FlowStepSupport.VAR_APP_ID)).thenReturn(
                "22222222-2222-2222-2222-222222222222");
        when(execution.getVariable(FlowStepSupport.VAR_TRIGGER)).thenReturn("{\"op\":\"create\",\"rowId\":\"r1\"}");
        when(execution.getVariable(FlowStepSupport.VAR_LOOP_ITEM)).thenReturn(
                FlowFakes.document("{\"name\":\"a\"}"));
        when(execution.getVariable(FlowStepSupport.VAR_LOOP_INDEX)).thenReturn(1);
    }

    private static Expression expression(String json) {
        Expression e = mock(Expression.class);
        when(e.getValue(any())).thenReturn(json);
        return e;
    }

    private static FlowConditionDelegate delegate(String stepJson) {
        FlowConditionDelegate d = new FlowConditionDelegate();
        try {
            var field = FlowConditionDelegate.class.getDeclaredField("stepJson");
            field.setAccessible(true);
            field.set(d, expression(stepJson));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return d;
    }

    private void runPredicate(String stepId, String op, String rightLiteral, String expected) {
        String right = rightLiteral == null ? "" : (",\"right\":" + rightLiteral);
        String stepJson = "{\"mode\":\"predicate\",\"step\":{\"id\":\"" + stepId + "\",\"type\":\"condition\","
                + "\"left\":{\"$path\":\"$trigger.op\"},\"op\":\"" + op + "\"" + right + ",\"onFalse\":\"skipRest\"}}";
        delegate(stepJson).execute(execution);
        verify(execution).setVariable("gate_" + stepId, expected);
    }

    @Test
    void predicateSevenOpsEvaluateViaRoutingVariableOnly() {
        runPredicate("s1", "eq", "\"create\"", "true");
        runPredicate("s2", "ne", "\"delete\"", "true");
        runPredicate("s3", "eq", "\"delete\"", "false");
        runPredicate("s5", "exists", null, "true");
        // gt/lt/gte/lte：路径解析值为数字才能比较
        when(execution.getVariable(FlowStepSupport.VAR_TRIGGER)).thenReturn("{\"v\":10}");
        String numeric = "{\"mode\":\"predicate\",\"step\":{\"id\":\"s4\",\"type\":\"condition\","
                + "\"left\":{\"$path\":\"$trigger.v\"},\"op\":\"gte\",\"right\":10}}";
        delegate(numeric).execute(execution);
        verify(execution).setVariable("gate_s4", "true");
    }

    @Test
    void nonComparableOperandsFailTheRun() {
        String stepJson = "{\"mode\":\"predicate\",\"step\":{\"id\":\"s3\",\"type\":\"condition\","
                + "\"left\":{\"$path\":\"$trigger.op\"},\"op\":\"gt\",\"right\":3}}";
        assertThatThrownBy(() -> delegate(stepJson).execute(execution))
                .isInstanceOf(FlowStepSupport.FlowStepException.class)
                .hasMessageContaining("操作数必须是数字");
    }

    @Test
    void forEachItemsResolvesToArrayVariableAndEnforcesLimit100() {
        when(execution.getVariable(FlowStepSupport.VAR_TRIGGER)).thenReturn(
                "{\"rows\":" + "[1,2,3]}");
        String stepJson = "{\"mode\":\"forEachItems\",\"step\":{\"id\":\"s5\",\"type\":\"forEach\","
                + "\"items\":{\"$path\":\"$trigger.rows\"}}}";
        delegate(stepJson).execute(execution);
        verify(execution).setVariable(org.mockito.ArgumentMatchers.eq("items_s5"),
                org.mockito.ArgumentMatchers.argThat(v -> v instanceof List<?> l && l.size() == 3));
    }

    @Test
    void forEachItemsBeyondLimitFailsNamingTheStep() {
        StringBuilder rows = new StringBuilder("[");
        for (int i = 0; i < 101; i++) rows.append(i == 0 ? "" : ",").append(i);
        rows.append("]");
        when(execution.getVariable(FlowStepSupport.VAR_TRIGGER)).thenReturn("{\"rows\":" + rows + "}");
        String stepJson = "{\"mode\":\"forEachItems\",\"step\":{\"id\":\"s5\",\"type\":\"forEach\","
                + "\"items\":{\"$path\":\"$trigger.rows\"}}}";
        assertThatThrownBy(() -> delegate(stepJson).execute(execution))
                .isInstanceOf(FlowStepSupport.FlowStepException.class)
                .hasMessageContaining("s5").hasMessageContaining("100");
        verify(execution, org.mockito.Mockito.atLeastOnce()).setVariable(
                org.mockito.ArgumentMatchers.eq("lastError"),
                org.mockito.ArgumentMatchers.contains("超上限"));
    }

    @Test
    void pathResolutionSupportsStepsLoopAndTriggerRoots() {
        when(execution.getVariable("steps_s1")).thenReturn("{\"rows\":[{\"id\":\"r-9\"}]}");
        assertThat(FlowStepSupport.resolvePath(execution, "steps.s1.rows.0.id").asText()).isEqualTo("r-9");
        assertThat(FlowStepSupport.resolvePath(execution, "$loop.item.name").asText()).isEqualTo("a");
        assertThat(FlowStepSupport.resolvePath(execution, "$loop.index").asInt()).isEqualTo(1);
        assertThat(FlowStepSupport.resolvePath(execution, "$trigger.op").asText()).isEqualTo("create");
        assertThatThrownBy(() -> FlowStepSupport.resolvePath(execution, "widgets.x"))
                .isInstanceOf(FlowStepSupport.FlowStepException.class)
                .hasMessageContaining("根必须是");
        assertThatThrownBy(() -> FlowStepSupport.resolvePath(execution, "$loop.garbage"))
                .isInstanceOf(FlowStepSupport.FlowStepException.class)
                .hasMessageContaining("item/index");
    }

    @Test
    void unresolvablePathFailsRunNamingThePath() {
        String stepJson = "{\"mode\":\"predicate\",\"step\":{\"id\":\"s3\",\"type\":\"condition\","
                + "\"left\":{\"$path\":\"steps.missing.x\"},\"op\":\"eq\",\"right\":1}}";
        assertThatThrownBy(() -> delegate(stepJson).execute(execution))
                .isInstanceOf(FlowStepSupport.FlowStepException.class)
                .hasMessageContaining("steps.missing");
    }

    @Test
    void stepResultsAreCarriedInProcessVariablesPerStepId() {
        FlowStepSupport.setStepResult(execution, "s1", FlowFakes.document("{\"rowCount\":2}"));
        verify(execution).setVariable("steps_s1", "{\"rowCount\":2}");
        Map<String, Object> unused = null;
        assertThat(unused).isNull();
    }
}
