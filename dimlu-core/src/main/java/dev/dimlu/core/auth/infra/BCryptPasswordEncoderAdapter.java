package dev.dimlu.core.auth.infra;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import dev.dimlu.core.auth.port.PasswordEncoder;

/** bcrypt 端口适配（§2 决策 2）：委托 spring-security-crypto，仅暴露 matches/encode 最小面。 */
public class BCryptPasswordEncoderAdapter implements PasswordEncoder {

    private final BCryptPasswordEncoder delegate;

    public BCryptPasswordEncoderAdapter(BCryptPasswordEncoder delegate) {
        this.delegate = delegate;
    }

    @Override
    public boolean matches(String rawPassword, String passwordHash) {
        return delegate.matches(rawPassword, passwordHash);
    }

    @Override
    public String encode(String rawPassword) {
        return delegate.encode(rawPassword);
    }
}
