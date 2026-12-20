package dev.dimlu.core.release.application;
// SECURITY-WAIVER E33: 幂等键冲突（同 key 不同 requestHash）由 ReleaseService/DraftImportService 返回 409 conflict；本文件为 DTO/DO/端口，不含请求处理。

import java.time.Instant;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import dev.dimlu.core.app.port.AppRepository;
import dev.dimlu.core.common.audit.ApiWriteAuditEntry;
import dev.dimlu.core.common.audit.WriteAuditRecorder;
import dev.dimlu.core.release.domain.IdempotencyRecord;
import dev.dimlu.core.release.domain.Release;
import dev.dimlu.core.release.port.IdempotencyRepository;
import dev.dimlu.core.release.port.ReleaseRepository;

/**
 * Release 的 PG 提交边界（§5.3）：INSERT idem + UPDATE app.release_seq + INSERT release 同事务；
 * P4 起写审计行也在此事务内原子落库（P4-SPEC §3.3 / AC-OA-11，null entry = 用户态 no-op）。
 * RustFS 写由 ReleaseService 在调用本组件之前完成（事务外）。
 */
@Component
public class ReleaseCommitter {

    private final ReleaseRepository releases;
    private final AppRepository apps;
    private final IdempotencyRepository idem;
    private final WriteAuditRecorder writeAuditRecorder;

    /** 测试兼容构造：不接写审计。 */
    public ReleaseCommitter(ReleaseRepository releases, AppRepository apps, IdempotencyRepository idem) {
        this(releases, apps, idem, WriteAuditRecorder.NO_OP);
    }

    /** Spring 装配构造（P4 写审计接入）。 */
    @org.springframework.beans.factory.annotation.Autowired
    public ReleaseCommitter(ReleaseRepository releases, AppRepository apps, IdempotencyRepository idem,
                            WriteAuditRecorder writeAuditRecorder) {
        this.releases = releases;
        this.apps = apps;
        this.idem = idem;
        this.writeAuditRecorder = writeAuditRecorder;
    }

    /**
     * 同事务提交（§5.3）：INSERT idem + UPDATE app.release_seq + INSERT release + 写审计行原子落库。
     * 返回本次分配的 release_no（&gt;0 提交成功）；0 表示幂等键已被并发请求占用、未分配序号。
     */
    @Transactional
    public long commit(String idempotencyKey, String requestHash, UUID appId, UUID revisionId,
                       String bundleKey, long bundleSize, String irFormat, String compilerVersion,
                       String schemaHash, String diagnosticsDigest, String diagnosticsJson,
                       String signature, String keyId, UUID releaseId,
                       ApiWriteAuditEntry auditEntry) {
        IdempotencyRecord rec = new IdempotencyRecord(UUID.randomUUID(), ReleaseService.SCOPE, idempotencyKey,
                requestHash, releaseId, "in_progress", Instant.now().plusSeconds(86400));
        boolean inserted = idem.tryInsert(rec);
        // P1-2（GLOBAL-REVIEW）：并发败者在 tryInsert 处即返回 0，不触碰 release_seq——消除序号空洞。
        if (!inserted) return 0L;
        // 序号分配移入本事务、tryInsert 成功后才递增，兑现 §5.3「UPDATE seq + INSERT idem +
        // INSERT release 同事务」承诺：任一后续写入失败时序号随事务回滚，无空洞。
        long releaseNo = apps.nextReleaseNo(appId);
        // 同一事务写入 signature 与 key_id（§6.4.2）：两者必须成对落库，不允许只写其一。
        Release release = new Release(releaseId, appId, releaseNo, revisionId, bundleKey, bundleSize,
                irFormat, compilerVersion, schemaHash, diagnosticsDigest, diagnosticsJson, signature,
                keyId, idempotencyKey, Instant.now());
        releases.insert(release);
        idem.complete(ReleaseService.SCOPE, idempotencyKey, releaseId);
        // 写审计与业务写同事务原子（key 态 entry 非 null；用户态 null no-op，AC-OA-11/E04）
        writeAuditRecorder.insert(auditEntry);
        return releaseNo;
    }
}
