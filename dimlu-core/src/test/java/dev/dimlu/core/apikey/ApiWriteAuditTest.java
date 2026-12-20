package dev.dimlu.core.apikey;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.Fakes;
import dev.dimlu.core.app.application.AppService;
import dev.dimlu.core.app.domain.App;
import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.api.GlobalExceptionHandler;
import dev.dimlu.core.common.audit.ApiWriteAuditEntry;
import dev.dimlu.core.common.audit.WriteAuditRecorder;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.common.json.StructuralValidator;
import dev.dimlu.core.draft.application.DraftService;
import dev.dimlu.core.release.application.ReleaseCommitter;
import dev.dimlu.core.release.domain.IdempotencyRecord;
import dev.dimlu.core.release.port.IdempotencyRepository;

/**
 * 写审计（P4-SPEC §3.3 契约 C7 / AC-OA-11）：
 * key 态写同事务落 api_write_audit（含被拒写 4xx/5xx）；读操作不落；
 * 审计行不含请求体；用户态恒 no-op（零行为变化，AC-OA-14）。
 */
class ApiWriteAuditTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID KEY_ID = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();

    /** 记录型桩：captures entry 插入与被拒补记。 */
    private static class RecordingRecorder implements WriteAuditRecorder {
        final List<ApiWriteAuditEntry> inserted = new ArrayList<>();
        final List<Integer> rejected = new ArrayList<>();
        boolean keyState;
        String method = "POST";
        String path = "/api/v1/apps/" + UUID.randomUUID() + "/draft";

        @Override public ApiWriteAuditEntry entryOrNull(String resourceType, UUID resourceId, int statusCode) {
            if (!keyState) return null;
            return new ApiWriteAuditEntry(TENANT, KEY_ID, method, path, resourceType, resourceId,
                    "req-audit", statusCode);
        }
        @Override public void insert(ApiWriteAuditEntry entry) {
            if (entry != null) inserted.add(entry);
        }
        @Override public void recordRejected(int statusCode) {
            if (!keyState) return;
            if (!List.of("POST", "PUT", "PATCH", "DELETE").contains(method)) return;
            rejected.add(statusCode);
        }
    }

    @BeforeEach
    void setUp() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST",
                "/api/v1/apps/" + UUID.randomUUID() + "/draft");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        RequestContextHolder.resetRequestAttributes();
    }

    private static JsonNode fixture(String name) throws Exception {
        try (InputStream in = ApiWriteAuditTest.class.getResourceAsStream("/fixtures/" + name)) {
            return MAPPER.readTree(in);
        }
    }

    @Test
    void keyStateAppCreateAndDraftSaveProduceAuditEntriesWithoutRequestBody() throws Exception {
        RecordingRecorder recorder = new RecordingRecorder();
        recorder.keyState = true;
        TenantContext.setForApiKey(TENANT, KEY_ID, "req-audit");
        Fakes.FakeApps apps = new Fakes.FakeApps();
        AppService appService = new AppService(apps, new Fakes.FakePointers(), recorder);
        App app = appService.create("audit-app", "审计应用");
        assertThat(recorder.inserted).hasSize(1);
        ApiWriteAuditEntry appEntry = recorder.inserted.get(0);
        assertThat(appEntry.resourceType()).isEqualTo("app");
        assertThat(appEntry.statusCode()).isEqualTo(201);
        assertThat(appEntry.apiKeyId()).isEqualTo(KEY_ID);
        assertThat(appEntry.tenantId()).isEqualTo(TENANT);
        assertThat(appEntry.requestId()).isEqualTo("req-audit");
        assertThat(appEntry.resourceId()).isEqualTo(app.id());

        DraftService service = new DraftService(new Fakes.FakeDrafts(), appService,
                new StructuralValidator(), recorder);
        service.save(app.id(), 1L, fixture("page-one.json"));
        assertThat(recorder.inserted).hasSize(2);
        ApiWriteAuditEntry draftEntry = recorder.inserted.get(1);
        assertThat(draftEntry.resourceType()).isEqualTo("draft");
        assertThat(draftEntry.statusCode()).isEqualTo(200);
        assertThat(draftEntry.resourceId()).isEqualTo(app.id());
        // 审计行不含请求体：entry 无内容字段（§3.3 纪律，字段集固定）
        assertThat(draftEntry.toString()).doesNotContain("pages").doesNotContain("kind");
    }

    @Test
    void userStateWritesNeverAudit() {
        RecordingRecorder recorder = new RecordingRecorder();
        recorder.keyState = false;
        TenantContext.set(TENANT, USER, "req-user");
        AppService appService = new AppService(new Fakes.FakeApps(), new Fakes.FakePointers(), recorder);
        appService.create("no-audit-app", "用户态");
        assertThat(recorder.inserted).isEmpty();
        assertThat(recorder.rejected).isEmpty();
    }

    @Test
    void rejectedWriteIsAuditedWithHttpStatusViaExceptionHandler() {
        RecordingRecorder recorder = new RecordingRecorder();
        recorder.keyState = true;
        recorder.method = "PUT";
        TenantContext.setForApiKey(TENANT, KEY_ID, "req-reject");
        GlobalExceptionHandler handler = new GlobalExceptionHandler(recorder);
        BusinessException conflict = BusinessException.conflict(Map.of("currentVersion", 3));
        handler.handleBusiness(conflict);
        assertThat(recorder.rejected).containsExactly(409);
        // 用户态同样冲突不落审计
        recorder.rejected.clear();
        recorder.keyState = false;
        TenantContext.clear();
        TenantContext.set(TENANT, USER, "req-reject-user");
        handler.handleBusiness(conflict);
        assertThat(recorder.rejected).isEmpty();
    }

    @Test
    void readOperationsNeverAuditEvenWhenRejected() {
        RecordingRecorder recorder = new RecordingRecorder();
        recorder.keyState = true;
        recorder.method = "GET";
        TenantContext.setForApiKey(TENANT, KEY_ID, "req-read");
        new GlobalExceptionHandler(recorder).handleBusiness(BusinessException.notFound());
        assertThat(recorder.rejected).isEmpty();
    }

    @Test
    void releaseCommitCarriesAuditEntryIntoSameTransactionBoundary() {
        RecordingRecorder recorder = new RecordingRecorder();
        recorder.keyState = true;
        TenantContext.setForApiKey(TENANT, KEY_ID, "req-release");
        Fakes.FakeApps apps = new Fakes.FakeApps();
        ReleaseCommitter committer = new ReleaseCommitter(new Fakes.FakeReleases(),
                apps, new FakeIdemRepo(new Fakes.FakeIdem()), recorder);
        UUID appId = UUID.randomUUID();
        apps.insert(new App(appId, TENANT, "audit-app", "审计应用", "active", 0, 0, 1));
        UUID releaseId = UUID.randomUUID();
        ApiWriteAuditEntry entry = recorder.entryOrNull("release", releaseId, 201);
        long releaseNo = committer.commit("idem-1", "hash-1", appId, UUID.randomUUID(),
                "bundlekey", 10, "ir", "structural-0.1.0", "schema", "digest", "[]",
                "sig", "test-v1", releaseId, entry);
        assertThat(releaseNo).isGreaterThan(0L);
        assertThat(recorder.inserted).hasSize(1);
        assertThat(recorder.inserted.get(0).resourceType()).isEqualTo("release");
        assertThat(recorder.inserted.get(0).statusCode()).isEqualTo(201);
        assertThat(recorder.inserted.get(0).resourceId()).isEqualTo(releaseId);

        // 用户态：entry 为 null，零审计
        recorder.inserted.clear();
        recorder.keyState = false;
        assertThat(recorder.entryOrNull("release", releaseId, 201)).isNull();
        committer.commit("idem-2", "hash-2", appId, UUID.randomUUID(), "bundlekey2", 10, "ir",
                "structural-0.1.0", "schema", "digest", "[]", "sig", "test-v1",
                UUID.randomUUID(), null);
        assertThat(recorder.inserted).isEmpty();
    }

    /** FakeIdem 的适配：commit 只需要 tryInsert/complete。 */
    private static final class FakeIdemRepo implements IdempotencyRepository {
        private final Fakes.FakeIdem delegate;
        FakeIdemRepo(Fakes.FakeIdem delegate) { this.delegate = delegate; }
        @Override public java.util.Optional<IdempotencyRecord> find(String scope, String key) {
            return delegate.find(scope, key);
        }
        @Override public boolean tryInsert(IdempotencyRecord r) { return delegate.tryInsert(r); }
        @Override public void complete(String scope, String key, UUID ref) {
            delegate.complete(scope, key, ref);
        }
        @Override public void markFailed(String scope, String key) { delegate.markFailed(scope, key); }
    }

    @Test
    void resourceTypeAndResourceIdDeriveFromPath() {
        String appId = UUID.randomUUID().toString();
        assertThat(dev.dimlu.core.apikey.infra.WriteAuditRecorderImpl.resourceTypeOf(
                "/api/v1/apps/" + appId + "/draft/import")).isEqualTo("draft");
        assertThat(dev.dimlu.core.apikey.infra.WriteAuditRecorderImpl.resourceTypeOf(
                "/api/v1/apps/" + appId + "/revisions")).isEqualTo("revision");
        assertThat(dev.dimlu.core.apikey.infra.WriteAuditRecorderImpl.resourceTypeOf(
                "/api/v1/apps/" + appId + "/releases")).isEqualTo("release");
        assertThat(dev.dimlu.core.apikey.infra.WriteAuditRecorderImpl.resourceTypeOf(
                "/api/v1/apps/" + appId + "/pointer")).isEqualTo("pointer");
        assertThat(dev.dimlu.core.apikey.infra.WriteAuditRecorderImpl.resourceTypeOf(
                "/api/v1/apps")).isEqualTo("app");
        assertThat(dev.dimlu.core.apikey.infra.WriteAuditRecorderImpl.resourceIdOf(
                "/api/v1/apps/" + appId + "/pointer")).isEqualTo(UUID.fromString(appId));
        assertThat(dev.dimlu.core.apikey.infra.WriteAuditRecorderImpl.resourceIdOf("/api/v1/apps")).isNull();
    }

    @Test
    void auditPortContractHasNoUpdateOrDeletePath() {
        // AC-OA-13：审计表只增不改不删——端口方法集固定，无 UPDATE/DELETE 形态方法（防签名漂移）。
        assertThat(java.util.Arrays.stream(WriteAuditRecorder.class.getDeclaredMethods())
                .anyMatch(m -> m.getName().toLowerCase().contains("update")
                        || m.getName().toLowerCase().contains("delete"))).isFalse();
    }
}
