package dev.dimlu.core.app.port;

import java.util.Optional;
import java.util.UUID;

import dev.dimlu.core.app.domain.App;
import dev.dimlu.core.app.domain.AppListItem;
import dev.dimlu.core.common.api.PageResult;

/** app 数据访问端口（由 infra 实现；租户条件由 MyBatis-Plus 拦截器统一注入）。 */
public interface AppRepository {

    App insert(App app);

    Optional<App> findByAppKey(String appKey);

    /** 只读未软删行：已删 app 与跨租户 app 统一表现为不存在（P2-SPEC §3.4）。 */
    Optional<App> findById(UUID appId);

    /** 目录列表（#12）：pageCount 已按当前用户 draft 实时推导。 */
    PageResult<AppListItem> list(String appKey, long page, int limit);

    /** 目录改名 CAS（#13）：version 不符返回 false，不静默覆盖。 */
    boolean casRename(UUID appId, long expectedVersion, String title);

    /** 软删 app（#14）：置 deleted_at；历史行不删。 */
    boolean softDelete(UUID appId);

    /** 同事务行锁分配 revision_no（§5.2）。返回自增后的 revision_seq。 */
    long nextRevisionNo(UUID appId);

    /** 同事务行锁分配 release_no（§5.2）。返回自增后的 release_seq。 */
    long nextReleaseNo(UUID appId);
}
