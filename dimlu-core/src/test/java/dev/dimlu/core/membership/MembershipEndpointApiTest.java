package dev.dimlu.core.membership;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
import dev.dimlu.core.auth.AuthFakes;
import dev.dimlu.core.auth.domain.AuthUser;
import dev.dimlu.core.common.api.GlobalExceptionHandler;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.membership.api.AppMembershipController;
import dev.dimlu.core.membership.application.MembershipAuditRecorder;
import dev.dimlu.core.membership.application.MembershipService;
import dev.dimlu.core.membership.infra.AppMembershipAuditDo;
import dev.dimlu.core.membership.infra.AppMembershipAuditMapper;
import dev.dimlu.core.membership.infra.AppMembershipDo;
import dev.dimlu.core.membership.infra.AppMembershipMapper;
import dev.dimlu.core.membership.infra.AppMembershipAuditWriterImpl;
import dev.dimlu.core.membership.infra.AppMembershipRepositoryImpl;

/**
 * membership 管理端点三件套（P4-SPEC-RBAC §6.5，#35–37）：鉴权（租户级 user:manage 防自利升级）、
 * upsert 三形态（新建/变更/复活）与幂等 noop、DELETE 二次 404、目标跨租户 404、
 * 审计同事务含被拒 403/404（AC-RBAC-14/15/16/17/18）。内存 Mapper 模拟与真实 SQL 同语义。
 */
class MembershipEndpointApiTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID ADMIN = UUID.randomUUID();
    private static final UUID APP = UUID.randomUUID();

    private final ObjectMapper mapper = new ObjectMapper();

    /** 审计行捕获（内存模拟 api_write_audit 同款「只增」面）。 */
    private final List<Map<String, Object>> auditRows = java.util.Collections.synchronizedList(new ArrayList<>());

    private MockMvc mvc;
    private UUID viewerId;

    @BeforeEach
    void setUp() {
        // ---- 内存 AppMembershipMapper（与 XML 同语义：活跃/软删行 + 稳定分页） ----
        Map<UUID, AppMembershipDo> rows = new ConcurrentHashMap<>();
        AppMembershipMapper membershipMapper = org.mockito.Mockito.mock(AppMembershipMapper.class);
        doAnswer((InvocationOnMock inv) -> {
            AppMembershipDo d = inv.getArgument(0);
            // 模拟 TenantLine 拦截器注入 tenant_id（真实 SQL：insertStrategy NEVER + 拦截器补列）
            if (d.getTenantId() == null) {
                d.setTenantId(TenantContext.tenantId());
            }
            rows.put(d.getId(), d);
            return 1;
        }).when(membershipMapper).insert(any(AppMembershipDo.class));
        org.mockito.Mockito.when(membershipMapper.selectActiveByUserApp(any(), any(), any()))
                .thenAnswer(inv -> rows.values().stream()
                        .filter(r -> matches(r, inv) && r.getDeletedAt() == null)
                        .findFirst().orElse(null));
        org.mockito.Mockito.when(membershipMapper.selectSoftDeletedId(any(), any(), any()))
                .thenAnswer(inv -> rows.values().stream()
                        .filter(r -> matches(r, inv) && r.getDeletedAt() != null)
                        .reduce((a, b) -> b).orElse(null));
        org.mockito.Mockito.when(membershipMapper.selectPageByApp(any(), any(), anyLong(), anyInt()))
                .thenAnswer(inv -> rows.values().stream()
                        .filter(r -> r.getTenantId().equals(inv.getArgument(0))
                                && r.getAppId().equals(inv.getArgument(1)) && r.getDeletedAt() == null)
                        .sorted(java.util.Comparator.comparing(AppMembershipDo::getCreatedAt))
                        .skip(((Number) inv.getArgument(2)).longValue())
                        .limit(((Number) inv.getArgument(3)).intValue())
                        .toList());
        org.mockito.Mockito.when(membershipMapper.countByApp(any(), any()))
                .thenAnswer(inv -> rows.values().stream()
                        .filter(r -> r.getTenantId().equals(inv.getArgument(0))
                                && r.getAppId().equals(inv.getArgument(1))
                                && r.getDeletedAt() == null).count());
        org.mockito.Mockito.when(membershipMapper.reviveRow(any(), any(), any(), any()))
                .thenAnswer(inv -> {
                    AppMembershipDo r = rows.values().stream()
                            .filter(x -> matches(x, inv) && x.getDeletedAt() != null)
                            .reduce((a, b) -> b).orElse(null);
                    if (r == null) return 0;
                    r.setRole(inv.getArgument(3));
                    r.setDeletedAt(null);
                    r.setUpdatedAt(Instant.now());
                    return 1;
                });
        org.mockito.Mockito.when(membershipMapper.updateRoleRow(any(), any(), any(), any()))
                .thenAnswer(inv -> {
                    AppMembershipDo r = rows.values().stream()
                            .filter(x -> matches(x, inv) && x.getDeletedAt() == null)
                            .findFirst().orElse(null);
                    if (r == null) return 0;
                    r.setRole(inv.getArgument(3));
                    r.setUpdatedAt(Instant.now());
                    return 1;
                });
        org.mockito.Mockito.when(membershipMapper.softDeleteRow(any(), any(), any()))
                .thenAnswer(inv -> {
                    AppMembershipDo r = rows.values().stream()
                            .filter(x -> matches(x, inv) && x.getDeletedAt() == null)
                            .findFirst().orElse(null);
                    if (r == null) return 0;
                    r.setDeletedAt(Instant.now());
                    r.setUpdatedAt(Instant.now());
                    return 1;
                });

        // ---- 内存审计 Mapper（只增不改不删） ----
        AppMembershipAuditMapper auditMapper = org.mockito.Mockito.mock(AppMembershipAuditMapper.class);
        doAnswer((InvocationOnMock inv) -> {
            AppMembershipAuditDo d = inv.getArgument(0);
            Map<String, Object> row = new java.util.HashMap<>();
            row.put("action", d.getAction());
            row.put("oldRole", d.getOldRole());
            row.put("newRole", d.getNewRole());
            row.put("statusCode", d.getStatusCode());
            row.put("requestId", d.getRequestId());
            row.put("operatorId", d.getOperatorId());
            row.put("targetUserId", d.getTargetUserId());
            auditRows.add(row);
            return 1;
        }).when(auditMapper).insert(any(AppMembershipAuditDo.class));

        // ---- 装配（分层同 Spring 装配：repo -> writer -> recorder -> service -> controller） ----
        Fakes.FakeApps apps = new Fakes.FakeApps();
        apps.insert(new App(APP, TENANT, "rbac-app", "RBAC 应用", "active", 0, 0, 1));
        AppService appService = new AppService(apps, new Fakes.FakePointers());

        AuthFakes.FakeUsers users = new AuthFakes.FakeUsers();
        users.data.put(ADMIN, new AuthUser(ADMIN, TENANT, "ops.admin", "hash", "active", 0, null, "admin"));
        viewerId = UUID.randomUUID();
        users.data.put(viewerId, new AuthUser(viewerId, TENANT, "ops.editor", "hash", "active", 0, null, "editor"));

        var repo = new AppMembershipRepositoryImpl(membershipMapper);
        var auditWriter = new AppMembershipAuditWriterImpl(auditMapper);
        var auditRecorder = new MembershipAuditRecorder(auditWriter);
        var service = new MembershipService(repo, auditWriter, auditRecorder, users, appService);
        var authorizer = Fakes.jwtRoleAuthorizer(repo);
        mvc = MockMvcBuilders.standaloneSetup(new AppMembershipController(authorizer, service, auditRecorder))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    /** 行匹配：tenant/app/user 三元组（inv.getArgument(0/1/2)）。 */
    private static boolean matches(AppMembershipDo r, InvocationOnMock inv) {
        return r.getTenantId().equals(inv.getArgument(0)) && r.getAppId().equals(inv.getArgument(1))
                && r.getUserId().equals(inv.getArgument(2));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private void context(UUID userId, String role) {
        TenantContext.set(TENANT, userId, role, "membership-test");
    }

    private String upsertBody(String role) throws Exception {
        return mapper.writeValueAsString(Map.of("role", role));
    }

    // ---- AC-RBAC-14：upsert 三形态 + 同 role 幂等 noop ----

    @Test
    void putCreatesThenSameRoleReplayIsNoop() throws Exception {
        context(ADMIN, "admin");
        mvc.perform(put("/api/v1/apps/{appId}/members/{userId}", APP, viewerId)
                        .contentType(MediaType.APPLICATION_JSON).content(upsertBody("editor")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value(viewerId.toString()))
                .andExpect(jsonPath("$.data.role").value("editor"));

        // 同 role 重放：200 当前态 noop
        mvc.perform(put("/api/v1/apps/{appId}/members/{userId}", APP, viewerId)
                        .contentType(MediaType.APPLICATION_JSON).content(upsertBody("editor")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.role").value("editor"));

        // 变更角色
        mvc.perform(put("/api/v1/apps/{appId}/members/{userId}", APP, viewerId)
                        .contentType(MediaType.APPLICATION_JSON).content(upsertBody("viewer")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.role").value("viewer"));
    }

    // ---- AC-RBAC-17：DELETE 二次 404；复活：软删后 PUT 同 userId = 复活 ----

    @Test
    void deleteThenSecondDeleteIs404AndPutRevives() throws Exception {
        context(ADMIN, "admin");
        mvc.perform(put("/api/v1/apps/{appId}/members/{userId}", APP, viewerId)
                        .contentType(MediaType.APPLICATION_JSON).content(upsertBody("editor")))
                .andExpect(status().isOk());

        mvc.perform(delete("/api/v1/apps/{appId}/members/{userId}", APP, viewerId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value(viewerId.toString()));
        // 第二次摘除：404（对齐 AC-OA-04 先例，不做幂等 noop）
        mvc.perform(delete("/api/v1/apps/{appId}/members/{userId}", APP, viewerId))
                .andExpect(status().isNotFound());

        // 复活：PUT 同 userId = deleted_at 置 NULL + role 更新（§6.5 裁决 3）
        mvc.perform(put("/api/v1/apps/{appId}/members/{userId}", APP, viewerId)
                        .contentType(MediaType.APPLICATION_JSON).content(upsertBody("admin")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.role").value("admin"));
    }

    // ---- AC-RBAC-15：防自利升级——effective editor / app 级 membership admin 均 403 ----

    @Test
    void effectiveEditorAndAppLevelMembershipAdminAre403WithAudit() throws Exception {
        // 租户 editor（无 membership）：user:manage 租户级判定 -> 403
        context(viewerId, "editor");
        mvc.perform(put("/api/v1/apps/{appId}/members/{userId}", APP, viewerId)
                        .contentType(MediaType.APPLICATION_JSON).content(upsertBody("admin")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.data.permission").value("user:manage"));

        // app 级 membership admin（租户级 editor）：仍 403——授权自我繁殖被阻断
        seedMembership(APP, viewerId, "admin");
        context(viewerId, "editor");
        mvc.perform(delete("/api/v1/apps/{appId}/members/{userId}", APP, ADMIN))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.data.permission").value("user:manage"));

        // 被拒 403 也落审计（AC-RBAC-16）：两条 403 审计行
        assertThat(auditRows.stream().filter(r -> (int) r.get("statusCode") == 403).count()).isEqualTo(2);
    }

    // ---- AC-RBAC-18：目标用户跨租户/不存在统一 404 逐字节无泄漏 + 审计 404 ----

    @Test
    void putTargetCrossTenantOrMissingIs404WithAudit() throws Exception {
        UUID crossTenantUser = UUID.randomUUID();
        AuthFakes.FakeUsers users = new AuthFakes.FakeUsers();
        // 注：service 持有的 users 在 setUp 装配；此处直接经 setUp 的 controller 无法注入——
        // 跨租户用户通过重新装配最小上下文验证（users 端口换入含外租户行的实现）。
        mvc = rebuildWithUsers(users);
        users.data.put(crossTenantUser, new AuthUser(crossTenantUser, UUID.randomUUID(),
                "ops.outsider", "hash", "active", 0, null, "viewer"));
        UUID ghost = UUID.randomUUID();

        context(ADMIN, "admin");
        mvc.perform(put("/api/v1/apps/{appId}/members/{userId}", APP, crossTenantUser)
                        .contentType(MediaType.APPLICATION_JSON).content(upsertBody("viewer")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        mvc.perform(put("/api/v1/apps/{appId}/members/{userId}", APP, ghost)
                        .contentType(MediaType.APPLICATION_JSON).content(upsertBody("viewer")))
                .andExpect(status().isNotFound());

        // 两条 404 审计行（被拒操作落审计；独立提交路径由 stub 事务承接）
        assertThat(auditRows.stream().filter(r -> (int) r.get("statusCode") == 404).count()).isEqualTo(2);
    }

    // ---- AC-RBAC-16：成功路径审计行含 old_role→new_role diff ----

    @Test
    void successfulUpsertAndRemoveWriteAuditDiffRows() throws Exception {
        context(ADMIN, "admin");
        mvc.perform(put("/api/v1/apps/{appId}/members/{userId}", APP, viewerId)
                        .contentType(MediaType.APPLICATION_JSON).content(upsertBody("editor")))
                .andExpect(status().isOk());
        mvc.perform(put("/api/v1/apps/{appId}/members/{userId}", APP, viewerId)
                        .contentType(MediaType.APPLICATION_JSON).content(upsertBody("viewer")))
                .andExpect(status().isOk());
        mvc.perform(delete("/api/v1/apps/{appId}/members/{userId}", APP, viewerId))
                .andExpect(status().isOk());

        List<Map<String, Object>> rows = auditRows;
        assertThat(rows).hasSize(3);
        assertThat(rows.get(0)).containsEntry("action", "upsert").containsEntry("oldRole", null)
                .containsEntry("newRole", "editor").containsEntry("statusCode", 200);
        assertThat(rows.get(1)).containsEntry("action", "upsert").containsEntry("oldRole", "editor")
                .containsEntry("newRole", "viewer");
        assertThat(rows.get(2)).containsEntry("action", "remove").containsEntry("oldRole", "viewer")
                .containsEntry("newRole", null).containsEntry("statusCode", 200);
        // requestId 贯穿（E16 同源）
        assertThat(rows.get(0).get("requestId")).isEqualTo("membership-test");
    }

    // ---- #35 列表：admin only + 分页；跨租户 app 404 ----

    @Test
    void listIsAdminOnlyAndPaginated() throws Exception {
        seedMembership(APP, viewerId, "editor"); // seedMembership 末尾清上下文
        context(ADMIN, "admin");
        mvc.perform(get("/api/v1/apps/{appId}/members", APP).param("page", "1").param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].userId").value(viewerId.toString()))
                .andExpect(jsonPath("$.data.items[0].role").value("editor"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.hasMore").value(false));

        // editor 403（只读操作不落审计，N-5 注记）：审计行数不因被拒 GET 增长
        int auditSizeBefore = auditRows.size();
        context(viewerId, "editor");
        mvc.perform(get("/api/v1/apps/{appId}/members", APP))
                .andExpect(status().isForbidden());
        assertThat(auditRows.size()).isEqualTo(auditSizeBefore);

        // 跨租户 app：404（#35 NOT_FOUND 语义）
        UUID foreignApp = UUID.randomUUID();
        context(ADMIN, "admin");
        mvc.perform(get("/api/v1/apps/{appId}/members", foreignApp))
                .andExpect(status().isNotFound());
    }

    // ---- AC-RBAC-25：app_membership 纳入 TENANT_TABLES；audit 表豁免（C7 先例同款） ----

    @Test
    void appMembershipInTenantTablesAuditExempt() {
        var tables = new dev.dimlu.core.infra.config.TenantLineConfig().tenantTables();
        assertThat(tables).contains("app_membership");
        assertThat(tables).doesNotContain("app_membership_audit");
    }

    // ---- helpers ----

    private MockMvc rebuildWithUsers(AuthFakes.FakeUsers users) {
        Fakes.FakeApps apps = new Fakes.FakeApps();
        apps.insert(new App(APP, TENANT, "rbac-app", "RBAC 应用", "active", 0, 0, 1));
        AppService appService = new AppService(apps, new Fakes.FakePointers());
        AppMembershipMapper membershipMapper = org.mockito.Mockito.mock(AppMembershipMapper.class);
        org.mockito.Mockito.when(membershipMapper.selectActiveByUserApp(any(), any(), any())).thenReturn(null);
        org.mockito.Mockito.when(membershipMapper.selectSoftDeletedId(any(), any(), any())).thenReturn(null);
        org.mockito.Mockito.when(membershipMapper.insert(any(AppMembershipDo.class))).thenReturn(1);
        AppMembershipAuditMapper auditMapper = org.mockito.Mockito.mock(AppMembershipAuditMapper.class);
        doAnswer((InvocationOnMock inv) -> {
            AppMembershipAuditDo d = inv.getArgument(0);
            Map<String, Object> row = new java.util.HashMap<>();
            row.put("statusCode", d.getStatusCode());
            row.put("action", d.getAction());
            auditRows.add(row);
            return 1;
        }).when(auditMapper).insert(any(AppMembershipAuditDo.class));
        var repo = new AppMembershipRepositoryImpl(membershipMapper);
        var auditWriter = new AppMembershipAuditWriterImpl(auditMapper);
        var auditRecorder = new MembershipAuditRecorder(auditWriter);
        var service = new MembershipService(repo, auditWriter, auditRecorder, users, appService);
        var authorizer = Fakes.jwtRoleAuthorizer(repo);
        return MockMvcBuilders.standaloneSetup(new AppMembershipController(authorizer, service, auditRecorder))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    /** 直插一行活跃 membership（模拟真实授权面既有数据；经 admin upsert 端点走真实写路径）。 */
    private void seedMembership(UUID appId, UUID userId, String role) {
        try {
            context(ADMIN, "admin");
            mvc.perform(put("/api/v1/apps/{appId}/members/{userId}", appId, userId)
                            .contentType(MediaType.APPLICATION_JSON).content(upsertBody(role)))
                    .andExpect(status().isOk());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            TenantContext.clear();
        }
    }
}
