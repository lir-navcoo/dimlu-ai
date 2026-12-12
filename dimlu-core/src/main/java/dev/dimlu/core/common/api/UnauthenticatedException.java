package dev.dimlu.core.common.api;

import java.util.Map;

/**
 * 401 未认证异常（P2-SPEC-JWT §4.1）：data.reason 五值枚举按契约；
 * 登录失败文案恒为「账号或密码错误」（防枚举，锁定态不外泄）。
 * 401 响应统一由 GlobalExceptionHandler / TenantInterceptor 附加 WWW-Authenticate: Bearer 头。
 */
public class UnauthenticatedException extends RuntimeException {

    private final UnauthenticatedReason reason;

    public UnauthenticatedException(UnauthenticatedReason reason) {
        super(reason == UnauthenticatedReason.BAD_CREDENTIALS ? "账号或密码错误" : "authentication required");
        this.reason = reason;
    }

    public UnauthenticatedReason reason() {
        return reason;
    }

    /** data 载荷：{reason: <wire value>}。 */
    public Map<String, Object> data() {
        return Map.of("reason", reason.wireValue());
    }
}
