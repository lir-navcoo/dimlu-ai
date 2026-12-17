package dev.dimlu.core.rbac;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.Fakes;
import dev.dimlu.core.app.application.AppService;
import dev.dimlu.core.app.domain.App;
import dev.dimlu.core.common.api.GlobalExceptionHandler;
import dev.dimlu.core.common.rbac.AppMembershipReader;
import dev.dimlu.core.common.rbac.RoleAuthorizer;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.draft.api.DraftController;
import dev.dimlu.core.draft.application.DraftImportService;
import dev.dimlu.core.draft.application.DraftService;
import dev.dimlu.core.draft.infra.DraftDo;
import dev.dimlu.core.draft.infra.DraftMapper;
import dev.dimlu.core.draft.infra.DraftRepositoryImpl;

/**
 * 共编 + RBAC 端点级合成语义（P4-SPEC-RBAC §8.2/§8.4/AC-RBAC-19）：
 * 两个 effective editor 同稿并发写 -> 409 REVISION_CONFLICT + currentVersion；
 * 以 currentVersion 重发 = 显式覆盖成功；旧 version 重发再次 409；
 * viewer 可读共享稿（draft:read 三值 Y）但不可写（403 draft:write）；
 * membership editor 升权只在该 app 生效。
 */
class CoEditConflictTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID APP = UUID.randomUUID();
    private static final UUID USER_A = UUID.randomUUID();
    private static final UUID USER_B = UUID.randomUUID();

    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        Fakes.FakeApps apps = new Fakes.FakeApps();
        apps.insert(new App(APP, TENANT, "coedit", "共编应用", "active", 0, 0, 1));
        AppService appService = new AppService(apps, new Fakes.FakePointers());

        // 内存 DraftMapper（与 XML 同语义：app 键控 + 租户过滤 + CAS）
        java.util.Map<String, DraftDo> rows = new ConcurrentHashMap<>();
        DraftMapper draftMapper = org.mockito.Mockito.mock(DraftMapper.class);
        org.mockito.Mockito.when(draftMapper.selectByApp(any()))
                .thenAnswer(inv -> rows.values().stream()
                        .filter(r -> r.getAppId().equals(inv.getArgument(0))
                                && r.getTenantId().equals(TenantContext.tenantId())
                                && r.getDeletedAt() == null)
                        .findFirst().orElse(null));
        org.mockito.Mockito.when(draftMapper.insert(any(DraftDo.class))).thenAnswer(inv -> {
            DraftDo d = inv.getArgument(0);
            // 模拟 TenantLine 注入 tenant_id
            if (d.getTenantId() == null) d.setTenantId(TenantContext.tenantId());
            rows.put(TenantContext.tenantId() + "|" + d.getAppId(), d);
            return 1;
        });
        org.mockito.Mockito.when(draftMapper.casUpdate(any(), anyLong(), any(), any())).thenAnswer(inv -> {
            UUID appId = inv.getArgument(0);
            long expected = inv.getArgument(1);
            DraftDo cur = rows.get(TenantContext.tenantId() + "|" + appId);
            if (cur == null || cur.getVersion() != expected) return 0;
            cur.setDocument(inv.getArgument(2));
            cur.setDocumentHash(inv.getArgument(3));
            cur.setVersion(cur.getVersion() + 1);
            cur.setUpdatedAt(java.time.Instant.now());
            return 1;
        });
        var drafts = new DraftRepositoryImpl(draftMapper);

        var service = new DraftService(drafts, appService, new dev.dimlu.core.common.json.StructuralValidator());
        var importService = new DraftImportService(drafts, new Fakes.FakeIdem(),
                appService, new dev.dimlu.core.common.json.StructuralValidator());
        // 读面（任一角色可读）与写面（draft:write）用同一 authorizer；membership reader 按需注入
        var authorizer = Fakes.jwtRoleAuthorizer((tenantId, appId, userId) -> Optional.empty());
        mvc = MockMvcBuilders.standaloneSetup(new DraftController(service, importService, authorizer))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private void userA() { TenantContext.set(TENANT, USER_A, "editor", "coedit-a"); }
    private void userB() { TenantContext.set(TENANT, USER_B, "editor", "coedit-b"); }
    private void viewer() { TenantContext.set(TENANT, USER_A, "viewer", "coedit-viewer"); }

    /** 合法 ApplicationSchema fixture（与 DraftEtagTest 同源）；schemaName 仅用于断言可辨识。 */
    private String body(String schemaName) throws Exception {
        try (var in = getClass().getResourceAsStream("/fixtures/page-one.json")) {
            com.fasterxml.jackson.databind.JsonNode schema = mapper.readTree(in);
            ((com.fasterxml.jackson.databind.node.ObjectNode) schema.get("pages").get(0))
                    .put("title", schemaName);
            return mapper.writeValueAsString(java.util.Map.of("schema", schema));
        }
    }

    // ---- AC-RBAC-19：同 version 起点 -> 后到者 409 + currentVersion -> 显式覆盖成功 ----

    @Test
    void concurrentWritersYield409WithCurrentVersionThenExplicitOverwrite() throws Exception {
        userA();
        mvc.perform(put("/api/v1/apps/{appId}/draft", APP)
                        .header("If-Match", "\"v1\"")
                        .contentType(MediaType.APPLICATION_JSON).content(body("from-a")))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"v1\""));

        // editor B 同 version 起点（If-Match v1）写入：409 REVISION_CONFLICT + currentVersion=1（A 已推进前 A 的 v1 尚未再写）
        // 先由 A 推进到 v2
        mvc.perform(put("/api/v1/apps/{appId}/draft", APP)
                        .header("If-Match", "\"v1\"")
                        .contentType(MediaType.APPLICATION_JSON).content(body("from-a-2")))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"v2\""));

        userB();
        // B 以旧 version v1 重发：409 + currentVersion=2
        mvc.perform(put("/api/v1/apps/{appId}/draft", APP)
                        .header("If-Match", "\"v1\"")
                        .contentType(MediaType.APPLICATION_JSON).content(body("from-b")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REVISION_CONFLICT"))
                .andExpect(jsonPath("$.data.currentVersion").value(2));

        // 显式覆盖（409 二选一之覆盖，§8.3）：以 currentVersion 重发成功
        mvc.perform(put("/api/v1/apps/{appId}/draft", APP)
                        .header("If-Match", "\"v2\"")
                        .contentType(MediaType.APPLICATION_JSON).content(body("from-b")))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"v3\""));

        // A 的旧 ETag 再回发：再次 409（乐观锁链不变，§8.2）
        userA();
        mvc.perform(put("/api/v1/apps/{appId}/draft", APP)
                        .header("If-Match", "\"v2\"")
                        .contentType(MediaType.APPLICATION_JSON).content(body("from-a-3")))
                .andExpect(status().isConflict());
    }

    // ---- AC-RBAC-05 + §8.1：viewer 可读共享稿，不可写 ----

    @Test
    void viewerCanReadSharedDraftButNotWrite() throws Exception {
        userA();
        mvc.perform(put("/api/v1/apps/{appId}/draft", APP)
                        .header("If-Match", "\"v1\"")
                        .contentType(MediaType.APPLICATION_JSON).content(body("shared")))
                .andExpect(status().isOk());

        viewer();
        // draft:read 三值 Y（「owner 才可读」叠加作废，§8.1）：viewer 可读共享稿
        mvc.perform(get("/api/v1/apps/{appId}/draft", APP))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.schema.pages[0].title").value("shared"));
        // draft:write viewer N：403 draft:write（§6.3 单形态）
        mvc.perform(put("/api/v1/apps/{appId}/draft", APP)
                        .header("If-Match", "\"v1\"")
                        .contentType(MediaType.APPLICATION_JSON).content(body("by-viewer")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.data.permission").value("draft:write"));
    }

    // ---- §8.4 合成细则：租户 viewer + membership editor 可写该 app、他 app 仍只读 ----

    @Test
    void membershipEditorElevatesOnlyOnItsApp() throws Exception {
        Fakes.FakeApps apps = new Fakes.FakeApps();
        apps.insert(new App(APP, TENANT, "coedit", "共编应用", "active", 0, 0, 1));
        App foreignApp = apps.insert(new App(UUID.randomUUID(), TENANT, "other", "其他应用", "active", 0, 0, 1));
        AppService appService = new AppService(apps, new Fakes.FakePointers());
        rebuildWithMembershipReader(appService);

        // 租户 viewer + APP 的 membership editor
        viewer();
        mvc.perform(put("/api/v1/apps/{appId}/draft", APP)
                        .header("If-Match", "\"v1\"")
                        .contentType(MediaType.APPLICATION_JSON).content(body("elevated")))
                .andExpect(status().isOk()); // membership editor 生效（该 app 内可写共享稿）
        // 其他 app 同端点仍 403（max 退化为租户级 viewer）
        mvc.perform(put("/api/v1/apps/{appId}/draft", foreignApp.id())
                        .header("If-Match", "\"v1\"")
                        .contentType(MediaType.APPLICATION_JSON).content(body("elsewhere")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.data.permission").value("draft:write"));
    }

    private void rebuildWithMembershipReader(AppService appService) {
        // membership reader：仅 (APP, USER_A) 授予 editor
        var drafts = new Fakes.FakeDrafts();
        var service = new DraftService(drafts, appService, new dev.dimlu.core.common.json.StructuralValidator());
        var importService = new DraftImportService(drafts, new Fakes.FakeIdem(),
                appService, new dev.dimlu.core.common.json.StructuralValidator());
        AppMembershipReader reader = (tenantId, appId, userId) ->
                appId.equals(APP) && userId.equals(USER_A)
                        ? Optional.of(RoleAuthorizer.Role.EDITOR) : Optional.<RoleAuthorizer.Role>empty();
        var authorizer = Fakes.jwtRoleAuthorizer(reader);
        mvc = MockMvcBuilders.standaloneSetup(new DraftController(service, importService, authorizer))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }
}
