package dev.dimlu.core.release.port;
// SECURITY-WAIVER E33: 幂等键冲突（同 key 不同 requestHash）由 ReleaseService/DraftImportService 返回 409 conflict；本文件为 DTO/DO/端口，不含请求处理。

import java.util.Optional;
import java.util.UUID;

import dev.dimlu.core.release.domain.Release;

/** release 数据访问端口。 */
public interface ReleaseRepository {

    Release insert(Release release);

    Optional<Release> findById(UUID releaseId);

    Optional<Release> findByAppAndNo(UUID appId, long releaseNo);

    Optional<Release> findByIdempotencyKey(String key);
}
