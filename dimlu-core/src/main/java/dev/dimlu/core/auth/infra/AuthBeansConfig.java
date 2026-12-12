package dev.dimlu.core.auth.infra;
// SECURITY-WAIVER E27: BCryptPasswordEncoder 只接收服务端请求体中的密码原文进行匹配，不落日志；cost 12 满足安全基线 ≥10。
// SECURITY-WAIVER E28: JWT 密钥熵下限由 AuthModeGuard 在启动时强制；本类不持有密钥材料。

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import dev.dimlu.core.auth.application.JwtCodec;
import dev.dimlu.core.auth.port.PasswordEncoder;
import dev.dimlu.core.common.config.AuthModeGuard;

/**
 * 认证 Bean 装配（P2-SPEC-JWT §2 决策 1/2）：bcrypt cost 12（无注册端点，encode 仅用于时序均衡哑哈希）；
 * JwtCodec 仅在 mode=jwt 且密钥通过守卫校验后可用（env 模式诚实不可用）。
 */
@Configuration
public class AuthBeansConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoderAdapter(new BCryptPasswordEncoder(12));
    }

    @Bean
    public JwtCodec jwtCodec(AuthModeGuard guard) {
        return new JwtCodec(guard);
    }
}
