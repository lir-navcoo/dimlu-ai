package dev.dimlu.core.common.context;

import java.util.UUID;

/**
 * 服务端 context：tenant_id / user_id / role 来源由 TenantInterceptor 按 auth.mode 注入
 * （env 注入、JWT claims 或 API Key，P2-SPEC-JWT §7.1 / P4-SPEC §4.3 / P4-SPEC-RBAC §6.1），
 * 禁止请求传入（§1.3）。requestId 每个请求生成或从 Header 透传，贯穿日志与响应。
 *
 * <p>P4 三态扩展（P4-SPEC §4.3/§8.4）：key 态 userId = apiKeyId（归属列同列同格式，零 schema 变更，
 * 见 P4-SPEC §17 实现注记 N-1），subject = "ak:&lt;keyId&gt;"（日志/审计的主体标识）。
 * 用户态 subject = userId 字符串；无凭据 subject 为 null。
 *
 * <p>P4-B5 RBAC 扩展（P4-SPEC-RBAC §6.1）：用户态 jwt 模式注入租户级 role claim
 * （仅 TenantInterceptor 从验证后的 JWT 写入，其他任何代码不得设置——角色字面量
 * 纪律见 RoleAuthorizer 单点）；env 态 / key 态 / 流程态 role 恒为 null，
 * 角色判定由 RoleAuthorizer 直通（§7.1/§7.4）。
 */
public final class TenantContext {

    /** key 态主体前缀（P4-SPEC §3.2/§4.3 契约值）；下游按 subject 判定 key 态。 */
    public static final String API_KEY_SUBJECT_PREFIX = "ak:";

    private static final ThreadLocal<Ctx> CURRENT = new ThreadLocal<>();

    private TenantContext() {}

    /** 设置本请求的租户上下文（由 TenantInterceptor 调用；测试可注入其他租户做越权测试）。 */
    public static void set(UUID tenantId, UUID userId, String requestId) {
        set(tenantId, userId, null, requestId);
    }

    /** 用户态注入入口（P4-SPEC-RBAC §6.1）：role = 验证后的租户级角色 claim（env/key 态传 null）。 */
    public static void set(UUID tenantId, UUID userId, String role, String requestId) {
        CURRENT.set(new Ctx(tenantId, userId,
                userId == null ? null : userId.toString(), requestId, role));
    }

    /** key 态注入入口（P4-SPEC §4.3）：userId 落 apiKeyId（归属列同列同格式），subject 落 "ak:&lt;keyId&gt;"。 */
    public static void setForApiKey(UUID tenantId, UUID apiKeyId, String requestId) {
        CURRENT.set(new Ctx(tenantId, apiKeyId,
                API_KEY_SUBJECT_PREFIX + apiKeyId, requestId, null));
    }

    /** 流程执行上下文注入入口（P4-SPEC-ORCHESTRATION §5.4）：无 userId（不引入第四凭据形态），
     *  subject = "flow:&lt;flowId&gt;:&lt;runId&gt;"（引擎线程内 delegate 执行的审计主体）。 */
    public static final String FLOW_SUBJECT_PREFIX = "flow:";

    public static void setForFlow(UUID tenantId, String flowId, String processInstanceId, String requestId) {
        CURRENT.set(new Ctx(tenantId, null,
                FLOW_SUBJECT_PREFIX + flowId + ":" + processInstanceId, requestId, null));
    }

    /** 流程执行等无 userId 场景的显式恢复入口：subject 原样保留（DataQueryService 异步传播同源）。 */
    public static void setFull(UUID tenantId, UUID userId, String subject, String requestId) {
        CURRENT.set(new Ctx(tenantId, userId, subject, requestId, null));
    }

    /** 无 user 上下文返回 null 而不抛异常（流程执行链路：data_rows 无归属列，§5.4）。 */
    public static UUID userIdOrNull() {
        Ctx ctx = CURRENT.get();
        return ctx == null ? null : ctx.userId;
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

    /** 本请求主体标识（用户态 = userId 字符串；key 态 = "ak:&lt;keyId&gt;"；无凭据 = null）。 */
    public static String subjectOrNull() {
        Ctx ctx = CURRENT.get();
        return ctx == null ? null : ctx.subject;
    }

    /** key 态判定：subject 以 "ak:" 打头（P4-SPEC §4.3）。 */
    public static boolean isApiKeyState() {
        String subject = subjectOrNull();
        return subject != null && subject.startsWith(API_KEY_SUBJECT_PREFIX);
    }

    /** key 态主体的 apiKeyId；非 key 态返回 null。主体由拦截器服务端生成，形态用正则前置校验（不走异常控制流）。 */
    public static UUID apiKeyIdOrNull() {
        String subject = subjectOrNull();
        if (subject == null || !subject.startsWith(API_KEY_SUBJECT_PREFIX)) return null;
        String raw = subject.substring(API_KEY_SUBJECT_PREFIX.length());
        return UUID_SHAPE.matcher(raw).matches() ? UUID.fromString(raw) : null;
    }

    /**
     * 本请求租户级角色（P4-SPEC-RBAC §6.1：仅 jwt 用户态由拦截器从验证后的 role claim 注入）；
     * env / key / 流程 / 无凭据态恒为 null（角色判定由 RoleAuthorizer 内部按态分派，§7）。
     * 唯一消费方 = RoleAuthorizer（§5.3 单点纪律）；其余代码读取角色字面量即 P1 违规。
     */
    public static String roleOrNull() {
        Ctx ctx = CURRENT.get();
        return ctx == null ? null : ctx.role;
    }

    public static String requestId() {
        Ctx ctx = CURRENT.get();
        return ctx == null || ctx.requestId == null ? "" : ctx.requestId;
    }

    public static void clear() {
        CURRENT.remove();
    }

    private static final java.util.regex.Pattern UUID_SHAPE = java.util.regex.Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    private record Ctx(UUID tenantId, UUID userId, String subject, String requestId, String role) {}
}
