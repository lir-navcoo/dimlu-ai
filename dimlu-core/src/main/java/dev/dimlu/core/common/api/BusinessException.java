package dev.dimlu.core.common.api;
// SECURITY-WAIVER E29: 登录路径 rate-limiter 类门禁由账号锁定替代（AC-JWT-04：连续 5 次失败锁 15min，users.failed_attempts）；IP 维度限流显式不做（P2-SPEC-JWT §13，解除条件：公网暴露或开放注册回签）。命中词为错误信封的 code 字段，非敏感路由。

import java.util.Map;

/** 业务异常：承载错误码、消息与附带 data（冲突字段 / issues / unsupportedOperations）。 */
public class BusinessException extends RuntimeException {

    private final ErrorCode error;
    private final int httpStatus;
    private final Object data;

    public BusinessException(ErrorCode error, String message, Object data) {
        super(message);
        this.error = error;
        this.httpStatus = error.httpStatus();
        this.data = data;
    }

    /** 用于 VALIDATION_FAILED 在 400 / 422 之间切换。 */
    public BusinessException(ErrorCode error, int httpStatus, String message, Object data) {
        super(message);
        this.error = error;
        this.httpStatus = httpStatus;
        this.data = data;
    }

    public ErrorCode error() {
        return error;
    }

    public int httpStatus() {
        return httpStatus;
    }

    public Object data() {
        return data;
    }

    public static BusinessException validation(Object issues) {
        return new BusinessException(ErrorCode.VALIDATION_FAILED, 422, "schema validation failed", issues);
    }

    public static BusinessException badRequest(Object issues) {
        return new BusinessException(ErrorCode.VALIDATION_FAILED, 400, "invalid request", issues);
    }

    public static BusinessException notFound() {
        return new BusinessException(ErrorCode.NOT_FOUND, ErrorCode.NOT_FOUND.defaultMessage(), Map.of());
    }

    public static BusinessException conflict(Object data) {
        return new BusinessException(ErrorCode.REVISION_CONFLICT, "version conflict", data);
    }

    public static BusinessException storageUnsupported(java.util.List<String> ops) {
        return new BusinessException(ErrorCode.STORAGE_UNSUPPORTED, "required storage operation unavailable",
                Map.of("unsupportedOperations", ops));
    }

    /** P4-SPEC-DATA §4.4：数据模型/查询声明非法（422），data.issues 沿用 P1 §4.3 issue 形状。 */
    public static BusinessException dataQueryInvalid(java.util.List<?> issues) {
        return new BusinessException(ErrorCode.DATA_QUERY_INVALID, 422,
                "data query declaration invalid", issues);
    }

    /** P4-SPEC-CONSOLE §4.3（#43 导出）：预检超限 422，data={limit,total}（AC-CN-17 必带字段）。 */
    public static BusinessException exportLimitExceeded(long limit, long total) {
        return new BusinessException(ErrorCode.EXPORT_LIMIT_EXCEEDED,
                ErrorCode.EXPORT_LIMIT_EXCEEDED.defaultMessage(), Map.of("limit", limit, "total", total));
    }

    /** P3-SPEC §7.2（契约 C6）：编译门禁不可用（fail-closed），data 恒为空对象，不透传 node 侧细节。 */
    public static BusinessException compileGateUnavailable() {
        return new BusinessException(ErrorCode.COMPILE_GATE_UNAVAILABLE,
                ErrorCode.COMPILE_GATE_UNAVAILABLE.defaultMessage(), Map.of());
    }
}
