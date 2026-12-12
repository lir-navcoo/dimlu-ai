package dev.dimlu.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.config.DimluProperties;
import dev.dimlu.core.common.config.SigningKeyRing;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.release.application.BundleBuilder;
import dev.dimlu.core.release.application.BundleCacheStats;
import dev.dimlu.core.release.application.ReleaseCommitter;
import dev.dimlu.core.release.application.ReleaseService;
import dev.dimlu.core.release.application.ReleaseService.BundleRead;
import dev.dimlu.core.release.domain.CompiledBundle;
import dev.dimlu.core.release.domain.Release;
import dev.dimlu.core.release.port.BundleCache;
import dev.dimlu.core.release.port.CompileGatePort;
import dev.dimlu.core.storage.application.StorageProbeService;
import dev.dimlu.core.storage.domain.CapabilitySnapshot;
import dev.dimlu.core.storage.infra.S3CapabilityProbe;

/** #107a：bundle 缓存 HIT、坏值降级、Redis 故障降级、租户隔离与可证性。 */
class BundleCacheTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final UUID tenant = UUID.randomUUID();
    private final UUID appId = UUID.randomUUID();
    private final UUID revisionId = UUID.randomUUID();

    private CompileGatePort.CompileResult compiled;
    private BundleBuilder bundles;
    private CompiledBundle source;
    private byte[] goodBytes;
    private String bundleKey;
    private String cacheKey;
    private String objectKey;

    private CountingStore store;
    private Fakes.FakeReleases releases;
    private FakeCache cache;
    private BundleCacheStats stats;
    private ReleaseService service;

    static final class CountingStore extends Fakes.FakeStore {
        int gets;
        RuntimeException failWith;
        @Override public byte[] get(String key) {
            gets++;
            if (failWith != null) throw failWith;
            return super.get(key);
        }
    }

    static final class FakeCache implements BundleCache {
        final Map<String, byte[]> data = new ConcurrentHashMap<>();
        final List<String> deleted = new ArrayList<>();
        boolean failGet;
        private final BundleCacheStats stats;

        FakeCache(BundleCacheStats stats) { this.stats = stats; }

        @Override public Optional<byte[]> get(String key) {
            if (failGet) {
                stats.recordRedisFailure();
                return Optional.empty();
            }
            return Optional.ofNullable(data.get(key));
        }
        @Override public void put(String key, byte[] value) { data.put(key, value); }
        @Override public void delete(String key) { deleted.add(key); data.remove(key); }
    }

    @BeforeEach
    void setUp() throws Exception {
        TenantContext.set(tenant, UUID.randomUUID(), "bundle-cache-test");
        JsonNode ir = mapper.readTree("{\"screen\":{\"id\":\"root\"}}");
        compiled = new CompileGatePort.CompileResult("application-schema@0.1", ir.toString(),
                "schema-hash-cache", "structural-1.0", "diag-digest", List.of(), "[]");
        bundles = new BundleBuilder(new SigningKeyRing(new DimluProperties() {{
            setSigningActiveKid("cache-v1");
            setSigningSecret("integration-test-secret-0001-abcdefgh");
        }}));
        source = bundles.build(compiled, ir);
        goodBytes = bundles.toJson(source).getBytes(StandardCharsets.UTF_8);
        bundleKey = bundles.bundleKey(source);
        cacheKey = "bundle:" + tenant + ":" + bundleKey;
        objectKey = "bundles/" + tenant + "/" + bundleKey + ".json";

        Release release = new Release(UUID.randomUUID(), appId, 1L, revisionId, bundleKey,
                goodBytes.length, "application-schema@0.1", "structural-1.0", "schema-hash-cache",
                "diag-digest", "[]", source.signature(), source.keyId(), "idem-cache", Instant.now());
        releases = new Fakes.FakeReleases();
        releases.insert(release);

        store = new CountingStore();
        store.put(objectKey, goodBytes);
        stats = new BundleCacheStats();
        cache = new FakeCache(stats);

        StorageProbeService probe = new StorageProbeService(new S3CapabilityProbe(null), null) {
            @Override public void assertWritable() { }
            @Override public CapabilitySnapshot capabilities() { return new CapabilitySnapshot(Map.of(), true); }
        };
        Fakes.FakeApps apps = new Fakes.FakeApps();
        Fakes.FakeIdem idem = new Fakes.FakeIdem();
        service = new ReleaseService(releases, new Fakes.FakeRevisions(), apps, idem, doc -> compiled,
                store, bundles, probe, new ReleaseCommitter(releases, apps, idem), cache, stats);
    }

    @AfterEach
    void tearDown() { TenantContext.clear(); }

    @Test
    void missPopulatesCacheAndNextReadIsServableFromCache() {
        BundleRead first = service.readBundle(appId, 1L);
        assertEquals("MISS", first.cache());
        assertEquals(1, store.gets);
        assertArrayEquals(goodBytes, cache.data.get(cacheKey));

        BundleRead second = service.readBundle(appId, 1L);
        assertEquals("HIT", second.cache());
        assertEquals("schema-hash-cache", second.bundle().schemaHash());
        assertEquals(1, store.gets, "HIT 路径不得再读 RustFS");
        assertEquals(1L, stats.snapshot().get("bundle.cache.hit"));
        assertEquals(1L, stats.snapshot().get("bundle.cache.miss"));
    }

    @Test
    void hitStillVerifiesAndEvictsTamperedValueBeforeFallback() {
        service.readBundle(appId, 1L);
        String tampered = new String(goodBytes, StandardCharsets.UTF_8)
                .replace("schema-hash-cache", "schema-hash-tampered");
        cache.data.put(cacheKey, tampered.getBytes(StandardCharsets.UTF_8));

        BundleRead read = service.readBundle(appId, 1L);
        assertEquals("MISS", read.cache(), "坏值删 key 后应回源");
        assertEquals("schema-hash-cache", read.bundle().schemaHash());
        assertTrue(cache.deleted.contains(cacheKey));
        assertArrayEquals(goodBytes, cache.data.get(cacheKey), "回源值校验通过后才写回");
        assertEquals(1L, stats.snapshot().get("bundle.cache.bad_value"));
        assertEquals(2, store.gets);
    }

    @Test
    void corruptedJsonIsEvictedAndRevalidatedBeforeWriteBack() {
        cache.data.put(cacheKey, "not-json".getBytes(StandardCharsets.UTF_8));
        BundleRead read = service.readBundle(appId, 1L);
        assertEquals("MISS", read.cache());
        assertTrue(cache.deleted.contains(cacheKey));
        assertArrayEquals(goodBytes, cache.data.get(cacheKey));
        assertEquals(1L, stats.snapshot().get("bundle.cache.bad_value"));
    }

    @Test
    void redisFailureDegradesToStoreWithoutError() {
        cache.failGet = true;
        BundleRead read = service.readBundle(appId, 1L);
        assertEquals("MISS", read.cache());
        assertEquals("schema-hash-cache", read.bundle().schemaHash());
        assertEquals(1, store.gets);
        assertTrue(stats.snapshot().get("bundle.cache.redis_failure") >= 1);
    }

    @Test
    void authoritativeVerifyFailureReturns422AndNeverWritesBack() {
        String tampered = new String(goodBytes, StandardCharsets.UTF_8)
                .replace(source.signature(), "0".repeat(64));
        store.objects.put(objectKey, tampered.getBytes(StandardCharsets.UTF_8));

        BusinessException ex = assertThrows(BusinessException.class, () -> service.readBundle(appId, 1L));
        assertEquals("VALIDATION_FAILED", ex.error().name());
        assertEquals(422, ex.httpStatus());
        assertFalse(cache.data.containsKey(cacheKey), "校验失败绝不写回缓存");
    }

    /**
     * #108 A1 语义边界：存储不可用只在回源点映射 503；release 不存在的 404 与
     * 签名/schemaHash 校验失败的 422 均不受影响（A1 未触碰这两条路径）。
     */
    @Test
    void storageUnavailableReturns503While404And422SemanticsAreUnchanged() {
        // 404：release 记录在 store.get 之前查找，找不到仍是 NOT_FOUND。
        BusinessException notFound = assertThrows(BusinessException.class,
                () -> service.readBundle(appId, 999L));
        assertEquals("NOT_FOUND", notFound.error().name());
        assertEquals(404, notFound.httpStatus());

        // 503：RustFsObjectStore 已把 SDK 不可用映射为 BusinessException，回源点原样上抛。
        store.failWith = BusinessException.storageUnsupported(List.of("GetObject"));
        BusinessException unavailable = assertThrows(BusinessException.class,
                () -> service.readBundle(appId, 1L));
        assertEquals("STORAGE_UNSUPPORTED", unavailable.error().name());
        assertEquals(503, unavailable.httpStatus());
        assertTrue(((Map<?, ?>) unavailable.data()).containsKey("unsupportedOperations"));
        assertFalse(cache.data.containsKey(cacheKey), "存储不可用不得写缓存");

        // 422：回源字节验签失败仍按既有语义返回 VALIDATION_FAILED。
        store.failWith = null;
        String tampered = new String(goodBytes, StandardCharsets.UTF_8)
                .replace(source.signature(), "0".repeat(64));
        store.objects.put(objectKey, tampered.getBytes(StandardCharsets.UTF_8));
        BusinessException invalid = assertThrows(BusinessException.class,
                () -> service.readBundle(appId, 1L));
        assertEquals("VALIDATION_FAILED", invalid.error().name());
        assertEquals(422, invalid.httpStatus());
    }

    @Test
    void cacheKeyIsScopedByTenantId() {
        service.readBundle(appId, 1L);
        assertTrue(cache.data.containsKey(cacheKey));

        UUID otherTenant = UUID.randomUUID();
        // FakeReleases 不模拟 TenantLineConfig 的 SQL 租户过滤；手动镜像该租户的对象路径，
        // 让读链走到缓存构造处，验证 key 里的 tenant_id 段确实随上下文变化。
        store.put("bundles/" + otherTenant + "/" + bundleKey + ".json", goodBytes);
        TenantContext.set(otherTenant, UUID.randomUUID(), "other-tenant");
        service.readBundle(appId, 1L);
        assertTrue(cache.data.containsKey("bundle:" + otherTenant + ":" + bundleKey));
        assertEquals(2, cache.data.size(), "不同租户必须用不同 key，不得串数据");
    }
}
