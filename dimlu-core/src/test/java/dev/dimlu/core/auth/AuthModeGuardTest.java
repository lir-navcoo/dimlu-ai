package dev.dimlu.core.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.BindException;

import dev.dimlu.core.common.config.AuthModeGuard;
import dev.dimlu.core.common.config.DimluProperties;

/** 认证模式 fail-fast 矩阵（P2-SPEC-JWT §7.3 / AC-JWT-17/18/22）。 */
class AuthModeGuardTest {

    private static final String VALID_SECRET =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();

    private static DimluProperties props(String mode, UUID tenantId, UUID userId, String jwtSecret) {
        DimluProperties p = new DimluProperties();
        p.setTenantId(tenantId);
        p.setUserId(userId);
        p.getAuth().setMode(mode);
        p.getAuth().setJwtSecret(jwtSecret);
        return p;
    }

    // ---- AC-JWT-17：jwt 模式密钥缺失/熵不足 -> 启动失败指名，不回显值、不生成默认值 ----

    @Test
    void jwtModeRequiresSecretOfAtLeast32Bytes() {
        assertThatThrownBy(() -> new AuthModeGuard(props("jwt", null, null, null)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DIMLU_P2_JWT_SECRET");
        assertThatThrownBy(() -> new AuthModeGuard(props("jwt", null, null, "short-secret")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DIMLU_P2_JWT_SECRET");
        // 31 字节：熵不足即失败
        assertThatThrownBy(() -> new AuthModeGuard(props("jwt", null, null, "a".repeat(31))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DIMLU_P2_JWT_SECRET");
        // 失败信息不回显密钥值
        assertThatThrownBy(() -> new AuthModeGuard(props("jwt", null, null, "a".repeat(31))))
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("a".repeat(31)));
    }

    // ---- AC-JWT-18：jwt 模式下设置 tenant/user env -> 启动失败指名（防双权威）----

    @Test
    void jwtModeForbidsEnvInjection() {
        assertThatThrownBy(() -> new AuthModeGuard(props("jwt", TENANT, null, VALID_SECRET)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DIMLU_P1_TENANT_ID").hasMessageContaining("双权威");
        assertThatThrownBy(() -> new AuthModeGuard(props("jwt", null, USER, VALID_SECRET)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DIMLU_P1_USER_ID");
        assertThatThrownBy(() -> new AuthModeGuard(props("jwt", TENANT, USER, VALID_SECRET)))
                .isInstanceOf(IllegalStateException.class);
    }

    // ---- mode 取值非法 -> 启动失败指名字段 ----

    @Test
    void invalidModeValueFailsFastNamingField() {
        assertThatThrownBy(() -> new AuthModeGuard(props("banana", null, null, VALID_SECRET)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("dimlu.auth.mode");
    }

    // ---- P5 env 退役：mode=env 启动失败（P5-SPEC-ENV-RETIREMENT）----

    @Test
    void retiredEnvModeFailsFast() {
        assertThatThrownBy(() -> new AuthModeGuard(props("env", TENANT, USER, null)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("dimlu.auth.mode")
                .hasMessageContaining("env 模式已退役");
    }

    @Test
    void jwtModeResolvesSecret() {
        AuthModeGuard guard = new AuthModeGuard(props("jwt", null, null, VALID_SECRET));
        assertThat(guard.mode()).isEqualTo(AuthModeGuard.Mode.JWT);
        assertThat(guard.jwtSecret()).isEqualTo(VALID_SECRET);
    }

    /** 绑定行为证据：application.yml 缺省空串占位符 -> 非空串校验仍走守卫（见 ConfigBindingJwtModeTest）。 */
    @Test
    void bindingPlaceholderNote() {
        // 说明性占位：真正的空串绑定由 Spring Boot binder 完成（ConfigBindingJwtModeTest 全链路验证）
        assertThat(BindException.class).isNotNull();
    }
}
