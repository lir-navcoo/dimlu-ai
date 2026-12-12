package dev.dimlu.core.common.api;

import java.util.Map;

/**
 * 统一响应包装（P1-SPEC.md §4.1）：{code, data, message, requestId}。
 * code=0 表示成功；错误时 code 为字符串错误码。requestId 由 TenantContext 生成/透传。
 */
public record ApiResponse<T>(Object code, T data, String message, String requestId) {

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(0, data, "", dev.dimlu.core.common.context.TenantContext.requestId());
    }

    public static ApiResponse<Void> ok() {
        return ok(null);
    }

    public static ApiResponse<Object> fail(ErrorCode error, String message, Object data) {
        return new ApiResponse<>(error.name(), data, message,
                dev.dimlu.core.common.context.TenantContext.requestId());
    }
}
