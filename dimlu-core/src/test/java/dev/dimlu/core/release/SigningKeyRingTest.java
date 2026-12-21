package dev.dimlu.core.release;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import dev.dimlu.core.Fakes;
import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.config.AuthModeGuard;
import dev.dimlu.core.common.config.DimluProperties;
import dev.dimlu.core.common.config.SigningKeyRing;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.common.json.CanonicalJson;
import dev.dimlu.core.common.json.StructuralValidator.Issue;
import dev.dimlu.core.infra.config.SigningKeyCoverageProbe;
import dev.dimlu.core.release.application.BundleBuilder;
import dev.dimlu.core.release.application.BundleCacheStats;
import dev.dimlu.core.release.application.ReleaseCommitter;
import dev.dimlu.core.release.application.ReleaseService;
import dev.dimlu.core.release.domain.CompiledBundle;
import dev.dimlu.core.release.domain.Release;
import dev.dimlu.core.release.port.BundleCache;
import dev.dimlu.core.release.port.CompileGatePort;
import dev.dimlu.core.release.port.ReleaseRepository;
import dev.dimlu.core.storage.application.StorageProbeService;
import dev.dimlu.core.storage.domain.CapabilitySnapshot;
import dev.dimlu.core.storage.infra.S3CapabilityProbe;

/** P0-A：AC-27~AC-30 —— kid 信封边界、无损轮换、显式选钥、启动 fail-fast。 */
class SigningKeyRingTest {

    private static final String S1 = "a".repeat(40);
    private static final String S2 = "b".repeat(40);
    private static final String LEGACY = "c".repeat(40);
    private static final String HASH = "schema-hash-kid";

    private final ObjectMapper mapper = new ObjectMapper();
    private JsonNode ir;
    private CompileGatePort.CompileResult compiled;

    @BeforeEach
    void setUp() throws Exception {
        TenantContext.set(UUID.randomUUID(), UUID.randomUUID(), "kid-test");
        ir = mapper.readTree("{\"screen\":{\"id\":\"root\"}}");
        compiled = new CompileGatePort.CompileResult("application-schema@0.1", ir.toString(),
                HASH, "structural-1.0", "diag-digest", List.of(), "[]");
    }

    @AfterEach
    void tearDown() { TenantContext.clear(); }

    private static SigningKeyRing ring(String activeKid, String activeSecret, String acceptedJson) {
        DimluProperties p = new DimluProperties();
        p.setSigningActiveKid(activeKid);
        p.setSigningSecret(activeSecret);
        p.setSigningAcceptedKeys(acceptedJson);
        return new SigningKeyRing(p);
    }

    private static String accepted(String kid, String secret) {
        return "{\"" + kid + "\":\"" + secret + "\"}";
    }

    // AC-27：kid 是信封元数据；不进 canonical，bundle_key 不因 kid 变化。
    @Test
    void ac27KeyIdIsEnvelopeOnlyAndBundleKeyIsStable() throws Exception {
        BundleBuilder b1 = new BundleBuilder(ring("k1", S1, "{}"));
        CompiledBundle bundle = b1.build(compiled, ir);
        assertEquals("k1", bundle.keyId());

        String json = b1.toJson(bundle);
        assertTrue(json.contains("\"key_id\":\"k1\""));
        // API 直接序列化 record：注解保证对外字段也是 key_id（不是 keyId）。
        assertTrue(mapper.writeValueAsString(bundle).contains("\"key_id\":\"k1\""));

        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("bundleVersion", 1);
        payload.put("irFormat", "application-schema@0.1");
        payload.put("ir", ir);
        payload.put("schemaHash", HASH);
        payload.put("compilerVersion", "structural-1.0");
        payload.put("diagnosticsDigest", "diag-digest");
        payload.put("diagnostics", mapper.createArrayNode());
        payload.put("capabilities", mapper.createArrayNode());
        assertEquals(CanonicalJson.sha256(payload), b1.bundleKey(bundle));
        assertEquals(CanonicalJson.hmacSha256(payload, S1), bundle.signature());

        CompiledBundle otherKid = new BundleBuilder(ring("k2", S2, "{}")).build(compiled, ir);
        assertEquals(b1.bundleKey(bundle), b1.bundleKey(otherKid), "kid 不得改变内容寻址");
    }

    // AC-28：k1 → k2 正常轮换，k1 留 accepted，历史 bundle 仍可验签。
    @Test
    void ac28RotationKeepsHistoricalBundleVerifiable() throws Exception {
        BundleBuilder before = new BundleBuilder(ring("k1", S1, accepted("legacy-v1", LEGACY)));
        CompiledBundle historical = before.build(compiled, ir);
        String historicalJson = before.toJson(historical);

        SigningKeyRing rotated = ring("k2", S2,
                "{\"k1\":\"" + S1 + "\",\"legacy-v1\":\"" + LEGACY + "\"}");
        BundleBuilder after = new BundleBuilder(rotated);
        CompiledBundle fresh = after.build(compiled, ir);
        assertEquals("k2", fresh.keyId());

        CompiledBundle parsedOld = after.fromJson(historicalJson);
        assertDoesNotThrow(() -> after.verify(parsedOld, HASH, "k1"));
        assertDoesNotThrow(() -> after.verify(fresh, HASH, "k2"));
    }

    // AC-29：kid 与 release 不符 → /key_id mismatch；kid 不在环内 → unknown_key；不回显密钥。
    @Test
    void ac29MismatchAndUnknownKeyReturnTypedIssues() {
        BundleBuilder k1 = new BundleBuilder(ring("k1", S1, "{}"));
        CompiledBundle bundle = k1.build(compiled, ir);

        BusinessException mismatch = assertThrows(BusinessException.class,
                () -> k1.verify(bundle, HASH, "k2"));
        assertEquals(422, mismatch.httpStatus());
        Issue mismatchIssue = ((List<Issue>) mismatch.data()).get(0);
        assertEquals("/key_id", mismatchIssue.path());
        assertEquals("mismatch", mismatchIssue.code());

        BundleBuilder k2 = new BundleBuilder(ring("k2", S2, "{}"));
        BusinessException unknown = assertThrows(BusinessException.class,
                () -> k2.verify(bundle, HASH, "k1"));
        Issue unknownIssue = ((List<Issue>) unknown.data()).get(0);
        assertEquals("/key_id", unknownIssue.path());
        assertEquals("unknown_key", unknownIssue.code());
        assertFalse(unknown.getMessage().contains(S1));
        assertFalse(unknownIssue.message().contains(S1));

        // §4.3：公共错误边界把内部 List<Issue> 归一化为 data.issues。
        var response = new dev.dimlu.core.common.api.GlobalExceptionHandler().handleBusiness(unknown);
        Object wire = response.getBody().data();
        assertTrue(wire instanceof Map<?, ?>);
        assertTrue(((Map<?, ?>) wire).containsKey("issues"));
    }

    // AC-30：配置非法（kid 格式/熵/JSON/重复）与覆盖缺失均启动失败，不回显值。
    @Test
    void ac30InvalidConfigAndCoverageFailFast() {
        assertThrows(IllegalStateException.class, () -> ring("Bad Kid", S1, "{}"));
        assertThrows(IllegalStateException.class, () -> ring("k1", "short", "{}"));
        assertThrows(IllegalStateException.class, () -> ring("k1", S1, "not-json"));
        assertThrows(IllegalStateException.class, () -> ring("k1", S1, accepted("k1", S2)));
        assertThrows(IllegalStateException.class, () -> ring("k1", S1, accepted("k2", "short")));
        assertThrows(IllegalStateException.class, () -> ring("legacy-v1", S1, "{}"));

        SigningKeyRing keys = ring("k1", S1, "{}");
        assertDoesNotThrow(() -> keys.assertCoverage(List.of("k1")));
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> keys.assertCoverage(List.of("k1", "legacy-v1")));
        assertTrue(ex.getMessage().contains("legacy-v1"));
        assertFalse(ex.getMessage().contains(S1));
    }

    /** P5 env 退役：探针 props 改 jwt 模式（tenant/user 不再从 env 注入，改由 users 表迭代）。 */
    private static final UUID PROBE_TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");

    private static DimluProperties probeProps(boolean enabled) {
        DimluProperties p = new DimluProperties();
        p.getAuth().setMode("jwt");
        p.getAuth().setJwtSecret(S1.getBytes().length >= 32 ? S1
                : "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef");
        p.setSigningActiveKid("k1");
        p.setSigningSecret(S1);
        p.setSigningAcceptedKeys("{}");
        p.setSigningCoverageCheckOnStartup(enabled);
        return p;
    }

    private static ReleaseRepository probeRepo(List<String> kids, AtomicReference<UUID> seen) {
        return new ReleaseRepository() {
            @Override public Release insert(Release r) { return r; }
            @Override public Optional<Release> findById(UUID id) { return Optional.empty(); }
            @Override public Optional<Release> findByAppAndNo(UUID appId, long no) { return Optional.empty(); }
            @Override public Optional<Release> findByIdempotencyKey(String key) { return Optional.empty(); }
            @Override public List<String> findDistinctKeyIds() {
                seen.set(TenantContext.tenantId()); // 无上下文时抛异常，正好验证探针是否建立上下文
                return kids;
            }
            @Override public dev.dimlu.core.common.api.PageResult<dev.dimlu.core.release.domain.ReleaseListItem>
                    listByApp(UUID appId, long page, int limit) {
                return dev.dimlu.core.common.api.PageResult.of(java.util.List.of(), 0, page, limit);
            }
        };
    }

    /** P5：jwt 探针从 users 表迭代租户；提供一个 active user 使 runPerTenant 走真实路径。 */
    private static dev.dimlu.core.auth.port.UserRepository oneProbeUser() {
        return new dev.dimlu.core.auth.port.UserRepository() {
            @Override public Optional<dev.dimlu.core.auth.domain.AuthUser> findByUsername(String username) {
                return Optional.empty();
            }
            @Override public Optional<dev.dimlu.core.auth.domain.AuthUser> findById(UUID id) {
                return Optional.empty();
            }
            @Override public void recordFailedAttempt(UUID userId) { }
            @Override public void resetFailures(UUID userId) { }
            @Override public List<dev.dimlu.core.auth.domain.ActiveTenantUser> findActiveUsersByTenant() {
                return List.of(new dev.dimlu.core.auth.domain.ActiveTenantUser(PROBE_TENANT,
                        UUID.randomUUID()));
            }
        };
    }

    // 启动探针必须在无请求上下文时建立 tenant 并清理，否则 TenantLine 拦截器会拒绝查询。
    @Test
    void coverageProbeEstablishesAndClearsTenantContext() {
        DimluProperties props = probeProps(true);
        AtomicReference<UUID> seen = new AtomicReference<>();
        TenantContext.set(UUID.randomUUID(), UUID.randomUUID(), "before-probe");
        try {
            new SigningKeyCoverageProbe(new SigningKeyRing(props), probeRepo(List.of("k1"), seen), props,
                    new AuthModeGuard(props), oneProbeUser()).run(null);
            assertEquals(PROBE_TENANT, seen.get());
            assertThrows(IllegalStateException.class, TenantContext::tenantId);
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void coverageProbeDisabledSkipsQueryAndFailFastOnMissingKid() {
        DimluProperties disabled = probeProps(false);
        AtomicReference<UUID> seen = new AtomicReference<>();
        new SigningKeyCoverageProbe(new SigningKeyRing(disabled), probeRepo(List.of("missing"), seen), disabled,
                new AuthModeGuard(disabled), oneProbeUser()).run(null);
        assertEquals(null, seen.get(), "关闭开关时不得访问数据库");

        DimluProperties enabled = probeProps(true);
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> new SigningKeyCoverageProbe(new SigningKeyRing(enabled),
                        probeRepo(List.of("missing"), new AtomicReference<>()), enabled,
                        new AuthModeGuard(enabled), oneProbeUser()).run(null));
        assertTrue(ex.getMessage().contains("missing"));
        TenantContext.clear();
    }

    // §6.4.4：旧 bundle 没有 key_id 字段时按 legacy-v1 处理。
    @Test
    void legacyBundleWithoutKeyIdIsNormalizedToLegacyV1() throws Exception {
        // 旧 bundle 由历史代码签发（active 已禁止 legacy-v1）：用旧 secret 对八个字段重算签名。
        BundleBuilder nominal = new BundleBuilder(ring("k1", S1, "{}"));
        String json = nominal.toJson(nominal.build(compiled, ir));
        ObjectNode node = (ObjectNode) mapper.readTree(json);
        node.remove("key_id");
        node.remove("signature");
        Map<String, Object> payload = mapper.convertValue(node, Map.class);
        node.put("signature", CanonicalJson.hmacSha256(payload, LEGACY));

        BundleBuilder current = new BundleBuilder(ring("k1", S1, accepted("legacy-v1", LEGACY)));
        CompiledBundle parsed = current.fromJson(node.toString());
        assertEquals("legacy-v1", parsed.keyId());
        assertDoesNotThrow(() -> current.verify(parsed, HASH, "legacy-v1"));
    }

    // 坏值/缓存路径保留验签：HIT 上 kid 不符 → 删精确 key → 回源校验通过后才写回。
    @Test
    void cacheHitStillVerifiesKidAndEvictsBadValue() throws Exception {
        SigningKeyRing keys = ring("k1", S1, "{}");
        BundleBuilder bundles = new BundleBuilder(keys);
        CompiledBundle source = bundles.build(compiled, ir);
        String goodJson = bundles.toJson(source);
        byte[] goodBytes = goodJson.getBytes(StandardCharsets.UTF_8);
        String bundleKey = bundles.bundleKey(source);

        UUID appId = UUID.randomUUID();
        UUID tenant = TenantContext.tenantId();
        String cacheKey = "bundle:" + tenant + ":" + bundleKey;
        String objectKey = "bundles/" + tenant + "/" + bundleKey + ".json";

        Fakes.FakeReleases releases = new Fakes.FakeReleases();
        releases.insert(new Release(UUID.randomUUID(), appId, 1L, UUID.randomUUID(), bundleKey,
                goodBytes.length, "application-schema@0.1", "structural-1.0", HASH,
                "diag-digest", "[]", source.signature(), "k1", "idem", Instant.now()));
        Fakes.FakeStore store = new Fakes.FakeStore();
        store.put(objectKey, goodBytes);
        BundleCacheStats stats = new BundleCacheStats();
        Map<String, byte[]> cacheData = new ConcurrentHashMap<>();
        List<String> deleted = new java.util.ArrayList<>();
        BundleCache cache = new BundleCache() {
            @Override public Optional<byte[]> get(String key) { return Optional.ofNullable(cacheData.get(key)); }
            @Override public void put(String key, byte[] value) { cacheData.put(key, value); }
            @Override public void delete(String key) { deleted.add(key); cacheData.remove(key); }
        };
        StorageProbeService probe = new StorageProbeService(new S3CapabilityProbe(null), null) {
            @Override public void assertWritable() { }
            @Override public CapabilitySnapshot capabilities() { return new CapabilitySnapshot(Map.of(), true); }
        };
        Fakes.FakeApps apps = new Fakes.FakeApps();
        Fakes.FakeIdem idem = new Fakes.FakeIdem();
        ReleaseService service = new ReleaseService(releases, new Fakes.FakeRevisions(), apps, idem,
                doc -> compiled, store, bundles, probe, new ReleaseCommitter(releases, apps, idem), cache, stats);

        assertEquals("MISS", service.readBundle(appId, 1L).cache());
        assertEquals("HIT", service.readBundle(appId, 1L).cache(), "首次 MISS 后已写缓存");

        // 篡改缓存里的 kid（签名仍是原值）；HIT 验签必须失败并驱逐。
        ObjectNode tampered = (ObjectNode) mapper.readTree(goodJson);
        tampered.put("key_id", "k2");
        cacheData.put(cacheKey, tampered.toString().getBytes(StandardCharsets.UTF_8));

        ReleaseService.BundleRead recovered = service.readBundle(appId, 1L);
        assertEquals("MISS", recovered.cache());
        assertEquals("k1", recovered.bundle().keyId());
        assertTrue(deleted.contains(cacheKey));
        assertArrayEquals(goodBytes, cacheData.get(cacheKey));
        assertEquals(1L, stats.snapshot().get("bundle.cache.bad_value"));
    }
}
