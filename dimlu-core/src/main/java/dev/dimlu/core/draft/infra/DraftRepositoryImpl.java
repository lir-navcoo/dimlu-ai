package dev.dimlu.core.draft.infra;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Repository;

import dev.dimlu.core.draft.domain.Draft;
import dev.dimlu.core.draft.port.DraftRepository;

/** draft 端口实现。 */
@Repository
public class DraftRepositoryImpl implements DraftRepository {

    private final DraftMapper mapper;

    public DraftRepositoryImpl(DraftMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public Optional<Draft> findByOwner(UUID appId, UUID userId) {
        return Optional.ofNullable(mapper.selectByOwner(appId, userId)).map(DraftRepositoryImpl::toDomain);
    }

    @Override
    public Draft insert(Draft draft) {
        DraftDo d = new DraftDo();
        d.setId(draft.id());
        d.setAppId(draft.appId());
        d.setUserId(draft.userId());
        d.setVersion(draft.version());
        d.setDocument(draft.documentJson());
        d.setDocumentHash(draft.documentHash());
        d.setSchemaVersion(draft.schemaVersion());
        mapper.insert(d);
        return draft;
    }

    @Override
    public boolean casUpdate(UUID appId, UUID userId, long expectedVersion, String documentJson, String documentHash) {
        return mapper.casUpdate(appId, userId, expectedVersion, documentJson, documentHash) == 1;
    }

    private static Draft toDomain(DraftDo d) {
        return new Draft(d.getId(), d.getAppId(), d.getUserId(), d.getVersion(), d.getDocument(),
                d.getDocumentHash(), d.getSchemaVersion(), d.getUpdatedAt());
    }
}
