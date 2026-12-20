package dev.dimlu.core.flow.application;
// A-2 收敛（C5 §16.5 架构师裁决 / GLOBAL-REVIEW F1）：deadletter→failed 状态面收敛。
// 失败事实的权威载体从过渡期的 ACT_RU_DEADLETTER_JOB.exception_msg_ 收敛回 C3 §5.5 原语义
// （run.state=failed + lastError 可见），消除「失败 run 永远显示 running」的状态谎言。

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import dev.dimlu.core.flow.port.FlowEnginePort;

/**
 * deadletter 扫描 job（A-2 收敛）：把引擎 deadletter 作业对应的运行实例标记为 failed。
 *
 * <p>设计要点（§16.5 裁决）：
 * <ul>
 *   <li>频率：30s fixedDelay（上一轮结束再计时，不叠加）；失败实例在 ≤30s 内从 running 转 failed。</li>
 *   <li>幂等：convergeDeadletter 对已结束实例返回 false；deadletter 作业随实例终止被清理，不重复收敛。</li>
 *   <li>租户：扫描是平台级 job（无会话租户），按每条 job 的 tenantId 归属处理；收敛写操作经
 *       FlowRunAccessService 单点按 processInstanceId 定位并登记 tenantId，不放宽隔离。</li>
 *   <li>失败隔离：单条收敛失败只告警，不影响同轮其它实例；下一轮重试（deadletter 仍在）。</li>
 * </ul>
 */
@Component
public class FlowDeadletterConverger {

    private static final Logger log = LoggerFactory.getLogger(FlowDeadletterConverger.class);

    /** 失败原因前缀：写入 lastError 与 deleteReason，#29/#30 据此展示失败分类。 */
    static final String FAIL_REASON = "async job deadletter";

    private final FlowEnginePort engine;

    public FlowDeadletterConverger(FlowEnginePort engine) {
        this.engine = engine;
    }

    /** 每 30s 扫描一轮；引擎未装配（测试 profile）时跳过——非业务静默降级。 */
    @Scheduled(fixedDelay = 30_000, initialDelay = 30_000)
    public void converge() {
        final List<FlowEnginePort.DeadletterInfo> deadletters;
        try {
            deadletters = engine.listDeadletters();
        } catch (IllegalStateException engineNotReady) {
            // 测试 profile（spring.autoconfigure.exclude 关闭 Flowable）下 ObjectProvider.getObject 抛此异常；
            // 扫描 job 无业务上下文，跳过即可，不影响任何用户态请求。
            log.debug("flow_deadletter_scan_skipped cause=engine_not_assembled");
            return;
        } catch (RuntimeException e) {
            log.warn("flow_deadletter_scan_failed cause={}", e.getClass().getSimpleName());
            return;
        }
        for (FlowEnginePort.DeadletterInfo info : deadletters) {
            String reason = info.exceptionMessage() == null || info.exceptionMessage().isBlank()
                    ? FAIL_REASON : info.exceptionMessage();
            try {
                boolean converged = engine.convergeDeadletter(info.processInstanceId(), reason);
                if (converged) {
                    log.info("flow_run_failed_converged tenantId={} processInstanceId={}",
                            info.tenantId(), info.processInstanceId());
                }
            } catch (RuntimeException e) {
                // 单条失败不影响同轮其它实例；deadletter 未删，下一轮重试。
                log.warn("flow_run_failed_converge_retry tenantId={} processInstanceId={} cause={}",
                        info.tenantId(), info.processInstanceId(), e.getClass().getSimpleName());
            }
        }
    }
}
