package dev.dimlu.core.pointer.port;

import java.util.Optional;
import java.util.UUID;

import dev.dimlu.core.pointer.domain.DeploymentPointer;

/** pointer 数据访问端口。 */
public interface PointerRepository {

    Optional<DeploymentPointer> findByApp(UUID appId);

    DeploymentPointer insert(DeploymentPointer pointer);

    /** CAS：仅当 version == expected 时切换；返回 true 成功。 */
    boolean casSwitch(UUID appId, UUID releaseId, long expectedVersion, UUID activatedBy);
}
