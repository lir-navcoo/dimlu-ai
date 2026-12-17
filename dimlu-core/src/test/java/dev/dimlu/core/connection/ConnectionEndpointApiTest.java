package dev.dimlu.core.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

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
import dev.dimlu.core.common.config.AuthModeGuard;
import dev.dimlu.core.common.config.DataModeGuard;
import dev.dimlu.core.common.config.DimluProperties;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.common.vault.CredentialVault;
import dev.dimlu.core.connection.api.ConnectionController;
import dev.dimlu.core.connection.application.ConnectionService;
import dev.dimlu.core.connection.application.ConnectionTester;
import dev.dimlu.core.data.application.ConnectionCredentialResolver;
import dev.dimlu.core.data.application.HttpOutboundClient;
import dev.dimlu.core.data.application.SqlTemplateExecutor;
import dev.dimlu.core.data.infra.DataConnectionDo;
import dev.dimlu.core.data.infra.DataConnectionMapper;
import dev.dimlu.core.data.infra.DataConnectionRepositoryImpl;
import dev.dimlu.core.data.port.DataConnectionRepository;

/**
 * 连接管理端点（P4-SPEC-INTEGRATION §5.2，#38–42；AC-INT-02..06/13）：
 * 鉴权形态逐字复用 C4 #35–37 裁决（connection:manage admin only / 跨租户 404 / DELETE 二次 404 /
 * 软删不复活）、凭据二选一互斥 422（细则 6）、credentialSource 回显（加密模式不回 credentialEnv，
 * 明文/密文零回显）、#42 只测已存连接（内联 endpoint 422，AC-INT-06）、env 模式 404（AC-INT-13）。
 * 内存 Mapper 模拟与真实 SQL 同语义。
 */
class ConnectionEndpointApiTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID ADMIN = UUID.randomUUID();
    private static final UUID APP = UUID.randomUUID();
    private static final UUID OTHER_TENANT_APP = UUID.randomUUID();
    private static final String MASTER_KEY = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";

    private MockMvc mvc;
    private MockMvc envMvc;
    private UUID editorId;
    private UUID viewerId;
    private final Map<UUID, DataConnectionDo> rows = new ConcurrentHashMap<>();

    @BeforeEach
    void setUp() {
        DataConnectionMapper mapper = org.mockito.Mockito.mock(DataConnectionMapper.class);
        doAnswer((InvocationOnMock inv) -> {
            DataConnectionDo d = inv.getArgument(0);
            rows.put(d.getId(), d);
            return 1;
        }).when(mapper).insert(any(DataConnectionDo.class));
        org.mockito.Mockito.when(mapper.selectByAppAndName(any(), any())).thenAnswer(inv ->
                active().filter(r -> r.getAppId().equals(inv.getArgument(0))
                        && r.getName().equals(inv.getArgument(1))).findFirst().orElse(null));
        org.mockito.Mockito.when(mapper.selectByAppAndId(any(), any())).thenAnswer(inv ->
                active().filter(r -> r.getAppId().equals(inv.getArgument(0))
                        && r.getId().equals(inv.getArgument(1))).findFirst().orElse(null));
        org.mockito.Mockito.when(mapper.selectPageByApp(any(), any(), anyLong(), anyInt())).thenAnswer(inv -> {
            String kind = inv.getArgument(1);
            List<DataConnectionDo> all = active()
                    .filter(r -> r.getAppId().equals(inv.getArgument(0)))
                    .filter(r -> kind == null || kind.isBlank() || kind.equals(r.getKind()))
                    .sorted(java.util.Comparator.comparing(DataConnectionDo::getCreatedAt)
                            .thenComparing(DataConnectionDo::getId))
                    .toList();
            long offset = ((Number) inv.getArgument(2)).longValue();
            int limit = ((Number) inv.getArgument(3)).intValue();
            return all.stream().skip(offset).limit(limit).collect(Collectors.toList());
        });
        org.mockito.Mockito.when(mapper.countByApp(any(), any())).thenAnswer(inv -> {
            String kind = inv.getArgument(1);
            return active().filter(r -> r.getAppId().equals(inv.getArgument(0)))
                    .filter(r -> kind == null || kind.isBlank() || kind.equals(r.getKind())).count();
        });
        org.mockito.Mockito.when(mapper.softDeleteById(any(), any())).thenAnswer(inv -> {
            DataConnectionDo r = rows.get((UUID) inv.getArgument(1));
            if (r == null || !r.getAppId().equals(inv.getArgument(0)) || r.getDeletedAt() != null) return 0;
            r.setDeletedAt(Instant.now());
            r.setUpdatedAt(Instant.now());
            return 1;
        });
        org.mockito.Mockito.when(mapper.updateRow(any(), any(), any(), any(), any(), any(), any()))
                .thenAnswer(inv -> {
                    DataConnectionDo r = rows.get((UUID) inv.getArgument(1));
                    if (r == null || !r.getAppId().equals(inv.getArgument(0)) || r.getDeletedAt() != null) return 0;
                    r.setName(inv.getArgument(2));
                    r.setKind(inv.getArgument(3));
                    r.setEndpoint(inv.getArgument(4));
                    r.setCredentialEnv(inv.getArgument(5));
                    r.setCredentialCipher(inv.getArgument(6));
                    r.setUpdatedAt(Instant.now());
                    return 1;
                });

        DataConnectionRepository repository = new DataConnectionRepositoryImpl(mapper);
        Fakes.FakeApps apps = new Fakes.FakeApps();
        apps.insert(new App(APP, TENANT, "conn-app", "连接应用", "active", 0, 0, 1));
        AppService appService = new AppService(apps, new Fakes.FakePointers());

        DimluProperties vaultProps = new DimluProperties();
        vaultProps.getCredentials().setMasterKey(MASTER_KEY);
        CredentialVault vault = new CredentialVault(vaultProps);
        ConnectionCredentialResolver resolver = new ConnectionCredentialResolver(vault);
        ConnectionService service = new ConnectionService(repository, appService, vault);
        ConnectionTester tester = new ConnectionTester(resolver, new SqlTemplateExecutor(),
                new HttpOutboundClient(dataGuard("")));

        var controller = new ConnectionController(service, tester, jwtGuard(),
                Fakes.jwtRoleAuthorizer(Fakes.noMemberships()));
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        envMvc = MockMvcBuilders.standaloneSetup(new ConnectionController(service, tester,
                envGuard(), Fakes.envRoleAuthorizer()))
                .setControllerAdvice(new GlobalExceptionHandler()).build();

        editorId = UUID.randomUUID();
        viewerId = UUID.randomUUID();
    }

    private java.util.stream.Stream<DataConnectionDo> active() {
        return rows.values().stream().filter(r -> r.getDeletedAt() == null);
    }

    private static AuthModeGuard jwtGuard() {
        DimluProperties props = new DimluProperties();
        props.getAuth().setMode("jwt");
        props.getAuth().setJwtSecret("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef");
        return new AuthModeGuard(props);
    }

    private static AuthModeGuard envGuard() {
        DimluProperties props = new DimluProperties();
        props.setTenantId(TENANT);
        props.setUserId(ADMIN);
        props.getAuth().setMode("env");
        return new AuthModeGuard(props);
    }

    private static DataModeGuard dataGuard(String allowlist) {
        DimluProperties props = new DimluProperties();
        props.getData().setHttpAllowlist(allowlist);
        return new dev.dimlu.core.common.config.DataModeGuard(props);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private void context(UUID userId, String role) {
        TenantContext.set(TENANT, userId, role, "connection-test");
    }

    private String body(Object fields) throws Exception {
        return MAPPER.writeValueAsString(fields);
    }

    // ---- AC-INT-02：#39 创建（校验 + 201 + 重名 422）----

    @Test
    void adminCreatesConnectionWithEnvReferenceReturns201() throws Exception {
        context(ADMIN, "admin");
        mvc.perform(post("/api/v1/apps/{appId}/connections", APP).contentType(MediaType.APPLICATION_JSON)
                        .content(body(Map.of("name", "ops-db", "kind", "postgres",
                                "endpoint", "jdbc:postgresql://127.0.0.1:1/x",
                                "credentialEnv", "DIMLU_C2_OPS_DB"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id").isNotEmpty())
                .andExpect(jsonPath("$.data.name").value("ops-db"))
                .andExpect(jsonPath("$.data.credentialSource").value("env"));
    }

    @Test
    void duplicateNameIsRejectedWithFieldDuplicate() throws Exception {
        context(ADMIN, "admin");
        String payload = body(Map.of("name", "ops-db", "kind", "http",
                "endpoint", "http://example.invalid", "credentialEnv", "DIMLU_C2_HOOK"));
        mvc.perform(post("/api/v1/apps/{appId}/connections", APP)
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isCreated());
        // 重名（活跃行）422 + issue field.duplicate（重试不产生双行）
        mvc.perform(post("/api/v1/apps/{appId}/connections", APP)
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.data.issues[0].code").value("field.duplicate"));
        assertThat(active().filter(r -> r.getName().equals("ops-db"))).hasSize(1);
    }

    @Test
    void invalidKindOrEnvNameIsRejected() throws Exception {
        context(ADMIN, "admin");
        mvc.perform(post("/api/v1/apps/{appId}/connections", APP).contentType(MediaType.APPLICATION_JSON)
                        .content(body(Map.of("name", "bad-kind", "kind", "mysql",
                                "endpoint", "jdbc:x", "credentialEnv", "DIMLU_C2_X"))))
                .andExpect(status().is(422));
        mvc.perform(post("/api/v1/apps/{appId}/connections", APP).contentType(MediaType.APPLICATION_JSON)
                        .content(body(Map.of("name", "bad-env", "kind", "http",
                                "endpoint", "http://example.invalid", "credentialEnv", "NOT_DIMLU"))))
                .andExpect(status().is(422));
    }

    // ---- 细则 6 / AC-INT-15：凭据二选一 + 明文加密落列 + 写后不可读回 ----

    @Test
    void plaintextCredentialIsEncryptedAndNeverEchoed() throws Exception {
        context(ADMIN, "admin");
        mvc.perform(post("/api/v1/apps/{appId}/connections", APP).contentType(MediaType.APPLICATION_JSON)
                        .content(body(Map.of("name", "hook", "kind", "http",
                                "endpoint", "http://example.invalid", "credential", "super-secret-value"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.credentialSource").value("encrypted"))
                // 无 credentialEnv 回显、无明文/密文回显
                .andExpect(jsonPath("$.data.credentialEnv").doesNotExist())
                .andExpect(jsonPath("$.data.credential").doesNotExist());
        String response = mvc.perform(get("/api/v1/apps/{appId}/connections", APP))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].credentialSource").value("encrypted"))
                .andExpect(jsonPath("$.data.items[0].credentialEnv").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        assertThat(response).doesNotContain("super-secret-value");
        assertThat(response).doesNotContain("v1.");
        // 落列的确实是密文
        assertThat(rows.values().iterator().next().getCredentialCipher()).startsWith("v1.");
    }

    @Test
    void credentialEnvAndCredentialTogetherIsRejected() throws Exception {
        context(ADMIN, "admin");
        mvc.perform(post("/api/v1/apps/{appId}/connections", APP).contentType(MediaType.APPLICATION_JSON)
                        .content(body(Map.of("name", "both", "kind", "http",
                                "endpoint", "http://example.invalid",
                                "credentialEnv", "DIMLU_C2_BOTH", "credential", "plain"))))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.data.issues[0].code").value("field.conflict"));
        // 都不出现同样 422
        mvc.perform(post("/api/v1/apps/{appId}/connections", APP).contentType(MediaType.APPLICATION_JSON)
                        .content(body(Map.of("name", "none", "kind", "http",
                                "endpoint", "http://example.invalid"))))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.data.issues[0].code").value("field.conflict"));
    }

    // ---- AC-INT-03：403/404 二分 ----

    @Test
    void editorCannotManageViewerCanRead() throws Exception {
        String payload = body(Map.of("name", "c1", "kind", "http",
                "endpoint", "http://example.invalid", "credentialEnv", "DIMLU_C2_C1"));
        context(editorId, "editor");
        mvc.perform(post("/api/v1/apps/{appId}/connections", APP)
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.data.permission").value("connection:manage"));
        mvc.perform(patch("/api/v1/apps/{appId}/connections/{id}", APP, UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/v1/apps/{appId}/connections/{id}", APP, UUID.randomUUID()))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/apps/{appId}/connections/{id}/test", APP, UUID.randomUUID()))
                .andExpect(status().isForbidden());
        // editor/viewer 在 #38 只读（connection:read 三值，§6.1-2）
        mvc.perform(get("/api/v1/apps/{appId}/connections", APP)).andExpect(status().isOk());
        context(viewerId, "viewer");
        mvc.perform(get("/api/v1/apps/{appId}/connections", APP)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/apps/{appId}/connections", APP)
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isForbidden());
    }

    @Test
    void crossTenantConnectionAccessIsNotFoundWithoutLeak() throws Exception {
        context(ADMIN, "admin");
        // 其他租户的 appId：归属校验统一 404（P1 #2 先例）
        mvc.perform(get("/api/v1/apps/{appId}/connections", OTHER_TENANT_APP))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/apps/{appId}/connections", OTHER_TENANT_APP)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(Map.of("name", "x", "kind", "http",
                                "endpoint", "http://example.invalid", "credentialEnv", "DIMLU_C2_X"))))
                .andExpect(status().isNotFound());
    }

    // ---- AC-INT-04：软删 + 二次 404 + 不复活 ----

    @Test
    void deleteIsSoftAndSecondDeleteIs404() throws Exception {
        context(ADMIN, "admin");
        String created = mvc.perform(post("/api/v1/apps/{appId}/connections", APP)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(Map.of("name", "del-me", "kind", "http",
                                "endpoint", "http://example.invalid", "credentialEnv", "DIMLU_C2_DEL"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(MAPPER.readTree(created).path("data").path("id").asText());
        mvc.perform(delete("/api/v1/apps/{appId}/connections/{id}", APP, id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(id.toString()));
        // 第二次删除 404（AC-OA-04 先例）；列表不再可见
        mvc.perform(delete("/api/v1/apps/{appId}/connections/{id}", APP, id))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/apps/{appId}/connections", APP))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
        // 同名 POST = 新建（不复活）：新行新 id
        String again = mvc.perform(post("/api/v1/apps/{appId}/connections", APP)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(Map.of("name", "del-me", "kind", "http",
                                "endpoint", "http://example.invalid", "credentialEnv", "DIMLU_C2_DEL"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        assertThat(MAPPER.readTree(again).path("data").path("id").asText()).isNotEqualTo(id.toString());
    }

    // ---- #40 部分更新与凭据轮换（AC-INT-18）----

    @Test
    void patchRotatesCredentialAndSupportsModeSwitch() throws Exception {
        context(ADMIN, "admin");
        String created = mvc.perform(post("/api/v1/apps/{appId}/connections", APP)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(Map.of("name", "rot", "kind", "http",
                                "endpoint", "http://example.invalid", "credentialEnv", "DIMLU_C2_ROT"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(MAPPER.readTree(created).path("data").path("id").asText());
        // env → encrypted 模式互转（PATCH 对应字段）
        mvc.perform(patch("/api/v1/apps/{appId}/connections/{id}", APP, id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(Map.of("credential", "new-plain-secret"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.credentialSource").value("encrypted"))
                .andExpect(jsonPath("$.data.credentialEnv").doesNotExist());
        // 轮换（再次 PATCH credential）= 按当前主密钥重加密覆盖；不可读回
        String response = mvc.perform(patch("/api/v1/apps/{appId}/connections/{id}", APP, id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(Map.of("credential", "rotated-secret"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.credentialSource").value("encrypted"))
                .andReturn().getResponse().getContentAsString();
        assertThat(response).doesNotContain("rotated-secret").doesNotContain("v1.");
        // 部分更新重放（无凭据字段）= 同值 noop 200，保持 encrypted 模式
        mvc.perform(patch("/api/v1/apps/{appId}/connections/{id}", APP, id)
                        .contentType(MediaType.APPLICATION_JSON).content(body(Map.of("kind", "http"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.credentialSource").value("encrypted"));
        // encrypted → env 回转：credentialEnv 提供时 cipher 置空（互斥 CHECK 语义）
        mvc.perform(patch("/api/v1/apps/{appId}/connections/{id}", APP, id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(Map.of("credentialEnv", "DIMLU_C2_ROT"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.credentialSource").value("env"));
        DataConnectionDo row = rows.get(id);
        assertThat(row.getCredentialCipher()).isNull();
        assertThat(row.getCredentialEnv()).isEqualTo("DIMLU_C2_ROT");
    }

    // ---- #42（AC-INT-05/06）----

    @Test
    void testEndpointRejectsInlineEndpointProbing() throws Exception {
        context(ADMIN, "admin");
        // ad-hoc 内联 endpoint 探测形态 422 拒绝（防开放 SSRF 探针面，永久不做项）
        mvc.perform(post("/api/v1/apps/{appId}/connections/{id}/test", APP, UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(Map.of("endpoint", "http://internal-host.local"))))
                .andExpect(status().is(422));
        mvc.perform(post("/api/v1/apps/{appId}/connections/{id}/test", APP, UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON).content(body(Map.of("url", "x"))))
                .andExpect(status().is(422));
    }

    @Test
    void testExistingConnectionReportsClassifiedReasonOnly() throws Exception {
        context(ADMIN, "admin");
        String created = mvc.perform(post("/api/v1/apps/{appId}/connections", APP)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(Map.of("name", "probe", "kind", "http",
                                "endpoint", "http://example.invalid", "credentialEnv", "DIMLU_C2_PROBE"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(MAPPER.readTree(created).path("data").path("id").asText());
        // env 未配置：ok:false reason=credential_missing（reason 只含分类，无 host/凭据）
        String response = mvc.perform(post("/api/v1/apps/{appId}/connections/{id}/test", APP, id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ok").value(false))
                .andExpect(jsonPath("$.data.reason").value("credential_missing"))
                .andExpect(jsonPath("$.data.latencyMs").isNumber())
                .andReturn().getResponse().getContentAsString();
        assertThat(response).doesNotContain("example.invalid").doesNotContain("DIMLU_C2_PROBE");
        // allowlist 空 = 全拒：allowlist_denied（不发起请求）
        String encCreated = mvc.perform(post("/api/v1/apps/{appId}/connections", APP)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(Map.of("name", "probe-enc", "kind", "http",
                                "endpoint", "http://example.invalid", "credential", "top-secret"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID encId = UUID.fromString(
                MAPPER.readTree(encCreated).path("data").path("id").asText());
        assertThat(encId).isNotNull();
        mvc.perform(post("/api/v1/apps/{appId}/connections/{id}/test", APP, encId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ok").value(false))
                .andExpect(jsonPath("$.data.reason").value("allowlist_denied"));
        // 测试动作不改变连接状态（幂等只读）
        assertThat(rows.get(encId).getDeletedAt()).isNull();
        assertThat(rows.get(encId).getUpdatedAt()).isNotNull();
    }

    @Test
    void testUnknownConnectionIs404() throws Exception {
        context(ADMIN, "admin");
        mvc.perform(post("/api/v1/apps/{appId}/connections/{id}/test", APP, UUID.randomUUID()))
                .andExpect(status().isNotFound());
    }

    // ---- AC-INT-13：env 模式 404 ----

    @Test
    void envModeConnectionEndpointsAreHidden() throws Exception {
        context(ADMIN, "admin");
        mvc.perform(get("/api/v1/apps/{appId}/connections", APP)).andExpect(status().isOk()); // jwt 态正常
        envMvc.perform(get("/api/v1/apps/{appId}/connections", APP)).andExpect(status().isNotFound());
        envMvc.perform(post("/api/v1/apps/{appId}/connections", APP)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(Map.of("name", "x", "kind", "http",
                                "endpoint", "http://e.invalid", "credentialEnv", "DIMLU_C2_X"))))
                .andExpect(status().isNotFound());
    }

    // ---- #38 分页契约 ----

    @Test
    void listIsPaginatedWithEnvelopeShape() throws Exception {
        context(ADMIN, "admin");
        for (int i = 0; i < 3; i++) {
            mvc.perform(post("/api/v1/apps/{appId}/connections", APP)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body(Map.of("name", "c" + i, "kind", "http",
                                    "endpoint", "http://example.invalid", "credentialEnv", "DIMLU_C2_C" + i))))
                    .andExpect(status().isCreated());
        }
        mvc.perform(get("/api/v1/apps/{appId}/connections", APP)
                        .param("page", "1").param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(2))
                .andExpect(jsonPath("$.data.total").value(3))
                .andExpect(jsonPath("$.data.hasMore").value(true));
        mvc.perform(get("/api/v1/apps/{appId}/connections", APP).param("limit", "101"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/apps/{appId}/connections", APP).param("kind", "http"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(3));
    }
}
