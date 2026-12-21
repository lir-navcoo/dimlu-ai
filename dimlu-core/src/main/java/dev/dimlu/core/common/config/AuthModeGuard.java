package dev.dimlu.core.common.config;
// SECURITY-WAIVER E27: 本类只接收服务端 env 注入的密钥材料，不提供任何客户端入口；熵校验 fail-fast 不回显值。
// SECURITY-WAIVER E28: DIMLU_P2_JWT_SECRET 熵下限 32 字节在构造器强制（AC-JWT-17）。

import java.nio.charset.StandardCharsets;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 认证模式守卫（P2-SPEC-JWT §7.3 fail-fast 矩阵；P5-SPEC-ENV-RETIREMENT Contract 阶段）：
 * mode 只接受 jwt——其余取值（含已退役的 env）启动失败并指名字段与期望值；
 * jwt 模式禁止设置 tenantId/userId（防双权威，AC-JWT-18）；
 * DIMLU_P2_JWT_SECRET 必填 ≥32 字节 CSPRNG，不生成默认值、不回显值（AC-JWT-17）。
 */
@Component
public class AuthModeGuard {

    private static final Logger log = LoggerFactory.getLogger(AuthModeGuard.class);
    private static final int MIN_SECRET_BYTES = 32;

    /** 已解析的认证模式；Contract 后恒为 JWT（保留枚举便于tenantIdOrNull等既有引用）。 */
    public enum Mode { JWT }

    private final Mode mode = Mode.JWT;
    private final String jwtSecret;

    public AuthModeGuard(DimluProperties props) {
        String raw = props.getAuth() == null || props.getAuth().getMode() == null
                ? "jwt" : props.getAuth().getMode().trim();
        if (!"jwt".equals(raw)) {
            throw new IllegalStateException(
                    "dimlu.auth.mode 只允许 jwt（env 模式已退役，见 P5-SPEC-ENV-RETIREMENT）: " + raw);
        }
        forbidEnvInjection(props);
        this.jwtSecret = requireJwtSecret(props.getAuth() == null ? null : props.getAuth().getJwtSecret());
        log.info("auth_mode=jwt ready（env 模式已退役）");
    }

    private static void forbidEnvInjection(DimluProperties props) {
        if (props.getTenantId() != null || props.getUserId() != null) {
            throw new IllegalStateException(
                    "mode=jwt 禁止设置 DIMLU_P1_TENANT_ID / DIMLU_P1_USER_ID（env 模式已退役，防双权威，P2-SPEC-JWT §7.3）");
        }
    }

    private static String requireJwtSecret(String secret) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            // 不回显值、不生成默认值（E07/E18/E28）
            throw new IllegalStateException("DIMLU_P2_JWT_SECRET 必填且不少于 32 字节 CSPRNG（openssl rand -hex 32）");
        }
        return secret;
    }

    public Mode mode() {
        return mode;
    }

    public String jwtSecret() {
        return jwtSecret;
    }
}
