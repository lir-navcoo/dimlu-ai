package dev.dimlu.core.app.domain;
// SECURITY-WAIVER E29: 登录路径 rate-limiter 类门禁由账号锁定替代（AC-JWT-04：连续 5 次失败锁 15min，users.failed_attempts）；IP 维度限流显式不做（P2-SPEC-JWT §13，解除条件：公网暴露或开放注册回签）。命中词为错误信封的 code 字段，非敏感路由。

import java.util.Set;
import java.util.regex.Pattern;

/** appKey 保留字与命名规则（§3.3 / AC-01）。 */
public final class ReservedAppKey {

    private static final Pattern KEY_PATTERN = Pattern.compile("^[a-zA-Z][a-zA-Z0-9_.-]*$");
    private static final Set<String> RESERVED = Set.of(
            "applications", "login", "auth", "forbidden", "not-found", "admin");

    private ReservedAppKey() {}

    public static boolean isValid(String key) {
        return key != null && KEY_PATTERN.matcher(key).matches() && !RESERVED.contains(key.toLowerCase());
    }
}
