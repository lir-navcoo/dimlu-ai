package dev.dimlu.core;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import dev.dimlu.core.app.domain.App;
import dev.dimlu.core.app.domain.AppListItem;
import dev.dimlu.core.app.port.AppRepository;
import dev.dimlu.core.common.api.PageResult;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.draft.domain.Draft;
import dev.dimlu.core.draft.port.DraftRepository;
import dev.dimlu.core.release.domain.IdempotencyRecord;
import dev.dimlu.core.release.domain.Release;
import dev.dimlu.core.release.domain.ReleaseListItem;
import dev.dimlu.core.release.port.IdempotencyRepository;
import dev.dimlu.core.release.port.ObjectStorePort;
import dev.dimlu.core.release.port.ReleaseRepository;
import dev.dimlu.core.revision.domain.Revision;
import dev.dimlu.core.revision.port.RevisionRepository;
import dev.dimlu.core.pointer.domain.DeploymentPointer;
import dev.dimlu.core.pointer.port.PointerRepository;

/** 测试用内存端口实现：不依赖 DB / RustFS，覆盖状态机语义。 */
public final class Fakes {

    private Fakes() {}

    // ---- RBAC 装配助剂（P4-SPEC-RBAC §5 测试面） ----

    /** env 模式 RoleAuthorizer（直通）：standalone 控制器测试的行为与批次 4 逐字节一致。 */
    public static dev.dimlu.core.common.rbac.RoleAuthorizer envRoleAuthorizer() {
        dev.dimlu.core.common.config.DimluProperties props = new dev.dimlu.core.common.config.DimluProperties();
        props.setTenantId(UUID.randomUUID());
        props.setUserId(UUID.randomUUID());
        props.getAuth().setMode("env");
        return new dev.dimlu.core.common.rbac.RoleAuthorizer(
                new dev.dimlu.core.common.config.AuthModeGuard(props), noMemberships());
    }

    /** jwt 模式 RoleAuthorizer：membership 点查走注入的 reader（RBAC 矩阵/单调取大测试用）。 */
    public static dev.dimlu.core.common.rbac.RoleAuthorizer jwtRoleAuthorizer(
            dev.dimlu.core.common.rbac.AppMembershipReader reader) {
        dev.dimlu.core.common.config.DimluProperties props = new dev.dimlu.core.common.config.DimluProperties();
        props.getAuth().setMode("jwt");
        props.getAuth().setJwtSecret("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef");
        return new dev.dimlu.core.common.rbac.RoleAuthorizer(
                new dev.dimlu.core.common.config.AuthModeGuard(props), reader);
    }

    /** 空 membership reader：任何 (tenant, app, user) 均无 app 级角色。 */
    public static dev.dimlu.core.common.rbac.AppMembershipReader noMemberships() {
        return (tenantId, appId, userId) -> Optional.empty();
    }

    /** 读当前租户；无 context 返回 null（仅旧测试直构 App 的 legacy 路径使用）。 */
    static UUID currentTenantOrNull() {
        try {
            return TenantContext.tenantId();
        } catch (IllegalStateException noContext) {
            return null;
        }
    }

    public static class FakeApps implements AppRepository {
        public final Map<UUID, App> data = new ConcurrentHashMap<>();
        public final Map<String, UUID> byKey = new ConcurrentHashMap<>();
        public final Set<UUID> deleted = ConcurrentHashMap.newKeySet();
        public final Map<UUID, Instant> createdAtByApp = new ConcurrentHashMap<>();
        /** 模拟真实 SQL 的 draft join 推导：key = appId|userId -> pageCount。 */
        public final Map<String, Long> pageCountByApp = new ConcurrentHashMap<>();

        @Override public App insert(App app) {
            data.put(app.id(), app);
            byKey.put(app.appKey(), app.id());
            createdAtByApp.putIfAbsent(app.id(), Instant.now());
            return app;
        }
        @Override public Optional<App> findByAppKey(String key) {
            UUID id = byKey.get(key);
            if (id == null) return Optional.empty();
            App a = data.get(id);
            if (a == null || deleted.contains(a.id())) return Optional.empty();
            return Optional.of(a);
        }
        /** 与真实行为一致：软删行不可见；显式 tenantId 的 app 不属于当前租户则不可见（越权统一 404）。 */
        @Override public Optional<App> findById(UUID id) {
            App a = data.get(id);
            if (a == null || deleted.contains(a.id())) return Optional.empty();
            UUID ctx = currentTenantOrNull();
            if (a.tenantId() != null && !a.tenantId().equals(ctx)) return Optional.empty();
            return Optional.of(a);
        }
        @Override public PageResult<AppListItem> list(String appKey, long page, int limit) {
            UUID ctx = currentTenantOrNull();
            List<App> visible = data.values().stream()
                    .filter(a -> !deleted.contains(a.id()))
                    .filter(a -> appKey == null || appKey.equals(a.appKey()))
                    .filter(a -> a.tenantId() == null || a.tenantId().equals(ctx))
                    .sorted(Comparator.comparing(
                            (App a) -> createdAtByApp.getOrDefault(a.id(), Instant.EPOCH)).reversed())
                    .toList();
            long total = visible.size();
            long offset = (page - 1) * limit;
            List<AppListItem> items = visible.stream()
                    .skip(offset)
                    .limit(limit)
                    .map(a -> new AppListItem(a.id(), a.appKey(), a.title(), a.status(), a.version(),
                            createdAtByApp.get(a.id()), createdAtByApp.get(a.id()),
                            pageCountByApp.getOrDefault(a.id() + "|" + ctx, 0L)))
                    .toList();
            return PageResult.of(items, total, page, limit);
        }
        @Override public boolean casRename(UUID appId, long expectedVersion, String title) {
            App a = data.get(appId);
            if (a == null || deleted.contains(appId) || a.version() != expectedVersion) return false;
            data.put(appId, new App(a.id(), a.tenantId(), a.appKey(), title, a.status(),
                    a.revisionSeq(), a.releaseSeq(), a.version() + 1));
            return true;
        }
        @Override public boolean softDelete(UUID appId) {
            App a = data.get(appId);
            if (a == null || !deleted.add(appId)) return false;
            return true;
        }
        @Override public long nextRevisionNo(UUID appId) {
            App a = data.get(appId);
            App next = new App(a.id(), a.tenantId(), a.appKey(), a.title(), a.status(),
                    a.revisionSeq() + 1, a.releaseSeq(), a.version());
            data.put(appId, next);
            return next.revisionSeq();
        }
        @Override public long nextReleaseNo(UUID appId) {
            App a = data.get(appId);
            App next = new App(a.id(), a.tenantId(), a.appKey(), a.title(), a.status(),
                    a.revisionSeq(), a.releaseSeq() + 1, a.version());
            data.put(appId, next);
            return next.releaseSeq();
        }
    }

    /** P4-B5 共编解耦（P4-SPEC-RBAC §8.1）：app 键控共享草稿；内存模拟与真实 SQL 同语义
     * （TenantLine 注入 tenant_id 过滤——键内含当前租户，跨租户查询 miss = 404）。 */
    public static class FakeDrafts implements DraftRepository {
        public final Map<String, Draft> data = new ConcurrentHashMap<>();
        private String k(UUID appId) { return currentTenantOrNull() + "|" + appId; }
        @Override public Optional<Draft> findByApp(UUID appId) {
            return Optional.ofNullable(data.get(k(appId)));
        }
        @Override public Draft insert(Draft draft) {
            data.put(k(draft.appId()), draft);
            return draft;
        }
        @Override public boolean casUpdate(UUID appId, long expected, String json, String hash) {
            String key = k(appId);
            Draft cur = data.get(key);
            if (cur == null || cur.version() != expected) return false;
            data.put(key, new Draft(cur.id(), cur.appId(), cur.userId(), cur.version() + 1,
                    json, hash, cur.schemaVersion(), Instant.now()));
            return true;
        }
    }

    public static class FakeRevisions implements RevisionRepository {
        public final Map<UUID, Revision> byId = new ConcurrentHashMap<>();
        public final List<Revision> all = Collections.synchronizedList(new ArrayList<>());
        @Override public Optional<Revision> findByAppDraftVersion(UUID appId, UUID draftId, long dv) {
            return all.stream().filter(r -> r.appId().equals(appId) && r.draftId().equals(draftId)
                    && r.draftVersion() == dv).findFirst();
        }
        @Override public Optional<Revision> findById(UUID id) { return Optional.ofNullable(byId.get(id)); }
        @Override public Optional<Revision> findByAppAndNo(UUID appId, long no) {
            return all.stream().filter(r -> r.appId().equals(appId) && r.revisionNo() == no).findFirst();
        }
        @Override public Revision insert(Revision r) { byId.put(r.id(), r); all.add(r); return r; }
    }

    public static class FakeReleases implements ReleaseRepository {
        public final Map<UUID, Release> byId = new ConcurrentHashMap<>();
        public final List<Release> all = Collections.synchronizedList(new ArrayList<>());
        /** 模拟真实 SQL 的 revision join：releaseId -> revisionNo。 */
        public final Map<UUID, Long> revisionNoByRelease = new ConcurrentHashMap<>();
        @Override public Release insert(Release r) { byId.put(r.id(), r); all.add(r); return r; }
        @Override public Optional<Release> findById(UUID id) { return Optional.ofNullable(byId.get(id)); }
        @Override public Optional<Release> findByAppAndNo(UUID appId, long no) {
            return all.stream().filter(r -> r.appId().equals(appId) && r.releaseNo() == no).findFirst();
        }
        @Override public Optional<Release> findByIdempotencyKey(String key) {
            return all.stream().filter(r -> key.equals(r.idempotencyKey())).findFirst();
        }
        @Override public List<String> findDistinctKeyIds() {
            return all.stream().map(Release::keyId).filter(java.util.Objects::nonNull).distinct().toList();
        }
        @Override public PageResult<ReleaseListItem> listByApp(UUID appId, long page, int limit) {
            List<Release> mine = all.stream()
                    .filter(r -> r.appId().equals(appId))
                    .sorted(Comparator.comparingLong(Release::releaseNo).reversed())
                    .toList();
            long total = mine.size();
            long offset = (page - 1) * limit;
            List<ReleaseListItem> items = mine.stream()
                    .skip(offset)
                    .limit(limit)
                    .map(r -> new ReleaseListItem(r.id(), r.releaseNo(),
                            revisionNoByRelease.getOrDefault(r.id(), 0L), r.schemaHash(), r.irFormat(),
                            r.compilerVersion(), r.bundleSize(), r.keyId(), r.createdAt()))
                    .toList();
            return PageResult.of(items, total, page, limit);
        }
    }

    public static class FakeIdem implements IdempotencyRepository {
        public final Map<String, IdempotencyRecord> data = new ConcurrentHashMap<>();
        private String k(String scope, String key) { return scope + "|" + key; }
        @Override public Optional<IdempotencyRecord> find(String scope, String key) {
            return Optional.ofNullable(data.get(k(scope, key)));
        }
        @Override public boolean tryInsert(IdempotencyRecord r) {
            return data.putIfAbsent(k(r.scope(), r.key()), r) == null;
        }
        @Override public void complete(String scope, String key, UUID ref) {
            IdempotencyRecord r = data.get(k(scope, key));
            data.put(k(scope, key), new IdempotencyRecord(r.id(), r.scope(), r.key(), r.requestHash(),
                    ref, "completed", r.expiresAt()));
        }
        @Override public void markFailed(String scope, String key) {
            IdempotencyRecord r = data.get(k(scope, key));
            data.put(k(scope, key), new IdempotencyRecord(r.id(), r.scope(), r.key(), r.requestHash(),
                    r.responseRef(), "failed", r.expiresAt()));
        }
    }

    public static class FakeStore implements ObjectStorePort {
        public final Map<String, byte[]> objects = new ConcurrentHashMap<>();
        @Override public long put(String key, byte[] content) { objects.put(key, content); return content.length; }
        @Override public byte[] get(String key) {
            byte[] v = objects.get(key);
            if (v == null) throw new IllegalStateException("object not found: " + key);
            return v;
        }
        @Override public boolean exists(String key) { return objects.containsKey(key); }
    }

    public static class FakePointers implements PointerRepository {
        public final Map<UUID, DeploymentPointer> byApp = new ConcurrentHashMap<>();
        public final Set<UUID> deleted = ConcurrentHashMap.newKeySet();
        @Override public Optional<DeploymentPointer> findByApp(UUID appId) {
            DeploymentPointer p = byApp.get(appId);
            if (p == null || deleted.contains(appId)) return Optional.empty();
            return Optional.of(p);
        }
        @Override public DeploymentPointer insert(DeploymentPointer p) { byApp.put(p.appId(), p); return p; }
        @Override public boolean casSwitch(UUID appId, UUID releaseId, long expected, UUID by) {
            DeploymentPointer cur = byApp.get(appId);
            if (cur == null || deleted.contains(appId) || cur.version() != expected) return false;
            byApp.put(appId, new DeploymentPointer(cur.id(), cur.appId(), releaseId, cur.version() + 1,
                    Instant.now(), by));
            return true;
        }
        @Override public boolean softDeleteByApp(UUID appId) {
            DeploymentPointer p = byApp.get(appId);
            if (p == null || deleted.contains(appId)) return false;
            deleted.add(appId);
            return true;
        }
    }
}
