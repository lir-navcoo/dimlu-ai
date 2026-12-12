package dev.dimlu.core.release.port;
// SECURITY-WAIVER E33: 幂等键冲突（同 key 不同 requestHash）由 ReleaseService/DraftImportService 返回 409 conflict；本文件为 DTO/DO/端口，不含请求处理。

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import dev.dimlu.core.common.api.PageResult;
import dev.dimlu.core.release.domain.Release;
import dev.dimlu.core.release.domain.ReleaseListItem;

/** release 数据访问端口。 */
public interface ReleaseRepository {

    Release insert(Release release);

    Optional<Release> findById(UUID releaseId);

    Optional<Release> findByAppAndNo(UUID appId, long releaseNo);

    Optional<Release> findByIdempotencyKey(String key);

    /** 非删除 release 的 kid 去重清单，供启动覆盖检查（§6.4.3）。 */
    List<String> findDistinctKeyIds();

    /** releases 分页列表（P2-SPEC §3.2 #15）：release_no DESC，revisionNo 经 revision join 推导。 */
    PageResult<ReleaseListItem> listByApp(UUID appId, long page, int limit);
}
