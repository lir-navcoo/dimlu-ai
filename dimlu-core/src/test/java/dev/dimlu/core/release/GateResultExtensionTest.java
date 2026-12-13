package dev.dimlu.core.release;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.Fakes;
import dev.dimlu.core.app.application.AppService;
import dev.dimlu.core.app.domain.App;
import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.common.json.CanonicalJson;
import dev.dimlu.core.common.json.StructuralValidator;
import dev.dimlu.core.draft.domain.Draft;
import dev.dimlu.core.pointer.application.PointerService;
import dev.dimlu.core.release.application.BundleBuilder;
import dev.dimlu.core.release.application.ReleaseCommitter;
import dev.dimlu.core.release.application.ReleaseService;
import dev.dimlu.core.release.infra.StructuralCompileGate;
import dev.dimlu.core.release.port.CompileGateContract;
import dev.dimlu.core.release.port.CompileGatePort;
import dev.dimlu.core.revision.application.RevisionService;
import dev.dimlu.core.revision.domain.Revision;
import dev.dimlu.core.storage.application.StorageProbeService;
import dev.dimlu.core.storage.domain.CapabilitySnapshot;
import dev.dimlu.core.storage.infra.S3CapabilityProbe;

/**
 * gate_result 取值扩展与 compiler_version 白名单（P3-SPEC §6.3 契约 C5、AC-07/AC-10/AC-15、§9.5）：
 * node 模式冻结写 deep-pass；发布守卫接受 {structural-pass, deep-pass}，其余 422 gate_failed；
 * structural 模式实例可发布既有 deep-pass revision（跨模式无孤儿数据）。
 */
class GateResultExtensionTest {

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
    private StructuralValidator validator;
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
        validator = new StructuralValidator();
        bundles = new BundleBuilder(new dev.dimlu.core.common.config.SigningKeyRing(
                new dev.dimlu.core.common.config.DimluProperties() {{
                    setSigningActiveKid("test-v1");
                    setSigningSecret("integration-test-secret-0001-abcdefgh");
                }}));
    }

    private String fixtureJson(String name) throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/fixtures/" + name)) {
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    private App newApp() {
        return new AppService(apps, pointers).create("demo", "演示");
    }

    /** 固定 compilerVersion 的桩门禁：绕过 HTTP 验证白名单与 gate_result 推导语义。 */
    private static CompileGatePort fixedGate(String compilerVersion) {
        return document -> new CompileGatePort.CompileResult(
                "application-schema@0.1", CanonicalJson.canonical(document),
                CanonicalJson.sha256Hex(CanonicalJson.canonical(document)),
                compilerVersion, CanonicalJson.sha256Hex("[]"), List.of(), "[]");
    }

    private StorageProbeService writableProbe() {
        return new StorageProbeService(new S3CapabilityProbe(null), null) {
            @Override public void assertWritable() {}
            @Override public CapabilitySnapshot capabilities() {
                return new CapabilitySnapshot(Map.of(), true);
            }
        };
    }

    /** AC-07：node 门禁（compilerVersion=node-0.1.0）冻结成功写 gate_result=deep-pass。 */
    @Test
    void nodeFrozenRevisionWritesDeepPass() throws Exception {
        App app = newApp();
        drafts.insert(new Draft(UUID.randomUUID(), app.id(), user, 1L, fixtureJson("page-one.json"),
                "hash-ignored-by-stub", "0.1.0", Instant.now()));
        RevisionService revisionService = new RevisionService(
                revisions, drafts, apps, fixedGate(CompileGateContract.NODE_COMPILER_VERSION));

        var result = revisionService.create(app.id(), 1L);
        assertEquals("deep-pass", result.gateResult());
        Revision inserted = revisions.all.get(0);
        assertEquals("deep-pass", inserted.gateResult());
        assertEquals("node-0.1.0", inserted.compilerVersion());
    }

    /** 白名单（代码常量）：compilerVersion 不在 {structural-0.1.0, node-0.1.0} → 冻结拒绝。 */
    @Test
    void nonWhitelistedCompilerVersionRejectedAtFreeze() throws Exception {
        App app = newApp();
        drafts.insert(new Draft(UUID.randomUUID(), app.id(), user, 1L, fixtureJson("page-one.json"),
                "hash", "0.1.0", Instant.now()));
        RevisionService revisionService = new RevisionService(
                revisions, drafts, apps, fixedGate("node-9.9.9"));

        BusinessException ex = assertThrows(BusinessException.class, () -> revisionService.create(app.id(), 1L));
        assertEquals(400, ex.httpStatus());
        assertTrue(revisions.all.isEmpty(), "非白名单版本不得落库");
    }

    /** CompileGateContract 语义自检：gate_result 推导与守卫判定。 */
    @Test
    void gateResultContractSemantics() {
        assertEquals("deep-pass", CompileGateContract.gateResultFor("node-0.1.0"));
        assertEquals("structural-pass", CompileGateContract.gateResultFor("structural-0.1.0"));
        assertThrows(IllegalStateException.class, () -> CompileGateContract.gateResultFor("node-9.9.9"));
        assertTrue(CompileGateContract.isAcceptableGateResult("structural-pass"));
        assertTrue(CompileGateContract.isAcceptableGateResult("deep-pass"));
        assertTrue(!CompileGateContract.isAcceptableGateResult("node-pass"));
        assertTrue(!CompileGateContract.isAcceptableGateResult(null));
    }

    /** AC-10：发布守卫接受 deep-pass（deep-pass 蕴含 structural 已通过，接受不降门槛）。 */
    @Test
    void releaseGuardAcceptsDeepPassRevision() throws Exception {
        App app = newApp();
        UUID revisionId = UUID.randomUUID();
        revisions.insert(new Revision(revisionId, app.id(), 1L, UUID.randomUUID(), 1L,
                fixtureJson("page-one.json"), "hash-from-node-freeze", "node-0.1.0", "deep-pass",
                "[]", Instant.now()));
        ReleaseService releaseService = new ReleaseService(releases, revisions, apps, idem,
                new StructuralCompileGate(validator), store, bundles, writableProbe(),
                new ReleaseCommitter(releases, apps, idem));

        var result = releaseService.create(app.id(), "key-deep", revisionId);
        assertEquals(1L, result.releaseNo());
        // 发布时重新编译走 structural 门禁：release 行 compilerVersion 为 structural-0.1.0，irFormat 不变（§2.3）
        assertEquals("structural-0.1.0", result.compilerVersion());
        assertEquals("application-schema@0.1", result.irFormat());
    }

    /** AC-10 反向：守卫只认 {structural-pass, deep-pass}，其余仍 422 gate_failed。 */
    @Test
    void releaseGuardRejectsUnknownGateResult() throws Exception {
        App app = newApp();
        UUID revisionId = UUID.randomUUID();
        revisions.insert(new Revision(revisionId, app.id(), 1L, UUID.randomUUID(), 1L,
                fixtureJson("page-one.json"), "hash", "node-0.1.0", "degraded-pass",
                "[]", Instant.now()));
        ReleaseService releaseService = new ReleaseService(releases, revisions, apps, idem,
                new StructuralCompileGate(validator), store, bundles, writableProbe(),
                new ReleaseCommitter(releases, apps, idem));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> releaseService.create(app.id(), "key-bad", revisionId));
        assertEquals("VALIDATION_FAILED", ex.error().name());
        assertEquals(422, ex.httpStatus());
        @SuppressWarnings("unchecked")
        List<StructuralValidator.Issue> issues = (List<StructuralValidator.Issue>) ex.data();
        assertEquals("/gateResult", issues.get(0).path());
        assertEquals("gate_failed", issues.get(0).code());
        assertEquals(0, releases.all.size());
    }

    /** AC-15（§9.5）：切回 structural 模式后，既有 deep-pass revision 仍可发布，且新冻结恢复 structural-pass。 */
    @Test
    void deepPassRevisionStillReleasableAfterSwitchBackToStructural() throws Exception {
        App app = newApp();
        // node 模式冻结的 deep-pass revision（直接落库模拟）
        UUID deepRevisionId = UUID.randomUUID();
        revisions.insert(new Revision(deepRevisionId, app.id(), 1L, UUID.randomUUID(), 1L,
                fixtureJson("page-one.json"), "hash-from-node-freeze", "node-0.1.0", "deep-pass",
                "[]", Instant.now()));

        // 切回 structural：同一 CompileGatePort Bean 变为 StructuralCompileGate
        StructuralCompileGate structuralGate = new StructuralCompileGate(validator);
        ReleaseService releaseService = new ReleaseService(releases, revisions, apps, idem,
                structuralGate, store, bundles, writableProbe(), new ReleaseCommitter(releases, apps, idem));
        assertEquals(1L, releaseService.create(app.id(), "key-after-switch", deepRevisionId).releaseNo());

        // 新冻结恢复 structural-pass
        drafts.insert(new Draft(UUID.randomUUID(), app.id(), user, 1L, fixtureJson("page-one.json"),
                "hash", "0.1.0", Instant.now()));
        RevisionService revisionService = new RevisionService(revisions, drafts, apps, structuralGate);
        assertEquals("structural-pass", revisionService.create(app.id(), 1L).gateResult());
    }
}
