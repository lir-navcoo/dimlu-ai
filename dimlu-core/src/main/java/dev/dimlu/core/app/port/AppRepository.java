package dev.dimlu.core.app.port;

import java.util.Optional;
import java.util.UUID;

import dev.dimlu.core.app.domain.App;

/** app 数据访问端口（由 infra 实现；租户条件由 MyBatis-Plus 拦截器统一注入）。 */
public interface AppRepository {

    App insert(App app);

    Optional<App> findByAppKey(String appKey);

    Optional<App> findById(UUID appId);

    /** 同事务行锁分配 revision_no（§5.2）。返回自增后的 revision_seq。 */
    long nextRevisionNo(UUID appId);

    /** 同事务行锁分配 release_no（§5.2）。返回自增后的 release_seq。 */
    long nextReleaseNo(UUID appId);
}
