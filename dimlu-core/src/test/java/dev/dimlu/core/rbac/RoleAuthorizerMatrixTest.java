package dev.dimlu.core.rbac;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.dimlu.core.Fakes;
import dev.dimlu.core.common.api.UnauthenticatedException;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.common.rbac.ForbiddenException;
import dev.dimlu.core.common.rbac.RoleAuthorizer;

/**
 * 权限矩阵与 effective role 单测（P4-SPEC-RBAC §4.1 矩阵 / §3.4 单调取大 / §3.6 防自利升级 /
 * §6.3 403 单形态 / §7 双模式直通）。
 */
class RoleAuthorizerMatrixTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final UUID APP = UUID.randomUUID();

    /** 计数 membership 点查次数（§5.1：每请求至多一次；租户级短路 = 零查询）。 */
    private static final class CountingReader implements dev.dimlu.core.common.rbac.AppMembershipReader {
        final Map<String, RoleAuthorizer.Role> rows = new ConcurrentHashMap<>();
        final AtomicInteger queries = new AtomicInteger();

        void grant(UUID appId, UUID userId, RoleAuthorizer.Role role) {
            rows.put(appId + "|" + userId, role);
        }

        @Override
        public Optional<RoleAuthorizer.Role> findActiveRole(UUID tenantId, UUID appId, UUID userId) {
            queries.incrementAndGet();
            return Optional.ofNullable(rows.get(appId + "|" + userId));
        }
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private void userContext(String role) {
        TenantContext.set(TENANT, USER, role, "rbac-test");
    }

    private RoleAuthorizer jwt(CountingReader reader) {
        return Fakes.jwtRoleAuthorizer(reader);
    }

    // ---- §4.1 矩阵（租户级，require 单形态）：16 权限点 × 3 角色全量遍历 ----

    @Test
    void tenantLevelMatrixMatchesContractForEachRole() {
        // 矩阵期望（§4.1 逐行）：null = 403
        Map<RoleAuthorizer.PermissionPoint, String> adminAllowed = Map.ofEntries(
                Map.entry(RoleAuthorizer.PermissionPoint.APP_MANAGE, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.APP_READ, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.DRAFT_WRITE, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.DRAFT_READ, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.REVISION_CREATE, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.RELEASE_PUBLISH, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.RELEASE_READ, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.POINTER_READ, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.POINTER_ACTIVATE, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.APIKEY_MANAGE, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.DATA_WRITE, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.DATA_READ, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.FLOW_RUN, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.FLOW_READ, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.WEBHOOK_MANAGE, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.USER_MANAGE, "y"),
                // P4-SPEC-INTEGRATION §6.1：connection:read 三值 / connection:manage admin only
                Map.entry(RoleAuthorizer.PermissionPoint.CONNECTION_READ, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.CONNECTION_MANAGE, "y"));
        Map<RoleAuthorizer.PermissionPoint, String> editorAllowed = Map.ofEntries(
                Map.entry(RoleAuthorizer.PermissionPoint.APP_MANAGE, "n"),
                Map.entry(RoleAuthorizer.PermissionPoint.APP_READ, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.DRAFT_WRITE, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.DRAFT_READ, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.REVISION_CREATE, "y"),
                // 裁定值（§4.1/§4.2-1）：release:publish 放宽 editor
                Map.entry(RoleAuthorizer.PermissionPoint.RELEASE_PUBLISH, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.RELEASE_READ, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.POINTER_READ, "y"),
                // pointer:activate 仍 admin（发布/激活风险分级）
                Map.entry(RoleAuthorizer.PermissionPoint.POINTER_ACTIVATE, "n"),
                Map.entry(RoleAuthorizer.PermissionPoint.APIKEY_MANAGE, "n"),
                Map.entry(RoleAuthorizer.PermissionPoint.DATA_WRITE, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.DATA_READ, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.FLOW_RUN, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.FLOW_READ, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.WEBHOOK_MANAGE, "n"),
                Map.entry(RoleAuthorizer.PermissionPoint.USER_MANAGE, "n"),
                Map.entry(RoleAuthorizer.PermissionPoint.CONNECTION_READ, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.CONNECTION_MANAGE, "n"));
        Map<RoleAuthorizer.PermissionPoint, String> viewerAllowed = Map.ofEntries(
                Map.entry(RoleAuthorizer.PermissionPoint.APP_MANAGE, "n"),
                Map.entry(RoleAuthorizer.PermissionPoint.APP_READ, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.DRAFT_WRITE, "n"),
                Map.entry(RoleAuthorizer.PermissionPoint.DRAFT_READ, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.REVISION_CREATE, "n"),
                Map.entry(RoleAuthorizer.PermissionPoint.RELEASE_PUBLISH, "n"),
                Map.entry(RoleAuthorizer.PermissionPoint.RELEASE_READ, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.POINTER_READ, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.POINTER_ACTIVATE, "n"),
                Map.entry(RoleAuthorizer.PermissionPoint.APIKEY_MANAGE, "n"),
                Map.entry(RoleAuthorizer.PermissionPoint.DATA_WRITE, "n"),
                Map.entry(RoleAuthorizer.PermissionPoint.DATA_READ, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.FLOW_RUN, "n"),
                Map.entry(RoleAuthorizer.PermissionPoint.FLOW_READ, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.WEBHOOK_MANAGE, "n"),
                Map.entry(RoleAuthorizer.PermissionPoint.USER_MANAGE, "n"),
                Map.entry(RoleAuthorizer.PermissionPoint.CONNECTION_READ, "y"),
                Map.entry(RoleAuthorizer.PermissionPoint.CONNECTION_MANAGE, "n"));

        assertRoleAgainst(adminAllowed, "admin", true);
        assertRoleAgainst(editorAllowed, "editor", false);
        assertRoleAgainst(viewerAllowed, "viewer", false);
    }

    private void assertRoleAgainst(Map<RoleAuthorizer.PermissionPoint, String> expected,
                                   String role, boolean admin) {
        RoleAuthorizer authorizer = jwt(new CountingReader());
        for (var e : expected.entrySet()) {
            userContext(role);
            boolean allowed = "y".equals(e.getValue());
            if (allowed) {
                assertThatCode(() -> authorizer.require(e.getKey()))
                        .as("%s x %s 应允许", role, e.getKey().wire())
                        .doesNotThrowAnyException();
            } else {
                assertThatThrownBy(() -> authorizer.require(e.getKey()))
                        .as("%s x %s 应 403", role, e.getKey().wire())
                        .isInstanceOf(ForbiddenException.class)
                        .satisfies(ex -> assertThat(((ForbiddenException) ex).permission())
                                .isEqualTo(e.getKey().wire()));
            }
        }
    }

    // ---- §3.4 单调取大（require 双形态） ----

    @Test
    void membershipElevatesViewerToEditorOnlyOnThatApp() {
        CountingReader reader = new CountingReader();
        reader.grant(APP, USER, RoleAuthorizer.Role.EDITOR);
        RoleAuthorizer authorizer = jwt(reader);

        userContext("viewer");
        assertThatCode(() -> authorizer.require(RoleAuthorizer.PermissionPoint.DRAFT_WRITE, APP))
                .doesNotThrowAnyException(); // AC-RBAC-06：该 app 内 editor（可写共享草稿）

        UUID otherApp = UUID.randomUUID();
        assertThatThrownBy(() -> authorizer.require(RoleAuthorizer.PermissionPoint.DRAFT_WRITE, otherApp))
                .isInstanceOf(ForbiddenException.class); // 同租户其他 app 仍 viewer
    }

    @Test
    void tenantAdminKeepsAdminRegardlessOfMembershipRow() {
        CountingReader reader = new CountingReader();
        reader.grant(APP, USER, RoleAuthorizer.Role.VIEWER);
        RoleAuthorizer authorizer = jwt(reader);

        userContext("admin");
        // AC-RBAC-07：max 语义，membership 不降权；且租户级短路 = membership 零查询
        assertThatCode(() -> authorizer.require(RoleAuthorizer.PermissionPoint.POINTER_ACTIVATE, APP))
                .doesNotThrowAnyException();
        assertThat(reader.queries.get()).isZero();
    }

    @Test
    void membershipAdminElevatesTenantViewerForAppPointsButNotUserManage() {
        CountingReader reader = new CountingReader();
        reader.grant(APP, USER, RoleAuthorizer.Role.ADMIN);
        RoleAuthorizer authorizer = jwt(reader);

        userContext("viewer");
        // app 域权限点：membership admin 升到 admin（如 webhook:manage）
        assertThatCode(() -> authorizer.require(RoleAuthorizer.PermissionPoint.WEBHOOK_MANAGE, APP))
                .doesNotThrowAnyException();
        // 防自利升级（§3.6/AC-RBAC-15）：user:manage 按租户级判定——app 级 admin 无资格
        assertThatThrownBy(() -> authorizer.require(RoleAuthorizer.PermissionPoint.USER_MANAGE))
                .isInstanceOf(ForbiddenException.class)
                .satisfies(ex -> assertThat(((ForbiddenException) ex).permission()).isEqualTo("user:manage"));
    }

    @Test
    void effectiveRoleShortCircuitQueriesMembershipAtMostOnceWhenNeeded() {
        CountingReader reader = new CountingReader();
        RoleAuthorizer authorizer = jwt(reader);
        userContext("editor"); // editor 不足 publish? 足。选一个 editor 不满足的点
        // editor 对 APP_MANAGE 不足 -> 点查一次（无行 -> 退化 editor -> 403）
        assertThatThrownBy(() -> authorizer.require(RoleAuthorizer.PermissionPoint.APP_MANAGE, APP))
                .isInstanceOf(ForbiddenException.class);
        assertThat(reader.queries.get()).isEqualTo(1); // §5.1：每请求至多一次点查
    }

    // ---- §6.3 403 单形态：只含 permission，不含角色名/membership 状态 ----

    @Test
    void forbiddenBodyCarriesOnlyPermissionPoint() {
        RoleAuthorizer authorizer = jwt(new CountingReader());
        userContext("viewer");
        assertThatThrownBy(() -> authorizer.require(RoleAuthorizer.PermissionPoint.RELEASE_PUBLISH, APP))
                .isInstanceOfSatisfying(ForbiddenException.class, ex -> {
                    assertThat(ex.data()).isEqualTo(Map.of("permission", "release:publish"));
                    assertThat(ex.getMessage()).doesNotContain("viewer").doesNotContain("admin")
                            .doesNotContain("editor").doesNotContain("membership");
                });
    }

    // ---- §7 双模式直通 ----

    @Test
    void envModePassesThroughWithoutMembershipQuery() {
        RoleAuthorizer authorizer = Fakes.envRoleAuthorizer();
        CountingReader reader = new CountingReader(); // env authorizer 不持有此 reader——直通
        TenantContext.set(TENANT, USER, "rbac-env-test"); // 无 role claim（env 无角色语义）
        assertThatCode(() -> authorizer.require(RoleAuthorizer.PermissionPoint.POINTER_ACTIVATE))
                .doesNotThrowAnyException(); // AC-RBAC-11：env 直通全权限
        assertThat(reader.queries.get()).isZero();
    }

    @Test
    void apiKeyStatePassesThroughOnOpenFaceEndpoints() {
        CountingReader reader = new CountingReader();
        RoleAuthorizer authorizer = jwt(reader);
        TenantContext.setForApiKey(TENANT, UUID.randomUUID(), "key-test");
        assertThatCode(() -> authorizer.require(RoleAuthorizer.PermissionPoint.DRAFT_WRITE, APP))
                .doesNotThrowAnyException(); // AC-RBAC-12：key 态不经 RoleAuthorizer 判定
        assertThat(reader.queries.get()).isZero();
    }

    @Test
    void jwtUserStateWithoutRoleClaimFailsClosed() {
        RoleAuthorizer authorizer = jwt(new CountingReader());
        TenantContext.set(TENANT, USER, "no-role"); // jwt 用户态 role 缺失（异常上下文）
        assertThatThrownBy(() -> authorizer.require(RoleAuthorizer.PermissionPoint.APP_READ, APP))
                .isInstanceOf(UnauthenticatedException.class); // 401 不降级（AC-RBAC-08 同语义）
    }
}
