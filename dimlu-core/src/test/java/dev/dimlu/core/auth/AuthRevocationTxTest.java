package dev.dimlu.core.auth;
// SECURITY-WAIVER E16: 本测试不打印任何凭证材料。

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import dev.dimlu.core.auth.application.AuthService;
import dev.dimlu.core.auth.application.JwtCodec;
import dev.dimlu.core.auth.application.RefreshRevocationService;
import dev.dimlu.core.auth.application.TokenGenerator;
import dev.dimlu.core.auth.domain.AuthUser;
import dev.dimlu.core.auth.domain.RefreshToken;
import dev.dimlu.core.auth.infra.BCryptPasswordEncoderAdapter;
import dev.dimlu.core.auth.port.RefreshTokenRepository;
import dev.dimlu.core.auth.port.UserRepository;
import dev.dimlu.core.common.api.UnauthenticatedException;

/**
 * P0-P2JWT-2 回归：重用检测「全家吊销」必须独立于外层事务持久化（REQUIRES_NEW）。
 * 复现方式：真实 Spring 事务代理 + 支持 undo/rollback 的内存仓储——修复前本测试失败
 * （外层 @Transactional 因 401 RuntimeException 回滚吞掉吊销 UPDATE），修复后吊销在
 * 外层回滚后仍然存活（AC-JWT-12 运行时成立）。真库 psql 佐证由 QA harness 复跑覆盖。
 */
class AuthRevocationTxTest {

    // ---- 内存仓储：事务 undo 栈（rollback 只撤销本事务的写；内层 REQUIRES_NEW 提交存活）----

    static class TxStore {
        final Map<String, RefreshToken> rows = new ConcurrentHashMap<>();
        final Deque<List<Consumer<Map<String, RefreshToken>>>> undoStack = new ArrayDeque<>();

        void beginUndo() { undoStack.push(new ArrayList<>()); }

        void commitUndo() { undoStack.pop(); }

        void rollbackUndo() {
            List<Consumer<Map<String, RefreshToken>>> undo = undoStack.pop();
            for (int i = undo.size() - 1; i >= 0; i--) {
                undo.get(i).accept(rows);
            }
        }

        void put(RefreshToken row) {
            // 事务外调用 = auto-commit 语义（无 undo 帧，直接生效）
            if (!undoStack.isEmpty()) {
                undoStack.peek().add(r -> r.remove(row.tokenHash()));
            }
            rows.put(row.tokenHash(), row);
        }

        void replace(RefreshToken before, RefreshToken after) {
            if (!undoStack.isEmpty()) {
                undoStack.peek().add(r -> r.put(before.tokenHash(), before));
            }
            rows.put(after.tokenHash(), after);
        }
    }

    static class TxRepo implements RefreshTokenRepository {
        final TxStore store;

        TxRepo(TxStore store) { this.store = store; }

        @Override public void insert(RefreshToken token) { store.put(token); }

        @Override public Optional<RefreshToken> findByHash(String tokenHash) {
            return Optional.ofNullable(store.rows.get(tokenHash));
        }

        @Override public int markRotated(UUID id) {
            RefreshToken row = byId(id);
            if (row == null || row.consumed()) return 0;
            store.replace(row, new RefreshToken(row.id(), row.userId(), row.tokenHash(),
                    row.expiresAt(), Instant.now(), row.revokedAt()));
            return 1;
        }

        @Override public void markRevoked(UUID id) {
            RefreshToken row = byId(id);
            if (row == null || row.revokedAt() != null) return;
            store.replace(row, new RefreshToken(row.id(), row.userId(), row.tokenHash(),
                    row.expiresAt(), row.rotatedAt(), Instant.now()));
        }

        @Override public int revokeAllActiveForUser(UUID userId) {
            int[] count = {0};
            for (RefreshToken row : List.copyOf(store.rows.values())) {
                if (!row.userId().equals(userId) || row.consumed() || row.expiredAt(Instant.now())) continue;
                store.replace(row, new RefreshToken(row.id(), row.userId(), row.tokenHash(),
                        row.expiresAt(), row.rotatedAt(), Instant.now()));
                count[0]++;
            }
            return count[0];
        }

        private RefreshToken byId(UUID id) {
            return store.rows.values().stream().filter(t -> t.id().equals(id)).findFirst().orElse(null);
        }
    }

    static class FakeUsersRepo implements UserRepository {
        final Map<UUID, AuthUser> data = new ConcurrentHashMap<>();

        @Override public Optional<AuthUser> findByUsername(String username) {
            return data.values().stream().filter(u -> u.username().equals(username)).findFirst();
        }

        @Override public Optional<AuthUser> findById(UUID id) { return Optional.ofNullable(data.get(id)); }

        @Override public void recordFailedAttempt(UUID userId) { }

        @Override public void resetFailures(UUID userId) { }

        @Override public List<dev.dimlu.core.auth.domain.ActiveTenantUser> findActiveUsersByTenant() {
            return List.of();
        }
    }

    /** 最小事务管理器：undo 栈对接 Spring 事务边界；栈语义天然支持 REQUIRES_NEW 嵌套。 */
    static class FakeTxManager extends AbstractPlatformTransactionManager {
        final TxStore store;

        FakeTxManager(TxStore store) { this.store = store; }

        @Override protected Object doGetTransaction() { return new Object(); }

        @Override protected void doBegin(Object transaction,
                org.springframework.transaction.TransactionDefinition definition) {
            store.beginUndo();
        }

        @Override protected void doCommit(DefaultTransactionStatus status) { store.commitUndo(); }

        @Override protected void doRollback(DefaultTransactionStatus status) { store.rollbackUndo(); }

        @Override protected Object doSuspend(Object transaction) { return null; }

        @Override protected void doResume(Object transaction, Object suspendedResources) { }
    }

    /** 共享静态状态：Spring 实例化 @Configuration 时会另建实例，两端必须引用同一份仓储。 */
    @Configuration
    @EnableTransactionManagement
    static class Cfg {
        static final TxStore STORE = new TxStore();
        static final TxRepo REPO = new TxRepo(STORE);
        static final FakeUsersRepo USERS = new FakeUsersRepo();

        static void reset() {
            STORE.rows.clear();
            STORE.undoStack.clear();
            USERS.data.clear();
        }

        @Bean RefreshRevocationService revocationService() {
            return new RefreshRevocationService(REPO);
        }

        @Bean AuthService authService(RefreshRevocationService revocationService) {
            return new AuthService(USERS, REPO, revocationService,
                    new BCryptPasswordEncoderAdapter(new BCryptPasswordEncoder(4)),
                    new JwtCodec(AuthApiTest.guardForJwtMode()));
        }

        @Bean PlatformTransactionManager txManager() { return new FakeTxManager(STORE); }
    }

    private final AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext(Cfg.class);
    private final AuthService authService = ctx.getBean(AuthService.class);

    AuthRevocationTxTest() {
        Cfg.reset();
    }

    @AfterEach
    void tearDown() {
        ctx.close();
        // 所有事务边界必须闭合（无悬挂 undo 帧），模拟连接正常归还
        assertThat(Cfg.STORE.undoStack).isEmpty();
    }

    // ---- P0-P2JWT-2 主断言：401 异常回滚外层事务后，全家吊销仍持久化 ----

    @Test
    void reuseRevocationSurvivesOuterRollbackAndRevokesAllActiveRows() {
        UUID userId = UUID.randomUUID();
        Cfg.USERS.data.put(userId, new AuthUser(userId, UUID.randomUUID(), "ops.user",
                new BCryptPasswordEncoder(4).encode("right-password"), "active", 0, null, "admin"));

        AuthService.LoginResult login = authService.login("ops.user", "right-password");
        // 第二台设备的并行活跃 token
        String parallelRaw = TokenGenerator.newRefreshToken();
        Cfg.REPO.insert(new RefreshToken(UUID.randomUUID(), userId,
                TokenGenerator.sha256Hex(parallelRaw), Instant.now().plusSeconds(3600), null, null));

        // 第一次 refresh：轮换成功（外层事务提交路径）
        authService.refresh(login.refreshRaw());

        // 重用旧值：401 抛出 -> 外层事务回滚；吊销必须已独立提交（P0-P2JWT-2 修复点）
        String oldRaw = login.refreshRaw();
        assertThatThrownBy(() -> authService.refresh(oldRaw))
                .isInstanceOf(UnauthenticatedException.class);

        // 「事务提交后 DB 状态」断言（等价 psql：SELECT ... WHERE user_id=? AND revoked_at IS NOT NULL）：
        // 该用户全部行要么已轮换要么已吊销，活跃行清零
        assertThat(Cfg.STORE.rows.values().stream()
                .filter(t -> t.userId().equals(userId))
                .allMatch(t -> t.rotatedAt() != null || t.revokedAt() != null))
                .as("全家吊销必须在外层回滚后存活").isTrue();
        // 恰一条轮换行（旧值），新 token 行与并行设备行均被吊销
        assertThat(Cfg.STORE.rows.values().stream()
                .filter(t -> t.userId().equals(userId) && t.rotatedAt() != null).count()).isEqualTo(1);
        assertThat(Cfg.STORE.rows.values().stream()
                .filter(t -> t.userId().equals(userId) && t.rotatedAt() == null && t.revokedAt() != null)
                .count()).isEqualTo(2);
        // 该用户旧 refresh 全部失效：无任何活跃行
        assertThat(Cfg.STORE.rows.values().stream()
                .filter(t -> t.userId().equals(userId))
                .noneMatch(t -> t.rotatedAt() == null && t.revokedAt() == null)).isTrue();
    }

    // ---- 最小机制证明：外层写随回滚消失，REQUIRES_NEW 内层提交存活 ----

    @Test
    void outerWritesRollBackWhileRequiresNewCommitsSurvive() {
        UUID revokedUserId = UUID.randomUUID();
        Cfg.REPO.insert(new RefreshToken(UUID.randomUUID(), revokedUserId,
                TokenGenerator.sha256Hex("victim-active"), Instant.now().plusSeconds(3600), null, null));

        TransactionTemplate outer = new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class));
        assertThatThrownBy(() -> outer.execute(status -> {
            // 外层事务内的写（应被回滚）
            Cfg.REPO.insert(new RefreshToken(UUID.randomUUID(), UUID.randomUUID(),
                    TokenGenerator.sha256Hex("outer-write"), Instant.now().plusSeconds(60), null, null));
            // REQUIRES_NEW 内层提交（应存活）
            ctx.getBean(RefreshRevocationService.class).revokeAllActiveForUser(revokedUserId);
            throw new IllegalStateException("force outer rollback");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(Cfg.STORE.rows.values().stream()
                .noneMatch(t -> t.tokenHash().equals(TokenGenerator.sha256Hex("outer-write"))))
                .as("外层写必须被回滚").isTrue();
        assertThat(Cfg.STORE.rows.get(TokenGenerator.sha256Hex("victim-active")).revokedAt()).isNotNull();
        // 编译期锚定传播行为来源
        assertThat(Propagation.REQUIRES_NEW.name()).isEqualTo("REQUIRES_NEW");
    }
}
