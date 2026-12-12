package dev.dimlu.core.common.config;
// SECURITY-WAIVER E27: 本类只接收服务端 env 注入的密钥材料，不提供任何客户端入口；熵校验 fail-fast 不回显值。
// SECURITY-WAIVER E28: DIMLU_P2_JWT_SECRET 熵下限 32 字节在构造器强制（AC-JWT-17）。

import java.nio.charset.StandardCharsets;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 认证模式守卫（P2-SPEC-JWT §7.3 fail-fast 矩阵，AC-JWT-17/18）：
 * mode 取值 ∉ {env, jwt} -> 启动失败指名字段；
 * mode=env：DIMLU_P1_TENANT_ID/USER_ID 必填（P1 AC-17 语义不变），并输出弃用告警（AC-JWT-22）；
 * mode=jwt：tenant/user env 禁止设置（防双权威，AC-JWT-18）；DIMLU_P2_JWT_SECRET 必填 ≥32 字节，
 * 不生成默认值、不回显值（AC-JWT-17）。
 */
@Component
public class AuthModeGuard {

    private static final Logger log = LoggerFactory.getLogger(AuthModeGuard.class);
    private static final int MIN_SECRET_BYTES = 32;

    /** 已解析的认证模式；TenantInterceptor 按此分派（§7.1 只换注入来源）。 */
    public enum Mode { ENV, JWT }

    private Mode mode;
    /** jwt 模式下的密钥材料；env 模式恒为 null（JWT 编解码诚实不可用）。 */
    private String jwtSecret;

    public AuthModeGuard(DimluProperties props) {
        String raw = props.getAuth() == null || props.getAuth().getMode() == null
                ? "env" : props.getAuth().getMode().trim();
        switch (raw) {
            case "env" -> {
                this.mode = Mode.ENV;
                requireEnvInjection(props);
                log.warn("dimlu.auth.mode=env 已弃用（P1 §1.3 显式风险）；P3 将移除 env 模式与 "
                        + "DIMLU_P1_TENANT_ID/DIMLU_P1_USER_ID，退役计划见 P2-SPEC-JWT §7.2");
            }
            case "jwt" -> {
                this.mode = Mode.JWT;
                forbidEnvInjection(props);
                this.jwtSecret = requireJwtSecret(props.getAuth() == null ? null : props.getAuth().getJwtSecret());
            }
            default -> throw new IllegalStateException(
                    "dimlu.auth.mode 取值非法（只允许 env 或 jwt）: dimlu.auth.mode");
        }
    }

    private static void requireEnvInjection(DimluProperties props) {
        if (props.getTenantId() == null) {
            throw new IllegalStateException("mode=env 要求 DIMLU_P1_TENANT_ID 必填（P1 AC-17）");
        }
        if (props.getUserId() == null) {
            throw new IllegalStateException("mode=env 要求 DIMLU_P1_USER_ID 必填（P1 AC-17）");
        }
    }

    private static void forbidEnvInjection(DimluProperties props) {
        if (props.getTenantId() != null || props.getUserId() != null) {
            throw new IllegalStateException(
                    "mode=jwt 禁止设置 DIMLU_P1_TENANT_ID / DIMLU_P1_USER_ID（防双权威降级歧义，P2-SPEC-JWT §7.3）");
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

    /** jwt 模式下返回密钥材料；env 模式返回 null（JWT 编解码不可用，调用方需先判 mode）。 */
    public String jwtSecret() {
        return jwtSecret;
    }
}
