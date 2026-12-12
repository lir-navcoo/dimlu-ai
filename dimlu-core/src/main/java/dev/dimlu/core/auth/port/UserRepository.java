package dev.dimlu.core.auth.port;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import dev.dimlu.core.auth.domain.ActiveTenantUser;
import dev.dimlu.core.auth.domain.AuthUser;

/** 用户数据访问端口。users 不在 TenantLineConfig.TENANT_TABLES（§3.5 坑 1）：登录发生在租户上下文建立前。 */
public interface UserRepository {

    Optional<AuthUser> findByUsername(String username);

    Optional<AuthUser> findById(UUID id);

    void recordFailedAttempt(UUID userId);

    void resetFailures(UUID userId);

    /** jwt 模式启动探针租户来源（§7.5）：每租户任一 active 用户；无租户上下文可直查。 */
    List<ActiveTenantUser> findActiveUsersByTenant();
}
