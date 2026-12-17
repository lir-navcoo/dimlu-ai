package dev.dimlu.core.common.api;

/** 全量错误码（P1-SPEC.md §4.3）。code 为字符串，HTTP 状态由错误码决定。 */
public enum ErrorCode {

    VALIDATION_FAILED(400, "请求或 schema 不合法"),
    UNAUTHENTICATED(401, "未认证"),
    // P4-SPEC-RBAC §6.3（契约锁定版）：已认证用户态请求但 effective role 不含所需权限点（含
    // membership 不足）；data={permission}，不含角色名/membership 状态；与 404 精确二分
    // （跨租户仍 404 防探测，租户内不足才 403）。
    FORBIDDEN(403, "当前角色无此操作权限"),
    NOT_FOUND(404, "资源不存在或不属于当前租户"),
    REVISION_CONFLICT(409, "版本冲突或幂等键重放体不同"),
    STORAGE_UNSUPPORTED(503, "对象存储必需操作不可用"),
    // P4-SPEC-DATA §4.4：数据模型/查询声明非法（422）；data={issues:[{path,code,message}]}
    DATA_QUERY_INVALID(422, "数据模型或查询声明不合法"),
    // P4-SPEC-CONSOLE §4.3（#43 导出）：预检计数超上限（422），data={limit,total}；
    // 显式失败纪律——不流半截，拒绝发生在任何字节写出之前（AC-CN-17）。
    EXPORT_LIMIT_EXCEEDED(422, "导出行数超上限"),
    // P4-SPEC §4.4（契约 C5）：key 维度读写分设限流超限（429），data={limit,resetAt,scope}；
    // 响应由 ApiKeyOpenApiGate 写出并附带 Retry-After 头（E38，resetAt 到窗口边界）。
    RATE_LIMITED(429, "rate limit exceeded"),
    // P3-SPEC §7.2（契约 C6）：fail-closed——node 编译服务不可达/超时/非 200/契约违约，
    // 拒绝冻结与发布，绝不静默降级 structural；message 固定文案，不透传 node 侧细节。
    COMPILE_GATE_UNAVAILABLE(503, "编译门禁服务不可用，冻结与发布已拒绝"),
    INTERNAL_ERROR(500, "内部错误");

    private final int httpStatus;
    private final String defaultMessage;

    ErrorCode(int httpStatus, String defaultMessage) {
        this.httpStatus = httpStatus;
        this.defaultMessage = defaultMessage;
    }

    public int httpStatus() {
        return httpStatus;
    }

    public String defaultMessage() {
        return defaultMessage;
    }
}
