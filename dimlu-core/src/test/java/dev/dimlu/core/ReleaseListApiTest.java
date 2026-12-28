package dev.dimlu.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.app.application.AppService;
import dev.dimlu.core.common.api.GlobalExceptionHandler;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.pointer.domain.DeploymentPointer;
import dev.dimlu.core.release.api.ReleaseController;
import dev.dimlu.core.release.application.BundleBuilder;
import dev.dimlu.core.release.application.ReleaseCommitter;
import dev.dimlu.core.release.application.ReleaseService;
import dev.dimlu.core.release.domain.Release;
import dev.dimlu.core.release.port.CompileGatePort;
import dev.dimlu.core.release.port.IdempotencyRepository;
import dev.dimlu.core.release.port.ObjectStorePort;
import dev.dimlu.core.revision.port.RevisionRepository;
import dev.dimlu.core.storage.application.StorageProbeService;

/**
 * P2 #15 releases 分页列表（P2-SPEC §3.2 / AC-P2-11/12）：
 * release_no DESC、activated 与 deployment_pointer 一致（至多一条 true）、
 * 无 release 返回 200 空列表（不是 404）、分页契约与 #12 相同。
 * 不返回 signature/bundleKey/ir——防伪边界在 bundle 读取端点（P1 §6.4.2）。
 */
class ReleaseListApiTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final UUID tenant = UUID.randomUUID();
    private final UUID user = UUID.randomUUID();

    private Fakes.FakeApps apps;
    private Fakes.FakePointers pointers;
    private Fakes.FakeReleases releases;
    private AppService appService;
    private MockMvc releasesMvc;

    @BeforeEach
    void setUp() {
        TenantContext.set(tenant, user, "release-list-test");
        apps = new Fakes.FakeApps();
        pointers = new Fakes.FakePointers();
        releases = new Fakes.FakeReleases();
        appService = new AppService(apps, pointers);

        ReleaseService releaseService = new ReleaseService(
                releases, mock(RevisionRepository.class), apps, mock(IdempotencyRepository.class),
                mock(CompileGatePort.class), mock(ObjectStorePort.class), mock(BundleBuilder.class),
                mock(StorageProbeService.class), mock(ReleaseCommitter.class));

        releasesMvc = MockMvcBuilders.standaloneSetup(
                        new ReleaseController(releaseService, pointers, mock(RevisionRepository.class), Fakes.envRoleAuthorizer()))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    private UUID createApp(String appKey) {
        return appService.create(appKey, "title-" + appKey).id();
    }

    private JsonNode dataOf(MvcResult result) throws Exception {
        return mapper.readTree(result.getResponse().getContentAsString()).path("data");
    }

    private Release insertRelease(UUID appId, long releaseNo) {
        Release r = new Release(UUID.randomUUID(), appId, releaseNo, UUID.randomUUID(),
                "bundle-" + releaseNo, 1024L * releaseNo, "ir-v1", "compiler-1",
                "hash-" + releaseNo, "diag-1", "[]", "sig", "test-v1", null, Instant.now());
        releases.insert(r);
        releases.revisionNoByRelease.put(r.id(), 100L + releaseNo);
        return r;
    }

    // ---- AC-P2-12：无 release -> 200 空列表，不是 404 ----

    @Test
    void releasesWithoutAnyReleaseReturns200EmptyListNot404() throws Exception {
        UUID appId = createApp("nrel");

        releasesMvc.perform(get("/api/v1/apps/{appId}/releases", appId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(0))
                .andExpect(jsonPath("$.data.items").isEmpty());
    }

    // ---- AC-P2-04：app 不存在 / 越权 -> 404 ----

    @Test
    void releasesOnMissingAppReturns404() throws Exception {
        releasesMvc.perform(get("/api/v1/apps/{appId}/releases", UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    // ---- AC-P2-11：release_no DESC + activated 至多一条 true ----

    @Test
    void releasesOrderedDescWithAtMostOneActivated() throws Exception {
        UUID appId = createApp("rel1");
        Release r1 = insertRelease(appId, 1);
        Release r2 = insertRelease(appId, 2);
        Release r3 = insertRelease(appId, 3);
        pointers.insert(new DeploymentPointer(UUID.randomUUID(), appId, r2.id(), 1L,
                Instant.now(), user));

        MvcResult result = releasesMvc.perform(get("/api/v1/apps/{appId}/releases", appId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(3))
                .andExpect(jsonPath("$.data.items.length()").value(3))
                .andReturn();
        JsonNode items = dataOf(result).path("items");
        assertEquals(3, items.get(0).path("releaseNo").asLong());
        assertEquals(2, items.get(1).path("releaseNo").asLong());
        assertEquals(1, items.get(2).path("releaseNo").asLong());
        assertTrue(items.get(1).path("activated").asBoolean());
        assertFalse(items.get(0).path("activated").asBoolean());
        assertFalse(items.get(2).path("activated").asBoolean());
        assertEquals(103L, items.get(0).path("revisionNo").asLong());
        // 契约字段齐全；不含 signature/bundleKey/ir（防伪边界在 bundle 读取端点）
        assertTrue(items.get(0).has("bundleSize"));
        assertTrue(items.get(0).has("keyId"));
        assertTrue(items.get(0).has("createdAt"));
        assertFalse(items.get(0).has("signature"));
        assertFalse(items.get(0).has("bundleKey"));
    }

    @Test
    void releasesPaginated() throws Exception {
        UUID appId = createApp("rel2");
        insertRelease(appId, 1);
        insertRelease(appId, 2);
        insertRelease(appId, 3);

        releasesMvc.perform(get("/api/v1/apps/{appId}/releases", appId)
                        .param("page", "2").param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(3))
                .andExpect(jsonPath("$.data.page").value(2))
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.hasMore").value(false));

        releasesMvc.perform(get("/api/v1/apps/{appId}/releases", appId).param("limit", "101"))
                .andExpect(status().isBadRequest());
    }

    /** O4 修复：release 空 revisionId 返回 400，不得 NPE→500。 */
    @Test
    void emptyRevisionIdReturns400Not500() throws Exception {
        UUID appId = createApp("rel-empty-rev");
        releasesMvc.perform(post("/api/v1/apps/{appId}/releases", appId)
                        .header("Idempotency-Key", "e2e-empty-rev-" + System.nanoTime())
                        .contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }
}
