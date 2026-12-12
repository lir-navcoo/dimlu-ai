package dev.dimlu.core.pointer.infra;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Repository;

import dev.dimlu.core.pointer.domain.DeploymentPointer;
import dev.dimlu.core.pointer.port.PointerRepository;

/** pointer 端口实现。 */
@Repository
public class PointerRepositoryImpl implements PointerRepository {

    private final PointerMapper mapper;

    public PointerRepositoryImpl(PointerMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public Optional<DeploymentPointer> findByApp(UUID appId) {
        return Optional.ofNullable(mapper.selectByApp(appId)).map(PointerRepositoryImpl::toDomain);
    }

    @Override
    public DeploymentPointer insert(DeploymentPointer pointer) {
        PointerDo d = new PointerDo();
        d.setId(pointer.id());
        d.setAppId(pointer.appId());
        d.setReleaseId(pointer.releaseId());
        d.setVersion(pointer.version());
        d.setActivatedAt(pointer.activatedAt() == null ? Instant.now() : pointer.activatedAt());
        d.setActivatedBy(pointer.activatedBy());
        mapper.insert(d);
        return pointer;
    }

    @Override
    public boolean casSwitch(UUID appId, UUID releaseId, long expectedVersion, UUID activatedBy) {
        return mapper.casSwitch(appId, releaseId, expectedVersion, activatedBy) == 1;
    }

    @Override
    public boolean softDeleteByApp(UUID appId) {
        return mapper.softDeleteByApp(appId) == 1;
    }

    private static DeploymentPointer toDomain(PointerDo d) {
        return new DeploymentPointer(d.getId(), d.getAppId(), d.getReleaseId(), d.getVersion(),
                d.getActivatedAt(), d.getActivatedBy());
    }
}
