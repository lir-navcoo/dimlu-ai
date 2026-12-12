package dev.dimlu.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.app.application.AppService;
import dev.dimlu.core.app.domain.App;
import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.common.json.StructuralValidator;
import dev.dimlu.core.draft.application.DraftService;
import dev.dimlu.core.draft.application.DraftImportService;
import dev.dimlu.core.pointer.application.PointerService;
import dev.dimlu.core.release.application.BundleBuilder;
import dev.dimlu.core.release.application.ReleaseCommitter;
import dev.dimlu.core.release.application.ReleaseService;
import dev.dimlu.core.release.infra.StructuralCompileGate;
import dev.dimlu.core.revision.application.RevisionService;
import dev.dimlu.core.storage.application.StorageProbeService;
import dev.dimlu.core.storage.domain.CapabilitySnapshot;
import dev.dimlu.core.storage.infra.S3CapabilityProbe;

import java.util.Map;
import java.util.List;

/**
 * 核心链路集成测试：真实 service + 内存 port（不依赖 PG/RustFS）。
 * 覆盖 AC-02, AC-03, AC-05, AC-06, AC-07, AC-08, AC-09, AC-10, AC-13, AC-14 + 越权隔离。
 */
class PublishChainTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final UUID tenant = UUID.randomUUID();
    private final UUID user = UUID.randomUUID();

    private Fakes.FakeApps apps;
    private Fakes.FakeDrafts drafts;
    private Fakes.FakeRevisions revisions;
    private Fakes.FakeReleases releases;
    private Fakes.FakeIdem idem;
    private Fakes.FakeStore store;
    private Fakes.FakePointers pointers;

    private AppService appService;
    private DraftService draftService;
    private DraftImportService importService;
    private RevisionService revisionService;
    private ReleaseService releaseService;
    private PointerService pointerService;
    private BundleBuilder bundles;

    @BeforeEach
    void setUp() {
        apps = new Fakes.FakeApps();
        drafts = new Fakes.FakeDrafts();
        revisions = new Fakes.FakeRevisions();
        releases = new Fakes.FakeReleases();
        idem = new Fakes.FakeIdem();
        store = new Fakes.FakeStore();
        pointers = new Fakes.FakePointers();

        TenantContext.set(tenant, user, "test-request");
        StructuralValidator validator = new StructuralValidator();
        StructuralCompileGate gate = new StructuralCompileGate(validator);
        appService = new AppService(apps, pointers);
        draftService = new DraftService(drafts, appService, validator);
        importService = new DraftImportService(drafts, idem, appService, validator);

        StorageProbeService probe = new StorageProbeService(new S3CapabilityProbe(null), null) {
            @Override public void assertWritable() {}
            @Override public CapabilitySnapshot capabilities() {
                return new CapabilitySnapshot(Map.of(), true);
            }
        };
        bundles = new BundleBuilder(new dev.dimlu.core.common.config.SigningKeyRing(
                new dev.dimlu.core.common.config.DimluProperties() {{
                    setSigningActiveKid("test-v1");
                    setSigningSecret("integration-test-secret-0001-abcdefgh");
                }}));
        ReleaseCommitter committer = new ReleaseCommitter(releases, apps, idem);
        revisionService = new RevisionService(revisions, drafts, apps, gate);
        releaseService = new ReleaseService(releases, revisions, apps, idem, gate, store, bundles, probe, committer);
        pointerService = new PointerService(pointers, releases, apps, store);
    }

    private JsonNode fixture(String name) throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/fixtures/" + name)) {
            return mapper.readTree(in);
        }
    }

    private App newApp() { return appService.create("demo", "演示"); }

    // AC-05：无草稿时 GET draft 必须 404 NOT_FOUND，不能返回空草稿。
    @Test
    void ac05GetDraftWithoutSaveReturnsNotFound() {
        App app = newApp();
        BusinessException ex = assertThrows(BusinessException.class, () -> draftService.get(app.id()));
        assertEquals("NOT_FOUND", ex.error().name());
    }

    @Test
    void fullChainDraftRevisionReleasePointerBundle() throws Exception {
        App app = newApp();
        JsonNode one = fixture("page-one.json");

        // Draft v1
        var save1 = draftService.save(app.id(), 1L, one);
        assertEquals(1L, save1.version());
        // Draft v2 via CAS
        var save2 = draftService.save(app.id(), 1L, fixture("page-two.json"));
        assertEquals(2L, save2.version());
        assertNotEquals(save1.documentHash(), save2.documentHash());

        // Revision 冻结 draft v2
        var rev = revisionService.create(app.id(), 2L);
        assertEquals(1L, rev.revisionNo());
        assertEquals("structural-pass", rev.gateResult());

        // AC-06：冻结后继续改 Draft，Revision 序号与快照不变。
        var frozen = revisions.findById(rev.revisionId()).orElseThrow();
        String frozenJson = frozen.documentJson();
        String frozenHash = frozen.schemaHash();
        var save3 = draftService.save(app.id(), 2L, fixture("page-one.json"));
        assertEquals(3L, save3.version());
        assertEquals(frozenJson, frozen.documentJson());
        assertEquals(frozenHash, frozen.schemaHash());
        assertEquals(frozen, revisions.findByAppAndNo(app.id(), 1L).orElseThrow());

        // Release（不可变）
        var rel = releaseService.create(app.id(), "key-001", rev.revisionId());
        assertEquals(1L, rel.releaseNo());
        assertEquals(64, rel.bundleKey().length());
        assertEquals(1, releases.all.size());

        // AC-08：bundle 写入对象存储并取回大小后才提交 release 行。
        var committed = releases.findById(rel.releaseId()).orElseThrow();
        byte[] stored = store.objects.get("bundles/" + tenant + "/" + rel.bundleKey() + ".json");
        assertNotNull(stored);
        assertEquals(stored.length, committed.bundleSize());

        // AC-27：release 与 bundle 同 kid，且 kid 不参与 bundle_key。
        assertEquals("test-v1", rel.keyId());
        assertEquals("test-v1", committed.keyId());
        String storedJson = new String(stored, java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(storedJson.contains("\"key_id\":\"test-v1\""));

        // bundle 可读且签名校验通过
        var bundle = releaseService.bundle(app.id(), 1L);
        assertEquals(rev.schemaHash(), bundle.schemaHash());
        assertEquals("application-schema@0.1", bundle.irFormat());
        assertEquals("test-v1", bundle.keyId());

        // Pointer 切换
        var ptr = pointerService.switchTo(app.id(), rel.releaseId(), 1L);
        assertEquals(rel.releaseId(), ptr.releaseId());
        assertEquals(1L, ptr.version());
    }

    @Test
    void staleIfMatchReturnsConflictWithoutMutating() throws Exception {
        App app = newApp();
        draftService.save(app.id(), 1L, fixture("page-one.json"));
        // 先成功把版本推进到 v2（用 v1 CAS）
        draftService.save(app.id(), 1L, fixture("page-two.json"));
        String hashBefore = draftService.get(app.id()).documentHash();

        // 再用过期 ETag v1 保存 -> 409，且 document 不变
        BusinessException ex = assertThrows(BusinessException.class,
                () -> draftService.save(app.id(), 1L, fixture("page-one.json")));
        assertEquals("REVISION_CONFLICT", ex.error().name());
        assertEquals(2L, ((Map<?, ?>) ex.data()).get("currentVersion"));
        assertEquals(hashBefore, draftService.get(app.id()).documentHash());
    }

    @Test
    void revisionContentIdempotencyReturnsSameId() throws Exception {
        App app = newApp();
        draftService.save(app.id(), 1L, fixture("page-one.json"));
        var r1 = revisionService.create(app.id(), 1L);
        // AC-07：同一 (app, draft, draftVersion) 重放返回同一 ID，不新增第二条。
        var r2 = revisionService.create(app.id(), 1L);
        assertEquals(r1.revisionId(), r2.revisionId());
        assertEquals(1, revisions.all.size());
    }

    @Test
    void idempotencyKeyReplayAndMismatch() throws Exception {
        App app = newApp();
        draftService.save(app.id(), 1L, fixture("page-one.json"));
        var rev = revisionService.create(app.id(), 1L);

        // AC-09：相同 Idempotency-Key + 相同 requestHash 返回首次 release，不新建。
        var r1 = releaseService.create(app.id(), "same-key", rev.revisionId());
        var r2 = releaseService.create(app.id(), "same-key", rev.revisionId());
        assertEquals(r1.releaseId(), r2.releaseId());
        assertEquals(1, releases.all.size());

        // AC-10：相同 key + 不同 requestHash 返回 409 REVISION_CONFLICT，不新建。
        BusinessException ex = assertThrows(BusinessException.class,
                () -> releaseService.create(app.id(), "same-key", UUID.randomUUID()));
        assertEquals("REVISION_CONFLICT", ex.error().name());
        assertEquals(1, releases.all.size());
    }

    @Test
    void pointerConflictAndRollbackNoVersionBumpOnSameTarget() throws Exception {
        App app = newApp();
        draftService.save(app.id(), 1L, fixture("page-one.json"));
        var rev = revisionService.create(app.id(), 1L);
        var rel1 = releaseService.create(app.id(), "k1", rev.revisionId());
        draftService.save(app.id(), 1L, fixture("page-two.json"));
        var rev2 = revisionService.create(app.id(), 1L);
        var rel2 = releaseService.create(app.id(), "k2", rev2.revisionId());

        pointerService.switchTo(app.id(), rel1.releaseId(), 1L);
        // 同 target 短路，version 不递增
        var same = pointerService.switchTo(app.id(), rel1.releaseId(), 99L);
        assertEquals(1L, same.version());

        BusinessException conflict = assertThrows(BusinessException.class,
                () -> pointerService.switchTo(app.id(), rel2.releaseId(), 99L));
        assertEquals("REVISION_CONFLICT", conflict.error().name());

        // 回退到 rel1 正常（expectedVersion=1）
        var rollback = pointerService.switchTo(app.id(), rel1.releaseId(), 1L);
        assertEquals(rel1.releaseId(), rollback.releaseId());
    }

    @Test
    void tenantIsolationReturnsNotFound() throws Exception {
        App app = newApp();
        draftService.save(app.id(), 1L, fixture("page-one.json"));
        // 切到另一租户 context
        UUID otherTenant = UUID.randomUUID();
        UUID otherUser = UUID.randomUUID();
        TenantContext.set(otherTenant, otherUser, "other-tenant");
        BusinessException ex = assertThrows(BusinessException.class, () -> draftService.get(app.id()));
        assertEquals("NOT_FOUND", ex.error().name());
    }
}
