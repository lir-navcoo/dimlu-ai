package dev.dimlu.core.infra.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.dimlu.core.auth.domain.ActiveTenantUser;
import dev.dimlu.core.auth.domain.AuthUser;
import dev.dimlu.core.auth.domain.RefreshToken;
import dev.dimlu.core.auth.port.UserRepository;
import dev.dimlu.core.common.api.PageResult;
import dev.dimlu.core.common.config.AuthModeGuard;
import dev.dimlu.core.common.config.DimluProperties;
import dev.dimlu.core.common.config.SigningKeyRing;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.release.domain.Release;
import dev.dimlu.core.release.domain.ReleaseListItem;
import dev.dimlu.core.release.port.ReleaseRepository;

/**
 * 启动覆盖检查双模式（P2-SPEC-JWT §7.5 / AC-JWT-24）：
 * jwt 模式按 users 表 distinct tenant 逐租户迭代、空表 fail-fast 指名、临时上下文 finally 清理；
 * env 模式行为与 P1 逐字节一致。
 * 注：测试 profile 的 application-test.yml 关闭了 coverage check——本单测直接构造探针，
 * 开启语义由构造参数显式开启（架构师 advisory：补 coverage check 开启下的探针单测）。
 */
class SigningKeyCoverageProbeTest {

    private static final String ACTIVE_KID = "probe-v1";
    private static final UUID TENANT_A = UUID.randomUUID();
    private static final UUID TENANT_B = UUID.randomUUID();
    private static final UUID USER_A = UUID.randomUUID();

    /** 只响应 findDistinctKeyIds 的最小 fake；其余端口方法与本探针无关。 */
    static class FakeReleases implements ReleaseRepository {
        final List<String> keyIds;

        FakeReleases(List<String> keyIds) { this.keyIds = keyIds; }

        @Override public List<String> findDistinctKeyIds() { return keyIds; }
        @Override public Release insert(Release release) { throw new UnsupportedOperationException(); }
        @Override public Optional<Release> findById(UUID releaseId) { throw new UnsupportedOperationException(); }
        @Override public Optional<Release> findByAppAndNo(UUID appId, long releaseNo) {
            throw new UnsupportedOperationException();
        }
        @Override public Optional<Release> findByIdempotencyKey(String key) {
            throw new UnsupportedOperationException();
        }
        @Override public PageResult<ReleaseListItem> listByApp(UUID appId, long page, int limit) {
            throw new UnsupportedOperationException();
        }
    }

    static class FakeUsers implements UserRepository {
        final List<ActiveTenantUser> active;

        FakeUsers(List<ActiveTenantUser> active) { this.active = active; }

        @Override public List<ActiveTenantUser> findActiveUsersByTenant() { return active; }
        @Override public Optional<AuthUser> findByUsername(String username) { return Optional.empty(); }
        @Override public Optional<AuthUser> findById(UUID id) { return Optional.empty(); }
        @Override public void recordFailedAttempt(UUID userId) { }
        @Override public void resetFailures(UUID userId) { }
    }

    private static DimluProperties baseProps() {
        DimluProperties p = new DimluProperties();
        p.setSigningActiveKid(ACTIVE_KID);
        p.setSigningSecret("probe-signing-secret-0123456789abcdef0123456789abcdef");
        p.setSigningAcceptedKeys("{}");
        p.setSigningCoverageCheckOnStartup(true);
        return p;
    }

    private static DimluProperties jwtProps() {
        DimluProperties p = baseProps();
        p.getAuth().setMode("jwt");
        p.getAuth().setJwtSecret("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef");
        return p;
    }

    private static DimluProperties envProps() {
        DimluProperties p = baseProps();
        p.setTenantId(TENANT_A);
        p.setUserId(USER_A);
        p.getAuth().setMode("env");
        return p;
    }

    private static SigningKeyCoverageProbe probe(DimluProperties props, List<String> keyIds,
                                                 List<ActiveTenantUser> users) {
        SigningKeyRing keyRing = new SigningKeyRing(props);
        AuthModeGuard guard = new AuthModeGuard(props);
        return new SigningKeyCoverageProbe(keyRing, new FakeReleases(keyIds), props, guard, new FakeUsers(users));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    // ---- AC-JWT-24 分支 1：jwt 模式 users 无 active 行 -> 启动失败指名 ----

    @Test
    void jwtModeWithNoActiveUserFailsFastNamingField() {
        SigningKeyCoverageProbe probe = probe(jwtProps(), List.of(ACTIVE_KID), List.of());
        assertThatThrownBy(() -> probe.run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("users").hasMessageContaining("db/seed-users.sql");
        // 异常路径不残留 ThreadLocal（§7.5）
        assertThat(TenantContext.tenantIdOrNull()).isNull();
        assertThat(TenantContext.requestId()).isEmpty();
    }

    // ---- AC-JWT-24：有 active 用户 -> 逐租户覆盖检查；任一 (tenant, kid) 缺失列出该对 ----

    @Test
    void jwtModePerTenantCoveragePassesAndClearsContext() {
        SigningKeyCoverageProbe probe = probe(jwtProps(), List.of(ACTIVE_KID),
                List.of(new ActiveTenantUser(TENANT_A, USER_A)));
        assertThatCode(() -> probe.run(null)).doesNotThrowAnyException();
        assertThat(TenantContext.tenantIdOrNull()).isNull();
        assertThat(TenantContext.requestId()).isEmpty();
    }

    @Test
    void jwtModeMissingKidFailsListingTenantPairAndClearsContext() {
        SigningKeyCoverageProbe probe = probe(jwtProps(), List.of("stale-kid"),
                List.of(new ActiveTenantUser(TENANT_A, USER_A)));
        assertThatThrownBy(() -> probe.run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("tenant=" + TENANT_A)
                .hasMessageContaining("stale-kid");
        assertThat(TenantContext.tenantIdOrNull()).isNull();
        assertThat(TenantContext.requestId()).isEmpty();
    }

    @Test
    void jwtModeMultiTenantFailsNamingOnlyOffendingTenant() {
        SigningKeyCoverageProbe probe = probe(jwtProps(), List.of("stale-kid"),
                List.of(new ActiveTenantUser(TENANT_A, USER_A), new ActiveTenantUser(TENANT_B, USER_A)));
        assertThatThrownBy(() -> probe.run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("tenant=" + TENANT_A)
                .hasMessageContaining("stale-kid")
                .hasMessageNotContaining("tenant=" + TENANT_B);
    }

    // ---- 覆盖检查关闭（测试 profile）：run() 直接返回，不触达 release 查询 ----

    @Test
    void coverageCheckDisabledReturnsEarlyWithoutContext() {
        DimluProperties props = jwtProps();
        props.setSigningCoverageCheckOnStartup(false);
        // findDistinctKeyIds 若被调用会抛 UnsupportedOperationException -> 不抛即证明早退
        SigningKeyCoverageProbe probe = probe(props, List.of(), List.of());
        assertThatCode(() -> probe.run(null)).doesNotThrowAnyException();
        assertThat(TenantContext.tenantIdOrNull()).isNull();
    }

    // ---- env 模式逐字节不变（§7.5）：行为与 P1 一致，无租户包装语义 ----

    @Test
    void envModeBehaviorUnchangedPassAndClear() {
        SigningKeyCoverageProbe probe = probe(envProps(), List.of(ACTIVE_KID), List.of());
        assertThatCode(() -> probe.run(null)).doesNotThrowAnyException();
        assertThat(TenantContext.tenantIdOrNull()).isNull();
    }

    @Test
    void envModeMissingKidFailsWithUnwrappedMessage() {
        SigningKeyCoverageProbe probe = probe(envProps(), List.of("stale-kid"), List.of());
        assertThatThrownBy(() -> probe.run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("stale-kid")
                .hasMessageNotContaining("tenant=");  // env 模式不加租户前缀（P1 原语义）
        assertThat(TenantContext.tenantIdOrNull()).isNull();
    }

    // ---- 类型引用锚定：RefreshToken/ActiveTenantUser 域模型一致性（防误删） ----

    @Test
    void domainTypesReferenceAnchors() {
        assertThat(new ActiveTenantUser(TENANT_A, USER_A).tenantId()).isEqualTo(TENANT_A);
        assertThat(new RefreshToken(UUID.randomUUID(), USER_A, "h",
                java.time.Instant.now(), null, null).consumed()).isFalse();
    }
}
