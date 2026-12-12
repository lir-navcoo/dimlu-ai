package dev.dimlu.core.revision.infra;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Repository;

import dev.dimlu.core.revision.domain.Revision;
import dev.dimlu.core.revision.port.RevisionRepository;

/** revision 端口实现。 */
@Repository
public class RevisionRepositoryImpl implements RevisionRepository {

    private final RevisionMapper mapper;

    public RevisionRepositoryImpl(RevisionMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public Optional<Revision> findByAppDraftVersion(UUID appId, UUID draftId, long draftVersion) {
        return Optional.ofNullable(mapper.selectByAppDraftVersion(appId, draftId, draftVersion))
                .map(RevisionRepositoryImpl::toDomain);
    }

    @Override
    public Optional<Revision> findById(UUID revisionId) {
        return Optional.ofNullable(mapper.selectById(revisionId)).map(RevisionRepositoryImpl::toDomain);
    }

    @Override
    public Optional<Revision> findByAppAndNo(UUID appId, long revisionNo) {
        return Optional.ofNullable(mapper.selectByAppAndNo(appId, revisionNo)).map(RevisionRepositoryImpl::toDomain);
    }

    @Override
    public Revision insert(Revision revision) {
        RevisionDo d = new RevisionDo();
        d.setId(revision.id());
        d.setAppId(revision.appId());
        d.setRevisionNo(revision.revisionNo());
        d.setDraftId(revision.draftId());
        d.setDraftVersion(revision.draftVersion());
        d.setDocument(revision.documentJson());
        d.setSchemaHash(revision.schemaHash());
        d.setCompilerVersion(revision.compilerVersion());
        d.setGateResult(revision.gateResult());
        d.setDiagnostics(revision.diagnosticsJson());
        mapper.insert(d);
        return revision;
    }

    private static Revision toDomain(RevisionDo d) {
        return new Revision(d.getId(), d.getAppId(), d.getRevisionNo(), d.getDraftId(), d.getDraftVersion(),
                d.getDocument(), d.getSchemaHash(), d.getCompilerVersion(), d.getGateResult(),
                d.getDiagnostics(), d.getCreatedAt());
    }
}
