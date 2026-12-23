package dev.dimlu.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

import java.io.InputStream;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DuplicateKeyException;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.app.application.AppService;
import dev.dimlu.core.app.domain.App;
import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.api.ErrorCode;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.common.json.CanonicalJson;
import dev.dimlu.core.common.json.StructuralValidator;
import dev.dimlu.core.draft.api.DraftController;
import dev.dimlu.core.draft.application.DraftImportService;
import dev.dimlu.core.draft.application.DraftService;
import dev.dimlu.core.draft.domain.Draft;

/**
 * F-3a/b（QA P2-D）回归：真并发唯一约束冲突不得漏成 500 INTERNAL_ERROR。
 * - F-3a：POST /apps 撞 uq_app_tenant_key -> 400 VALIDATION_FAILED duplicate（P2-SPEC §5.2 S1 编排器自愈采用）；
 * - F-3b：POST /draft/import 撞 uq_draft_app（P4-B5 换绑）-> 既有 409 三选一冲突语义（serverVersion/serverHash/localHash）；
 * - 非 Unique 违规的其他 DataAccessException 不转译、原样上抛（不误吞）。
 * Spring 仅对唯一约束（PG 23505）抛 DuplicateKeyException，故按异常类型判定即可精确转译。
 */
class ConcurrencyConflictTranslationTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final UUID tenant = UUID.randomUUID();
    private final UUID user = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        TenantContext.set(tenant, user, "concurrency-test");
    }

    private JsonNode fixture() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/fixtures/page-one.json")) {
            return mapper.readTree(in);
        }
    }

    // ---- F-3a：POST /apps 并发同 appKey ----

    @Test
    void concurrentCreateSameAppKeyTranslatesTo400Duplicate() {
        Fakes.FakeApps apps = new Fakes.FakeApps() {
            @Override public App insert(App app) { throw new DuplicateKeyException("uq_app_tenant_key"); }
        };
        AppService service = new AppService(apps, new Fakes.FakePointers());

        BusinessException ex = assertThrows(BusinessException.class, () -> service.create("race-key", "名字"));
        assertEquals(ErrorCode.VALIDATION_FAILED, ex.error());
        assertEquals(400, ex.httpStatus());
        Map<?, ?> issue = ((List<?>) ex.data()).stream().map(Map.class::cast).findFirst().orElseThrow();
        assertEquals("duplicate", issue.get("code"));
        assertEquals("/appKey", issue.get("path"));
    }

    @Test
    void concurrentCreateLoserDoesNotSwallowNonUniqueFailures() {
        Fakes.FakeApps apps = new Fakes.FakeApps() {
            @Override public App insert(App app) {
                throw new DataAccessResourceFailureException("connection lost");
            }
        };
        AppService service = new AppService(apps, new Fakes.FakePointers());

        assertThrows(DataAccessResourceFailureException.class, () -> service.create("race2", "名字"));
    }

    // ---- F-3b：POST /draft/import 并发同 owner 首建 ----

    @Test
    void concurrentImportSameOwnerTranslatesTo409Conflict() throws Exception {
        JsonNode schema = fixture();
        Fakes.FakeApps apps = new Fakes.FakeApps();
        App app = new AppService(apps, new Fakes.FakePointers()).create("race-import", "名字");

        Draft winner = new Draft(UUID.randomUUID(), app.id(), user, 1L, schema.toString(),
                CanonicalJson.sha256(schema), StructuralValidator.SCHEMA_VERSION, Instant.now());
        Fakes.FakeDrafts drafts = new Fakes.FakeDrafts() {
            @Override public Draft insert(Draft d) { throw new DuplicateKeyException("uq_draft_app"); }
            @Override public Optional<Draft> findByApp(UUID appId) {
                // 事务已回滚后的重读：并发胜者的草稿此刻可见
                Optional<Draft> existing = super.findByApp(appId);
                return existing.isPresent() ? existing : Optional.of(winner);
            }
        };
        DraftImportService importService = new DraftImportService(drafts, new Fakes.FakeIdem(),
                new AppService(apps, new Fakes.FakePointers()), new StructuralValidator());
        DraftController controller = new DraftController(mock(DraftService.class), importService, Fakes.envRoleAuthorizer());

        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.importDraft(app.id(), "race-key-1",
                        new DraftController.ImportDraftRequest("2026-01-01", schema, "local-hash-x")));
        assertEquals(ErrorCode.REVISION_CONFLICT, ex.error());
        assertEquals(409, ex.httpStatus());
        Map<?, ?> data = (Map<?, ?>) ex.data();
        assertEquals(1L, data.get("serverVersion"));
        assertEquals(winner.documentHash(), data.get("serverHash"));
        assertEquals("local-hash-x", data.get("localHash"));
    }

    @Test
    void concurrentImportDoesNotSwallowNonUniqueFailures() throws Exception {
        JsonNode schema = fixture();
        Fakes.FakeApps apps = new Fakes.FakeApps();
        App app = new AppService(apps, new Fakes.FakePointers()).create("race-import2", "名字");
        Fakes.FakeDrafts drafts = new Fakes.FakeDrafts() {
            @Override public Draft insert(Draft d) {
                throw new DataAccessResourceFailureException("connection lost");
            }
        };
        DraftImportService importService = new DraftImportService(drafts, new Fakes.FakeIdem(),
                new AppService(apps, new Fakes.FakePointers()), new StructuralValidator());
        DraftController controller = new DraftController(mock(DraftService.class), importService, Fakes.envRoleAuthorizer());

        assertThrows(DataAccessResourceFailureException.class,
                () -> controller.importDraft(app.id(), "race-key-2",
                        new DraftController.ImportDraftRequest("2026-01-01", schema, "local-hash-y")));
    }

    // ---- P2-3：PUT /draft 首建并发撞 uq_draft_app ----

    @Test
    void concurrentFirstPutSameAppTranslatesTo409WithCurrentVersion() throws Exception {
        JsonNode schema = fixture();
        Fakes.FakeApps apps = new Fakes.FakeApps();
        App app = new AppService(apps, new Fakes.FakePointers()).create("race-put", "名字");

        Draft winner = new Draft(UUID.randomUUID(), app.id(), user, 1L, schema.toString(),
                CanonicalJson.sha256(schema), StructuralValidator.SCHEMA_VERSION, Instant.now());
        java.util.concurrent.atomic.AtomicInteger reads = new java.util.concurrent.atomic.AtomicInteger();
        Fakes.FakeDrafts drafts = new Fakes.FakeDrafts() {
            @Override public Draft insert(Draft d) { throw new DuplicateKeyException("uq_draft_app"); }
            @Override public Optional<Draft> findByApp(UUID appId) {
                // 首建竞态：save 首次读为空 -> insert 撞唯一约束；回滚后重读才见胜者草稿
                return reads.getAndIncrement() == 0 ? Optional.empty() : Optional.of(winner);
            }
        };
        DraftService service = new DraftService(drafts,
                new AppService(apps, new Fakes.FakePointers()), new StructuralValidator());
        DraftController controller = new DraftController(service, mock(DraftImportService.class),
                Fakes.envRoleAuthorizer());

        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.save(app.id(), "v1", new DraftController.SaveDraftRequest(schema)));
        assertEquals(ErrorCode.REVISION_CONFLICT, ex.error());
        assertEquals(409, ex.httpStatus());
        Map<?, ?> data = (Map<?, ?>) ex.data();
        assertEquals(1L, data.get("currentVersion"));
    }

    @Test
    void concurrentFirstPutDoesNotSwallowNonUniqueFailures() throws Exception {
        JsonNode schema = fixture();
        Fakes.FakeApps apps = new Fakes.FakeApps();
        App app = new AppService(apps, new Fakes.FakePointers()).create("race-put2", "名字");
        Fakes.FakeDrafts drafts = new Fakes.FakeDrafts() {
            @Override public Draft insert(Draft d) {
                throw new DataAccessResourceFailureException("connection lost");
            }
        };
        DraftService service = new DraftService(drafts,
                new AppService(apps, new Fakes.FakePointers()), new StructuralValidator());
        DraftController controller = new DraftController(service, mock(DraftImportService.class),
                Fakes.envRoleAuthorizer());

        assertThrows(DataAccessResourceFailureException.class,
                () -> controller.save(app.id(), "v1", new DraftController.SaveDraftRequest(schema)));
    }

    // ---- A-1（QA advisory）：localHash 契约非必填，冲突载荷不得 NPE ----

    @Test
    void concurrentImportConflictToleratesMissingLocalHash() throws Exception {
        JsonNode schema = fixture();
        Fakes.FakeApps apps = new Fakes.FakeApps();
        App app = new AppService(apps, new Fakes.FakePointers()).create("race-import3", "名字");

        Draft winner = new Draft(UUID.randomUUID(), app.id(), user, 1L, schema.toString(),
                CanonicalJson.sha256(schema), StructuralValidator.SCHEMA_VERSION, Instant.now());
        Fakes.FakeDrafts drafts = new Fakes.FakeDrafts() {
            @Override public Draft insert(Draft d) { throw new DuplicateKeyException("uq_draft_app"); }
            @Override public Optional<Draft> findByApp(UUID appId) {
                Optional<Draft> existing = super.findByApp(appId);
                return existing.isPresent() ? existing : Optional.of(winner);
            }
        };
        DraftImportService importService = new DraftImportService(drafts, new Fakes.FakeIdem(),
                new AppService(apps, new Fakes.FakePointers()), new StructuralValidator());
        DraftController controller = new DraftController(mock(DraftService.class), importService, Fakes.envRoleAuthorizer());

        // localHash 为 null：修复前 Map.of 直接 NPE -> 500
        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.importDraft(app.id(), "race-key-3",
                        new DraftController.ImportDraftRequest("2026-01-01", schema, null)));
        assertEquals(ErrorCode.REVISION_CONFLICT, ex.error());
        assertEquals(409, ex.httpStatus());
        Map<?, ?> data = (Map<?, ?>) ex.data();
        assertEquals(1L, data.get("serverVersion"));
        assertEquals(winner.documentHash(), data.get("serverHash"));
        assertEquals(false, data.containsKey("localHash"));
    }
}
