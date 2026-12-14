package dev.dimlu.core.release.application;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.app.port.AppRepository;
import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.api.PageResult;
import dev.dimlu.core.common.audit.ApiWriteAuditEntry;
import dev.dimlu.core.common.audit.WriteAuditRecorder;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.common.json.CanonicalJson;
import dev.dimlu.core.release.domain.CompiledBundle;
import dev.dimlu.core.release.domain.IdempotencyRecord;
import dev.dimlu.core.release.domain.Release;
import dev.dimlu.core.release.domain.ReleaseListItem;
import dev.dimlu.core.release.port.BundleCache;
import dev.dimlu.core.release.port.CompileGateContract;
import dev.dimlu.core.release.port.CompileGatePort;
import dev.dimlu.core.release.port.IdempotencyRepository;
import dev.dimlu.core.release.port.BundleCache;
import dev.dimlu.core.release.port.ObjectStorePort;
import dev.dimlu.core.release.port.ReleaseRepository;
import dev.dimlu.core.revision.domain.Revision;
import dev.dimlu.core.revision.port.RevisionRepository;
import dev.dimlu.core.storage.application.StorageProbeService;

/** 发布状态机：Revision -> Release（§5.2 / AC-08~11）。RustFS 写在事务外（§5.3）。 */
@Service
public class ReleaseService {

    public static final String SCOPE = "release.create";
    private static final String CACHE_KEY_PREFIX = "bundle:";

    private final ReleaseRepository releases;
    private final RevisionRepository revisions;
    private final AppRepository apps;
    private final IdempotencyRepository idem;
    private final CompileGatePort compileGate;
    private final ObjectStorePort store;
    private final BundleBuilder bundles;
    private final StorageProbeService probe;
    private final ReleaseCommitter committer;
    private final BundleCache cache;
    private final BundleCacheStats stats;
    private final WriteAuditRecorder writeAuditRecorder;

    /** 既有测试用构造：不启用缓存、不接写审计，保持原有链路行为不变。 */
    public ReleaseService(ReleaseRepository releases, RevisionRepository revisions, AppRepository apps,
                          IdempotencyRepository idem, CompileGatePort compileGate, ObjectStorePort store,
                          BundleBuilder bundles, StorageProbeService probe, ReleaseCommitter committer) {
        this(releases, revisions, apps, idem, compileGate, store, bundles, probe, committer,
                new BundleCache() {
                    @Override public Optional<byte[]> get(String key) { return Optional.empty(); }
                    @Override public void put(String key, byte[] value) { }
                    @Override public void delete(String key) { }
                }, new BundleCacheStats(), WriteAuditRecorder.NO_OP);
    }

    /** Spring 装配构造：注入 Redis 缓存端口与计数；测试兼容构造保留缓存入参。 */
    public ReleaseService(ReleaseRepository releases, RevisionRepository revisions, AppRepository apps,
                          IdempotencyRepository idem, CompileGatePort compileGate, ObjectStorePort store,
                          BundleBuilder bundles, StorageProbeService probe, ReleaseCommitter committer,
                          BundleCache cache, BundleCacheStats stats) {
        this(releases, revisions, apps, idem, compileGate, store, bundles, probe, committer,
                cache, stats, WriteAuditRecorder.NO_OP);
    }

    /** Spring 装配构造（P4 写审计接入，P4-SPEC §3.3）。 */
    @Autowired
    public ReleaseService(ReleaseRepository releases, RevisionRepository revisions, AppRepository apps,
                          IdempotencyRepository idem, CompileGatePort compileGate, ObjectStorePort store,
                          BundleBuilder bundles, StorageProbeService probe, ReleaseCommitter committer,
                          BundleCache cache, BundleCacheStats stats, WriteAuditRecorder writeAuditRecorder) {
        this.releases = releases;
        this.revisions = revisions;
        this.apps = apps;
        this.idem = idem;
        this.compileGate = compileGate;
        this.store = store;
        this.bundles = bundles;
        this.probe = probe;
        this.committer = committer;
        this.cache = cache;
        this.stats = stats;
        this.writeAuditRecorder = writeAuditRecorder;
    }

    public record CreateResult(UUID releaseId, long releaseNo, String bundleKey, String irFormat,
                               String compilerVersion, String keyId) {}

    public CreateResult create(UUID appId, String idempotencyKey, UUID revisionId) {
        if (apps.findById(appId).isEmpty()) throw BusinessException.notFound();

        String requestHash = CanonicalJson.sha256(Map.of("revisionId", revisionId.toString()));

        // 幂等重放（AC-09/10）
        Optional<IdempotencyRecord> existing = idem.find(SCOPE, idempotencyKey);
        if (existing.isPresent()) {
            IdempotencyRecord rec = existing.get();
            if (!CanonicalJson.constantEquals(rec.requestHash(), requestHash)) {
                throw BusinessException.conflict(Map.of("currentVersion", "idempotency key reused with different body"));
            }
            if (rec.responseRef() != null) {
                Release prior = releases.findById(rec.responseRef()).orElseThrow(BusinessException::notFound);
                // 幂等重放返回首次结果（201）：仍是 key 态 #6 写操作，照常落审计（AC-OA-11）
                writeAuditRecorder.recordSuccess("release", prior.id(), 201);
                return toResult(prior);
            }
        }

        Revision revision = revisions.findById(revisionId).orElseThrow(BusinessException::notFound);
        if (!revision.appId().equals(appId)) throw BusinessException.notFound();
        // P3 契约 C5（AC-10）：守卫接受 gate_result ∈ {structural-pass, deep-pass}；其余仍 422 gate_failed。
        // deep-pass 蕴含 structural 已通过（node 序列步骤 1 在前），接受不降门槛（§9.5）。
        if (!CompileGateContract.isAcceptableGateResult(revision.gateResult())) {
            throw BusinessException.validation(java.util.List.of(new dev.dimlu.core.common.json.StructuralValidator.Issue(
                    "/gateResult", "gate_failed", "revision did not pass compile gate")));
        }
        probe.assertWritable();

        JsonNode document;
        try {
            document = new ObjectMapper().readTree(revision.documentJson());
        } catch (Exception e) {
            throw new IllegalStateException("parse revision document failed", e);
        }
        CompileGatePort.CompileResult compiled = compileGate.compile(document);
        CompiledBundle bundle = bundles.build(compiled, document);
        String bundleKey = bundles.bundleKey(bundle);
        String objectKey = "bundles/" + TenantContext.tenantId() + "/" + bundleKey + ".json";

        // ① RustFS 写在事务外先做（§5.3）：内容寻址幂等，重复写同 key 同字节
        long size = store.put(objectKey, bundles.toJson(bundle).getBytes(StandardCharsets.UTF_8));

        // ② 同事务提交 PG（INSERT idem + 序号 + INSERT release + 写审计行，AC-OA-11/E04）：
        // 审计 entry 先按当前上下文构造，null（用户态）透传为 no-op，在 commit 事务内原子落库。
        long releaseNo = apps.nextReleaseNo(appId);
        UUID releaseId = UUID.randomUUID();
        ApiWriteAuditEntry auditEntry = writeAuditRecorder.entryOrNull("release", releaseId, 201);
        boolean committed = committer.commit(idempotencyKey, requestHash, appId, revision.id(), bundleKey,
                size, compiled.irFormat(), compiled.compilerVersion(), compiled.schemaHash(),
                compiled.diagnosticsDigest(), compiled.diagnosticsJson(), bundle.signature(),
                bundle.keyId(), releaseId, releaseNo, auditEntry);
        if (!committed) {
            // 并发下另一请求已占用 key：读取 winner 判定（同体返回、异体 409）
            IdempotencyRecord winner = idem.find(SCOPE, idempotencyKey).orElseThrow(BusinessException::notFound);
            if (!CanonicalJson.constantEquals(winner.requestHash(), requestHash)) {
                throw BusinessException.conflict(Map.of("currentVersion", "duplicate key"));
            }
            if (winner.responseRef() == null) return new CreateResult(releaseId, releaseNo, bundleKey,
                    compiled.irFormat(), compiled.compilerVersion(), bundle.keyId());
            Release prior = releases.findById(winner.responseRef()).orElseThrow(BusinessException::notFound);
            // 并发败者按幂等重放语义返回首次结果：无新写，仍按写操作留审计（key 态才落）
            writeAuditRecorder.recordSuccess("release", prior.id(), 201);
            return toResult(prior);
        }
        return new CreateResult(releaseId, releaseNo, bundleKey, compiled.irFormat(),
                compiled.compilerVersion(), bundle.keyId());
    }

    public Release get(UUID appId, long releaseNo) {
        return releases.findByAppAndNo(appId, releaseNo).orElseThrow(BusinessException::notFound);
    }

    /**
     * releases 分页列表（P2-SPEC §3.2 #15）：release_no DESC。
     * app 不存在/已删/越权 -> 404（AC-P2-04）；无 release -> 200 空列表，不是 404（AC-P2-12）。
     */
    public PageResult<ReleaseListItem> listReleases(UUID appId, long page, int limit) {
        if (apps.findById(appId).isEmpty()) throw BusinessException.notFound();
        return releases.listByApp(appId, page, limit);
    }

    /** bundle 读取结果；cache 取 "HIT"/"MISS"，供响应头与 QA 判定样本是否命中。 */
    public record BundleRead(CompiledBundle bundle, String cache) {}

    /**
     * bundle 读取（#107a）：Redis HIT 也照常验签；坏值删精确 key 后回源，
     * 只有回源值也通过校验才写回缓存。签名/schemaHash 不符按 422，不渲染不重试。
     */
    public BundleRead readBundle(UUID appId, long releaseNo) {
        Release release = get(appId, releaseNo);
        String tenant = TenantContext.tenantId().toString();
        String cacheKey = CACHE_KEY_PREFIX + tenant + ":" + release.bundleKey();
        String objectKey = "bundles/" + tenant + "/" + release.bundleKey() + ".json";

        Optional<byte[]> cached = cache.get(cacheKey);
        if (cached.isPresent()) {
            try {
                CompiledBundle hit = decodeAndVerify(cached.get(), release);
                stats.recordHit();
                return new BundleRead(hit, "HIT");
            } catch (RuntimeException bad) {
                // 坏值：只删这一个含 tenant_id 的精确 key，不影响其他租户。
                stats.recordBadValue();
                cache.delete(cacheKey);
            }
        } else {
            stats.recordMiss();
        }

        // 回源 RustFS（权威源）；校验失败直接 422，绝不写回缓存。
        stats.recordStoreFallback();
        byte[] bytes = store.get(objectKey);
        CompiledBundle bundle = decodeAndVerify(bytes, release);
        cache.put(cacheKey, bytes);
        return new BundleRead(bundle, "MISS");
    }

    public CompiledBundle bundle(UUID appId, long releaseNo) {
        return readBundle(appId, releaseNo).bundle();
    }

    /** fromJson 的 .path() 宽松取值：用内容寻址 key 复核结构完整性后再验签。 */
    private CompiledBundle decodeAndVerify(byte[] bytes, Release release) {
        CompiledBundle bundle = bundles.fromJson(new String(bytes, StandardCharsets.UTF_8));
        // release 行是 kid 权威源；HIT 与回源走同一条验签，坏值仅删精确 key 后回源（§6.4.2）。
        bundles.verify(bundle, release.schemaHash(), release.keyId());
        if (!CanonicalJson.constantEquals(bundles.bundleKey(bundle), release.bundleKey())) {
            throw BusinessException.validation(java.util.List.of(
                    new dev.dimlu.core.common.json.StructuralValidator.Issue(
                            "/bundleKey", "mismatch", "bundle content differs from release bundleKey")));
        }
        return bundle;
    }

    private CreateResult toResult(Release r) {
        return new CreateResult(r.id(), r.releaseNo(), r.bundleKey(), r.irFormat(),
                r.compilerVersion(), r.keyId());
    }
}
