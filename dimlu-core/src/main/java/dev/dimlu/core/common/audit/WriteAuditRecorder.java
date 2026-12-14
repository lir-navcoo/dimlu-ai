package dev.dimlu.core.common.audit;

import java.util.UUID;

/**
 * 写审计端口（P4-SPEC §3.3 契约 C7 / AC-OA-11）：业务服务在写路径调用，
 * 实现方（apikey 模块）只在 key 态落 api_write_audit，用户态恒为 no-op（AC-OA-14 零行为变化）。
 * 成功路径由 @Transactional 服务方法内调用（审计与业务写同事务，E04）；
 * 被拒写（4xx/5xx）由全局异常处理器经 recordRejected 在独立事务补记（业务事务已回滚）。
 */
public interface WriteAuditRecorder {

    /**
     * 构造审计行：仅 key 态返回非 null（含 method/path/requestId 上下文解析）；
     * 用户态 / 无请求上下文返回 null（调用方直接透传给 insert，无需判空分支）。
     */
    ApiWriteAuditEntry entryOrNull(String resourceType, UUID resourceId, int statusCode);

    /** 落一行审计；null 入参为 no-op。供事务内调用（同事务原子）与跨层透传。 */
    void insert(ApiWriteAuditEntry entry);

    /** 成功路径便捷入口：entryOrNull + insert。 */
    default void recordSuccess(String resourceType, UUID resourceId, int statusCode) {
        insert(entryOrNull(resourceType, resourceId, statusCode));
    }

    /**
     * 被拒写补记（GlobalExceptionHandler 调用）：仅 key 态 + 写方法（POST/PUT/PATCH）落行，
     * resourceType/path 从当前请求解析；读操作与非 key 态恒 no-op（AC-OA-11）。
     */
    void recordRejected(int statusCode);

    /** 测试/兼容构造用 no-op 实现：恒不落审计（等价用户态行为）。 */
    WriteAuditRecorder NO_OP = new WriteAuditRecorder() {
        @Override public ApiWriteAuditEntry entryOrNull(String resourceType, UUID resourceId, int statusCode) {
            return null;
        }
        @Override public void insert(ApiWriteAuditEntry entry) { /* no-op */ }
        @Override public void recordRejected(int statusCode) { /* no-op */ }
    };
}
