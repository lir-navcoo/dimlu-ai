package dev.dimlu.core.revision.port;

import java.util.Optional;
import java.util.UUID;

import dev.dimlu.core.revision.domain.Revision;

/** revision 数据访问端口。 */
public interface RevisionRepository {

    Optional<Revision> findByAppDraftVersion(UUID appId, UUID draftId, long draftVersion);

    Optional<Revision> findById(UUID revisionId);

    Optional<Revision> findByAppAndNo(UUID appId, long revisionNo);

    Revision insert(Revision revision);
}
