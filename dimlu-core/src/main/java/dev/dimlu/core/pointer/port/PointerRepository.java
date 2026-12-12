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

    /** 软删该 app 的指针（P2-SPEC §2.4）：与 app 软删同事务；已删返回 false。 */
    boolean softDeleteByApp(UUID appId);
}
