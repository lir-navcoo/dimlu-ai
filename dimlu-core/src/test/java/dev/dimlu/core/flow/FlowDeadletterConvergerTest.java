package dev.dimlu.core.flow;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import dev.dimlu.core.flow.application.FlowDeadletterConverger;
import dev.dimlu.core.flow.port.FlowEnginePort;

/**
 * A-2 收敛（GLOBAL-REVIEW F1 / C5 §16.5）：deadletter→failed 状态面收敛的扫描 job 行为。
 * 覆盖：收敛调用、幂等、单条失败隔离、引擎未装配跳过。
 */
class FlowDeadletterConvergerTest {

    private static final UUID TENANT = UUID.randomUUID();

    @Test
    void convergesEachDeadletterOnce() {
        FlowFakes.FakeEngine engine = new FlowFakes.FakeEngine();
        engine.deadletters.add(new FlowEnginePort.DeadletterInfo("run-1", TENANT.toString(), "boom"));
        engine.deadletters.add(new FlowEnginePort.DeadletterInfo("run-2", TENANT.toString(), "bang"));
        FlowDeadletterConverger converger = new FlowDeadletterConverger(engine);

        converger.converge();
        assertThat(engine.convergedInstances).containsExactly("run-1", "run-2");

        // 幂等：FakeEngine 的 convergeDeadletter 对已收敛实例返回 false，扫描不重复写
        converger.converge();
        assertThat(engine.convergedInstances).containsExactly("run-1", "run-2");
    }

    @Test
    void blankExceptionMessageUsesFallbackReason() {
        FlowFakes.FakeEngine engine = new FlowFakes.FakeEngine();
        engine.deadletters.add(new FlowEnginePort.DeadletterInfo("run-1", TENANT.toString(), null));
        FlowDeadletterConverger converger = new FlowDeadletterConverger(engine);

        converger.converge();
        assertThat(engine.convergedInstances).containsExactly("run-1");
    }

    @Test
    void oneFailureDoesNotBlockOtherDeadletters() {
        final java.util.Set<String> converged = new java.util.LinkedHashSet<>();
        FlowEnginePort failing = new FlowEnginePort() {
            @Override public List<DeadletterInfo> listDeadletters() {
                return List.of(
                    new DeadletterInfo("bad", TENANT.toString(), "x"),
                    new DeadletterInfo("good", TENANT.toString(), "y"));
            }
            @Override public boolean convergeDeadletter(String pid, String reason) {
                if ("bad".equals(pid)) throw new IllegalStateException("engine glitch");
                return converged.add(pid);
            }
            @Override public DeploymentInfo deploy(UUID t, String f, String n, String b) { return null; }
            @Override public String start(UUID t, String f, String b, java.util.Map<String, Object> v) { return null; }
            @Override public long unfinishedCount(UUID t, UUID a) { return 0; }
            @Override public List<RunListItem> listRuns(UUID t, UUID a, String f, String s, long l, long o) { return List.of(); }
            @Override public long countRuns(UUID t, UUID a, String f, String s) { return 0; }
            @Override public java.util.Optional<RunListItem> findRun(UUID t, UUID a, String p) { return java.util.Optional.empty(); }
            @Override public List<org.flowable.engine.history.HistoricActivityInstance> activityInstances(UUID t, String p) { return List.of(); }
            @Override public List<org.flowable.variable.api.history.HistoricVariableInstance> variablesOf(UUID t, String p) { return List.of(); }
            @Override public int cancelTimerJobs(UUID t, String d) { return 0; }
            @Override public java.util.Optional<org.flowable.engine.history.HistoricProcessInstance> rawHistoricInstance(UUID t, String p) { return java.util.Optional.empty(); }
        };
        FlowDeadletterConverger converger = new FlowDeadletterConverger(failing);

        converger.converge(); // 不应抛异常
        assertThat(converged).containsExactly("good"); // bad 失败被隔离，good 仍被收敛
    }

    @Test
    void engineNotAssembledIsSkipped() {
        FlowEnginePort notReady = new FlowFakes.FakeEngine() {
            @Override public List<DeadletterInfo> listDeadletters() {
                throw new IllegalStateException("engine not assembled");
            }
        };
        FlowDeadletterConverger converger = new FlowDeadletterConverger(notReady);
        converger.converge(); // 不应抛异常（测试 profile 正常路径）
    }
}
