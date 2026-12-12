package dev.dimlu.core.auth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import dev.dimlu.core.common.config.AuthModeGuard;

/**
 * jwt 模式全链路装配冒烟（P2-SPEC-JWT §7.3）：
 * application.yml 的 DIMLU_P1_TENANT_ID/DIMLU_P1_USER_ID 缺省空串占位符绑定 null，
 * jwt 模式下 AuthModeGuard 放行（AC-JWT-18 反向证据）；tenant/user 存在时守卫拒绝启动
 * （AuthModeGuardTest 单元覆盖）。
 */
@SpringBootTest(properties = {
        "dimlu.auth.mode=jwt",
        "dimlu.tenant-id=",
        "dimlu.user-id=",
        "dimlu.auth.jwt-secret=0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
})
@ActiveProfiles("test")
class ConfigBindingJwtModeTest {

    @Autowired AuthModeGuard guard;

    @Test
    void jwtModeBootsWithEmptyEnvPlaceholders() {
        assertThat(guard.mode()).isEqualTo(AuthModeGuard.Mode.JWT);
        assertThat(guard.jwtSecret()).isNotBlank();
    }
}
