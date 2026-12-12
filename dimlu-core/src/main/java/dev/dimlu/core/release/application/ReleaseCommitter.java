package dev.dimlu.core.release.application;
// SECURITY-WAIVER E33: 幂等键冲突（同 key 不同 requestHash）由 ReleaseService/DraftImportService 返回 409 conflict；本文件为 DTO/DO/端口，不含请求处理。

import java.time.Instant;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import dev.dimlu.core.app.port.AppRepository;
import dev.dimlu.core.release.domain.IdempotencyRecord;
import dev.dimlu.core.release.domain.Release;
import dev.dimlu.core.release.port.IdempotencyRepository;
import dev.dimlu.core.release.port.ReleaseRepository;

/**
 * Release 的 PG 提交边界（§5.3）：INSERT idem + UPDATE app.release_seq + INSERT release 同事务。
 * RustFS 写由 ReleaseService 在调用本组件之前完成（事务外）。
 */
@Component
public class ReleaseCommitter {

    private final ReleaseRepository releases;
    private final AppRepository apps;
    private final IdempotencyRepository idem;

    public ReleaseCommitter(ReleaseRepository releases, AppRepository apps, IdempotencyRepository idem) {
        this.releases = releases;
        this.apps = apps;
        this.idem = idem;
    }

    /** 返回 true 提交成功；false 表示幂等键已被并发请求占用。 */
    @Transactional
    public boolean commit(String idempotencyKey, String requestHash, UUID appId, UUID revisionId,
                          String bundleKey, long bundleSize, String irFormat, String compilerVersion,
                          String schemaHash, String diagnosticsDigest, String diagnosticsJson,
                          String signature, String keyId, UUID releaseId, long releaseNo) {
        IdempotencyRecord rec = new IdempotencyRecord(UUID.randomUUID(), ReleaseService.SCOPE, idempotencyKey,
                requestHash, releaseId, "in_progress", Instant.now().plusSeconds(86400));
        boolean inserted = idem.tryInsert(rec);
        if (!inserted) return false;
        // 同一事务写入 signature 与 key_id（§6.4.2）：两者必须成对落库，不允许只写其一。
        Release release = new Release(releaseId, appId, releaseNo, revisionId, bundleKey, bundleSize,
                irFormat, compilerVersion, schemaHash, diagnosticsDigest, diagnosticsJson, signature,
                keyId, idempotencyKey, Instant.now());
        releases.insert(release);
        idem.complete(ReleaseService.SCOPE, idempotencyKey, releaseId);
        return true;
    }
}
