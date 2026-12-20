package dev.dimlu.core.release;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import dev.dimlu.core.Fakes;
import dev.dimlu.core.app.domain.App;
import dev.dimlu.core.release.application.ReleaseCommitter;

/**
 * P1-2（GLOBAL-REVIEW）序号原子性回归：序号分配在 committer 事务内、tryInsert 成功后才递增。
 * 并发败者（同幂等键重复提交）在 tryInsert 处返回 0，不触碰 release_seq——无序号空洞。
 */
class ReleaseNoAtomicityTest {

    private static final UUID TENANT = UUID.randomUUID();

    @Test
    void loserDoesNotConsumeReleaseNo() {
        Fakes.FakeApps apps = new Fakes.FakeApps();
        Fakes.FakeReleases releases = new Fakes.FakeReleases();
        Fakes.FakeIdem idem = new Fakes.FakeIdem();
        ReleaseCommitter committer = new ReleaseCommitter(releases, apps, idem);

        UUID appId = UUID.randomUUID();
        apps.insert(new App(appId, TENANT, "seq-app", "序号应用", "active", 0, 0, 1));

        long first = committer.commit("idem-key", "hash", appId, UUID.randomUUID(),
                "bk1", 10, "ir", "structural-0.1.0", "schema", "digest", "[]",
                "sig", "k1", UUID.randomUUID(), null);
        assertThat(first).isEqualTo(1L);

        // 败者：同幂等键再提交，tryInsert 失败 → 返回 0，不分配序号
        long loser = committer.commit("idem-key", "hash", appId, UUID.randomUUID(),
                "bk2", 10, "ir", "structural-0.1.0", "schema", "digest", "[]",
                "sig", "k1", UUID.randomUUID(), null);
        assertThat(loser).isZero();

        // 下一成功提交的序号必须是 2（无空洞），而非 3
        long next = committer.commit("idem-key-2", "hash2", appId, UUID.randomUUID(),
                "bk3", 10, "ir", "structural-0.1.0", "schema", "digest", "[]",
                "sig", "k1", UUID.randomUUID(), null);
        assertThat(next).isEqualTo(2L);
    }
}
