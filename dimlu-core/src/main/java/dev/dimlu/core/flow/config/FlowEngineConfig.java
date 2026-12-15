package dev.dimlu.core.flow.config;

import java.time.Duration;

import org.flowable.common.engine.impl.history.HistoryLevel;
import org.flowable.spring.SpringProcessEngineConfiguration;
import org.flowable.spring.boot.ProcessEngineConfigurationConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 内嵌 Flowable 引擎配置（P4-SPEC-ORCHESTRATION §5，ADR-0016）：
 * 与业务共享 DataSource/事务管理器（starter 自动装配，不另建连接池）；
 * history level=audit（actinst 级，§5.5）；30 天清理用引擎内建 history cleanup
 * （§15 G 裁定：内建优先，不双跑自研日任务）；async executor 线程池 4、重试 3（§15 H）。
 * 配置项白名单纪律（§8.3 E18）：只有上述契约签发参数，无 env 口。
 */
@Configuration
public class FlowEngineConfig {

    @Bean
    public ProcessEngineConfigurationConfigurer flowEngineConfigurer() {
        return configuration -> {
            SpringProcessEngineConfiguration cfg = configuration;
            // 引擎表自动建表（§9：Expand 前置 DDL 检查纳入真库冒烟；引擎自建自管）
            cfg.setDatabaseSchemaUpdate("true");
            // 执行历史：audit 级（ACT_HI_ACTINST 含步骤边界，§5.5）
            cfg.setHistoryLevel(HistoryLevel.AUDIT);
            // 30 天保留：引擎内建 history cleanup（唯一清理机制，不双跑）
            cfg.setEnableHistoryCleaning(true);
            cfg.setCleanInstancesEndedAfter(Duration.ofDays(FlowEngineConstants.HISTORY_RETENTION_DAYS));
            // 资源纪律：async executor 线程池 4 + 失败重试 3（§15 H/D 代码常量）
            cfg.setAsyncExecutorCorePoolSize(FlowEngineConstants.ASYNC_EXECUTOR_THREADS);
            cfg.setAsyncExecutorMaxPoolSize(FlowEngineConstants.ASYNC_EXECUTOR_THREADS);
            cfg.setAsyncExecutorNumberOfRetries(FlowEngineConstants.ASYNC_JOB_RETRIES);
            cfg.setAsyncExecutorActivate(true);
        };
    }
}
