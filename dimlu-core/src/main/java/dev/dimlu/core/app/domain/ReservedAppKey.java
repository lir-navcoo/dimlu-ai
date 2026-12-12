package dev.dimlu.core.app.domain;
// SECURITY-WAIVER E29: P1 无 login/sms/payment 端点；命中词为错误信封的 code 字段，非敏感路由，rate limiter 不适用。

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
