package dev.dimlu.core.infra.config;
// SECURITY-WAIVER E08: 启动 Runner 仅容器本机执行，无 HTTP 入口；tenant/user 上下文来自 env 注入或 users 表（§7.5），禁止请求传入。

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import dev.dimlu.core.auth.domain.ActiveTenantUser;
import dev.dimlu.core.auth.port.UserRepository;
import dev.dimlu.core.common.config.AuthModeGuard;
import dev.dimlu.core.common.config.DimluProperties;
import dev.dimlu.core.common.config.SigningKeyRing;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.release.port.ReleaseRepository;

/**
 * 启动覆盖检查（§6.4.3 / AC-30）：非删除 release 的 kid 必须落在 active ∪ accepted，
 * 缺失即终止启动并列出缺失 kid（不列 secret）。测试 profile 可关闭，逻辑本身由单元测试覆盖。
 * 租户来源（P2-SPEC-JWT §7.5 / AC-JWT-24）：mode=env 沿用 env 注入值（行为逐字节不变）；
 * mode=jwt 从 users 表解析 distinct tenant 逐租户迭代（users 不在 TENANT_TABLES，无上下文可直查），
 * users 无 active 行即启动失败指名（无种子用户 = 无人可登录的坏部署）；
 * Runner 无 afterCompletion 兜底，临时上下文必须 finally 清理、异常路径不残留 ThreadLocal。
 */
@Component
public class SigningKeyCoverageProbe implements ApplicationRunner {

    private static final String PROBE_REQUEST_ID = "startup-signing-coverage";

    private final SigningKeyRing keyRing;
    private final ReleaseRepository releases;
    private final DimluProperties props;
    private final AuthModeGuard authModeGuard;
    private final UserRepository users;

    public SigningKeyCoverageProbe(SigningKeyRing keyRing, ReleaseRepository releases,
                                   DimluProperties props, AuthModeGuard authModeGuard,
                                   UserRepository users) {
        this.keyRing = keyRing;
        this.releases = releases;
        this.props = props;
        this.authModeGuard = authModeGuard;
        this.users = users;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!props.isSigningCoverageCheckOnStartup()) return;
        if (authModeGuard.mode() == AuthModeGuard.Mode.JWT) {
            runPerTenant();
            return;
        }
        // env 模式：与 P1 逐字节一致——启动线程没有请求上下文；TenantLineInterceptor 强制要求 tenant_id，
        // 用 env 注入的 tenant 显式建立上下文，查询结束后无条件清理（不留脏 ThreadLocal）。
        TenantContext.set(props.getTenantId(), props.getUserId(), PROBE_REQUEST_ID);
        try {
            keyRing.assertCoverage(releases.findDistinctKeyIds());
        } finally {
            TenantContext.clear();
        }
    }

    /** jwt 模式（§7.5）：users 表解析租户、逐租户独立覆盖检查，任一 (tenant, kid) 缺失即失败并列出该对。 */
    private void runPerTenant() {
        // users 不在 TENANT_TABLES（§3.5 坑 1）：无租户上下文可直查；租户从用户行解析（与登录模型同源）
        List<ActiveTenantUser> activeUsers = users.findActiveUsersByTenant();
        if (activeUsers.isEmpty()) {
            throw new IllegalStateException("mode=jwt 启动失败：users 表无 active 用户"
                    + "（种子脚本 db/seed-users.sql 未执行？无人可登录的坏部署，§7.5/AC-JWT-24）");
        }
        Map<UUID, UUID> oneUserPerTenant = new LinkedHashMap<>();
        for (ActiveTenantUser u : activeUsers) {
            oneUserPerTenant.putIfAbsent(u.tenantId(), u.userId());
        }
        try {
            for (Map.Entry<UUID, UUID> entry : oneUserPerTenant.entrySet()) {
                TenantContext.set(entry.getKey(), entry.getValue(), PROBE_REQUEST_ID);
                try {
                    keyRing.assertCoverage(releases.findDistinctKeyIds());
                } catch (IllegalStateException missing) {
                    // 列出缺失 (tenant, kid) 对；消息不回显 secret
                    throw new IllegalStateException("signing key coverage check failed for tenant="
                            + entry.getKey() + ": " + missing.getMessage(), missing);
                }
            }
        } finally {
            // Runner 无 afterCompletion 兜底：finally 清理，异常路径不残留 ThreadLocal（§7.5）
            TenantContext.clear();
        }
    }
}
