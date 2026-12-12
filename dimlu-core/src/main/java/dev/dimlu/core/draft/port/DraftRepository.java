package dev.dimlu.core.draft.port;

import java.util.Optional;
import java.util.UUID;

import dev.dimlu.core.draft.domain.Draft;

/** draft 数据访问端口。 */
public interface DraftRepository {

    Optional<Draft> findByOwner(UUID appId, UUID userId);

    Draft insert(Draft draft);

    /** CAS 更新：仅当 version == expected 时更新并返回 true；否则返回 false（AC-03）。 */
    boolean casUpdate(UUID appId, UUID userId, long expectedVersion, String documentJson, String documentHash);
}
