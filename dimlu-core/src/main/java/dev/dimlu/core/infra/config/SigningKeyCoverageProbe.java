package dev.dimlu.core.infra.config;

import java.util.UUID;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import dev.dimlu.core.common.config.DimluProperties;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.common.config.SigningKeyRing;
import dev.dimlu.core.release.port.ReleaseRepository;

/**
 * 启动覆盖检查（§6.4.3 / AC-30）：非删除 release 的 kid 必须落在 active ∪ accepted，
 * 缺失即终止启动并列出缺失 kid（不列 secret）。测试 profile 可关闭，逻辑本身由单元测试覆盖。
 */
@Component
public class SigningKeyCoverageProbe implements ApplicationRunner {

    private final SigningKeyRing keyRing;
    private final ReleaseRepository releases;
    private final DimluProperties props;

    public SigningKeyCoverageProbe(SigningKeyRing keyRing, ReleaseRepository releases, DimluProperties props) {
        this.keyRing = keyRing;
        this.releases = releases;
        this.props = props;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!props.isSigningCoverageCheckOnStartup()) return;
        // 启动线程没有请求上下文；TenantLineInterceptor 会强制要求 tenant_id，
        // 因此用 env 注入的 tenant 显式建立上下文，查询结束后无条件清理（不留脏 ThreadLocal）。
        UUID tenant = props.getTenantId();
        TenantContext.set(tenant, props.getUserId(), "startup-signing-coverage");
        try {
            keyRing.assertCoverage(releases.findDistinctKeyIds());
        } finally {
            TenantContext.clear();
        }
    }
}
