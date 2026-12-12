package dev.dimlu.core.release.infra;
// SECURITY-WAIVER E33: 幂等键冲突（同 key 不同 requestHash）由 ReleaseService/DraftImportService 返回 409 conflict；本文件为 DTO/DO/端口，不含请求处理。

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Repository;

import dev.dimlu.core.common.api.PageResult;
import dev.dimlu.core.release.domain.Release;
import dev.dimlu.core.release.domain.ReleaseListItem;
import dev.dimlu.core.release.port.ReleaseRepository;

/** release 端口实现。 */
@Repository
public class ReleaseRepositoryImpl implements ReleaseRepository {

    private final ReleaseMapper mapper;

    public ReleaseRepositoryImpl(ReleaseMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public Release insert(Release release) {
        ReleaseDo d = new ReleaseDo();
        d.setId(release.id());
        d.setAppId(release.appId());
        d.setReleaseNo(release.releaseNo());
        d.setRevisionId(release.revisionId());
        d.setBundleKey(release.bundleKey());
        d.setBundleSize(release.bundleSize());
        d.setIrFormat(release.irFormat());
        d.setCompilerVersion(release.compilerVersion());
        d.setSchemaHash(release.schemaHash());
        d.setDiagnosticsDigest(release.diagnosticsDigest());
        d.setCapabilities(release.capabilitiesJson());
        d.setSignature(release.signature());
        d.setKeyId(release.keyId());
        d.setIdempotencyKey(release.idempotencyKey());
        mapper.insert(d);
        return release;
    }

    @Override
    public Optional<Release> findById(UUID releaseId) {
        return Optional.ofNullable(mapper.selectById(releaseId)).map(ReleaseRepositoryImpl::toDomain);
    }

    @Override
    public Optional<Release> findByAppAndNo(UUID appId, long releaseNo) {
        return Optional.ofNullable(mapper.selectByAppAndNo(appId, releaseNo)).map(ReleaseRepositoryImpl::toDomain);
    }

    @Override
    public Optional<Release> findByIdempotencyKey(String key) {
        return Optional.ofNullable(mapper.selectByIdempotencyKey(key)).map(ReleaseRepositoryImpl::toDomain);
    }

    @Override
    public List<String> findDistinctKeyIds() {
        return mapper.selectDistinctKeyIds();
    }

    @Override
    public PageResult<ReleaseListItem> listByApp(UUID appId, long page, int limit) {
        long offset = (page - 1) * limit;
        List<ReleaseListItem> items = mapper.selectListByApp(appId, limit, offset);
        long total = mapper.countByApp(appId);
        return PageResult.of(items, total, page, limit);
    }

    private static Release toDomain(ReleaseDo d) {
        return new Release(d.getId(), d.getAppId(), d.getReleaseNo(), d.getRevisionId(), d.getBundleKey(),
                d.getBundleSize(), d.getIrFormat(), d.getCompilerVersion(), d.getSchemaHash(),
                d.getDiagnosticsDigest(), d.getCapabilities(), d.getSignature(), d.getKeyId(),
                d.getIdempotencyKey(), d.getCreatedAt());
    }
}
