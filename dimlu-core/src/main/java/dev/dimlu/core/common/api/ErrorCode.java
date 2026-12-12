package dev.dimlu.core.common.api;

/** 全量错误码（P1-SPEC.md §4.3）。code 为字符串，HTTP 状态由错误码决定。 */
public enum ErrorCode {

    VALIDATION_FAILED(400, "请求或 schema 不合法"),
    UNAUTHENTICATED(401, "未认证"),
    NOT_FOUND(404, "资源不存在或不属于当前租户"),
    REVISION_CONFLICT(409, "版本冲突或幂等键重放体不同"),
    STORAGE_UNSUPPORTED(503, "对象存储必需操作不可用"),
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
