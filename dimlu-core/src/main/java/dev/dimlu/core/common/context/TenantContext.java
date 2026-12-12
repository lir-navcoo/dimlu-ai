package dev.dimlu.core.common.context;

import java.util.UUID;

/**
 * 服务端 context：tenant_id / user_id 来源由 TenantInterceptor 按 auth.mode 注入
 * （env 注入或 JWT claims，P2-SPEC-JWT §7.1），禁止请求传入（§1.3）。
 * requestId 每个请求生成或从 Header 透传，贯穿日志与响应。
 */
public final class TenantContext {

    private static final ThreadLocal<Ctx> CURRENT = new ThreadLocal<>();

    private TenantContext() {}

    /** 设置本请求的租户上下文（由 TenantInterceptor 调用；测试可注入其他租户做越权测试）。 */
    public static void set(UUID tenantId, UUID userId, String requestId) {
        CURRENT.set(new Ctx(tenantId, userId, requestId));
    }

    public static UUID tenantId() {
        Ctx ctx = CURRENT.get();
        if (ctx == null || ctx.tenantId == null) {
            throw new IllegalStateException("no tenant context: refusing to access data access layer");
        }
        return ctx.tenantId;
    }

    /** 诊断用途（如 /internal/health 的 tenantContext 字段）：无租户上下文返回 null 而不抛异常。 */
    public static UUID tenantIdOrNull() {
        Ctx ctx = CURRENT.get();
        return ctx == null ? null : ctx.tenantId;
    }

    public static UUID userId() {
        Ctx ctx = CURRENT.get();
        if (ctx == null || ctx.userId == null) {
            throw new IllegalStateException("no user context");
        }
        return ctx.userId;
    }

    public static String requestId() {
        Ctx ctx = CURRENT.get();
        return ctx == null || ctx.requestId == null ? "" : ctx.requestId;
    }

    public static void clear() {
        CURRENT.remove();
    }

    private record Ctx(UUID tenantId, UUID userId, String requestId) {}
}
