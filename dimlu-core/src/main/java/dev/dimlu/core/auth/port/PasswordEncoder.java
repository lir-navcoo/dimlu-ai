package dev.dimlu.core.auth.port;

/** 密码校验端口（§2 决策 2：bcrypt cost 12）。生产实现为 spring-security-crypto BCryptPasswordEncoder。 */
public interface PasswordEncoder {

    boolean matches(String rawPassword, String passwordHash);

    /** 仅用于防时序均衡的哑哈希生成；无注册端点（§13），不用于创建用户。 */
    String encode(String rawPassword);
}
