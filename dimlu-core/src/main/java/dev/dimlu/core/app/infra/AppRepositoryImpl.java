package dev.dimlu.core.app.infra;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import dev.dimlu.core.app.domain.App;
import dev.dimlu.core.app.domain.AppListItem;
import dev.dimlu.core.common.api.PageResult;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.app.port.AppRepository;

/** app 端口实现：DO <-> 领域对象转换，租户条件由拦截器注入。 */
@Repository
public class AppRepositoryImpl implements AppRepository {

    private final AppMapper mapper;

    public AppRepositoryImpl(AppMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public App insert(App app) {
        AppDo doObj = new AppDo();
        doObj.setId(app.id());
        doObj.setAppKey(app.appKey());
        doObj.setTitle(app.title());
        doObj.setStatus(app.status());
        doObj.setRevisionSeq(app.revisionSeq());
        doObj.setReleaseSeq(app.releaseSeq());
        doObj.setVersion(app.version());
        mapper.insert(doObj);
        return app;
    }

    @Override
    public Optional<App> findByAppKey(String appKey) {
        return Optional.ofNullable(mapper.selectByAppKey(appKey)).map(AppRepositoryImpl::toDomain);
    }

    @Override
    public Optional<App> findById(UUID appId) {
        return Optional.ofNullable(mapper.selectActiveById(appId)).map(AppRepositoryImpl::toDomain);
    }

    @Override
    public PageResult<AppListItem> list(String appKey, long page, int limit) {
        long offset = (page - 1) * limit;
        List<AppListItem> items =
                mapper.selectListPage(appKey, TenantContext.userId(), limit, offset);
        long total = mapper.countList(appKey);
        return PageResult.of(items, total, page, limit);
    }

    @Override
    public boolean casRename(UUID appId, long expectedVersion, String title) {
        return mapper.casRename(appId, expectedVersion, title) == 1;
    }

    @Override
    public boolean softDelete(UUID appId) {
        return mapper.softDelete(appId) == 1;
    }

    @Override
    @Transactional
    public long nextRevisionNo(UUID appId) {
        Long current = mapper.lockRevisionSeq(appId);
        if (current == null) throw dev.dimlu.core.common.api.BusinessException.notFound();
        long next = current + 1;
        if (mapper.writeRevisionSeq(appId, next) != 1) {
            throw new IllegalStateException("failed to bump revision_seq");
        }
        return next;
    }

    @Override
    @Transactional
    public long nextReleaseNo(UUID appId) {
        Long current = mapper.lockReleaseSeq(appId);
        if (current == null) throw dev.dimlu.core.common.api.BusinessException.notFound();
        long next = current + 1;
        if (mapper.writeReleaseSeq(appId, next) != 1) {
            throw new IllegalStateException("failed to bump release_seq");
        }
        return next;
    }

    /** 越权测试辅助：读取当前租户可见 app（供集成测试断言）。 */
    public List<App> findAllVisible() {
        return mapper.selectAll().stream().map(AppRepositoryImpl::toDomain).toList();
    }

    private static App toDomain(AppDo d) {
        return new App(d.getId(), d.getTenantId(), d.getAppKey(), d.getTitle(), d.getStatus(),
                d.getRevisionSeq(), d.getReleaseSeq(), d.getVersion());
    }
}
