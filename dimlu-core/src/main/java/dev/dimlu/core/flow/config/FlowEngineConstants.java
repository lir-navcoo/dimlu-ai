package dev.dimlu.core.flow.config;

/**
 * C3 编排引擎契约常量（P4-SPEC-ORCHESTRATION §15 H 裁定：代码常量纪律，零新增 env）。
 * 全部取值来自契约签发表：§7.2 限流 / §8.2 载荷 / §4.2 循环 / §10.4 资源 / §5.5 保留。
 */
public final class FlowEngineConstants {

    private FlowEngineConstants() {}

    /** async executor 线程池上限（§5.1/§15 H：4，防流程风暴挤占 HTTP 线程池）。 */
    public static final int ASYNC_EXECUTOR_THREADS = 4;

    /** app 级未完成实例配额（§8.2 攻击面登记：64KB×高并发打满引擎的封顶之一）。 */
    public static final int APP_RUNNING_INSTANCE_QUOTA = 500;

    /** async job 失败重试次数（引擎退避由引擎原生决定；§0.2 引擎参数：重试 3 次）。 */
    public static final int ASYNC_JOB_RETRIES = 3;

    /** 执行历史保留天数（§5.5：30 天，主理人裁定值；引擎内建 history cleanup，§15 G）。 */
    public static final int HISTORY_RETENTION_DAYS = 30;

    /** 手动触发限流：10/min/user（§7.2 #28）。scope 枚举扩值（E15 知会）。 */
    public static final int MANUAL_RUNS_PER_MINUTE = 10;
    public static final String RATE_SCOPE_FLOW_MANUAL = "flow-manual";

    /** Webhook 入站限流：30/min/hook（§8.2）。 */
    public static final int WEBHOOK_CALLS_PER_MINUTE = 30;
    public static final String RATE_SCOPE_FLOW_WEBHOOK = "flow-webhook";

    /** Webhook 载荷上限（§8.2）：body ≤64KB、JSON depth ≤5、必须是 object。 */
    public static final int WEBHOOK_PAYLOAD_MAX_BYTES = 64 * 1024;
    public static final int WEBHOOK_PAYLOAD_MAX_DEPTH = 5;

    /** forEach 行数上限（§4.2/§15 F：>100 → run 失败指名，不静默截断）。 */
    public static final int FOR_EACH_MAX_ITEMS = 100;

    /** 查询步骤结果变量保留行数上限（§5.5 敏感内容纪律：变量只存摘要与有限行集）。 */
    public static final int QUERY_VARIABLE_MAX_ROWS = 100;

    /** notifyWebhook 请求体上限（P4-SPEC-INTEGRATION §4.2：16KB 编译期校验 + 运行期兜底）。 */
    public static final int WEBHOOK_BODY_MAX_BYTES = 16 * 1024;

    /** notifyWebhook 响应体上限（§4.2：≤64KB 丢弃不存，只记 status 到流程摘要，E16）。 */
    public static final int WEBHOOK_RESPONSE_MAX_BYTES = 64 * 1024;
}
