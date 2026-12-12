package dev.dimlu.core.release.infra;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;

import dev.dimlu.core.release.domain.IdempotencyRecord;
import dev.dimlu.core.release.port.IdempotencyRepository;

/** 幂等记录端口实现。tryInsert 依赖 UNIQUE(tenant_id, scope, key) 兜并发（E15）。 */
@Repository
public class IdempotencyRepositoryImpl implements IdempotencyRepository {

    private final IdempotencyMapper mapper;

    public IdempotencyRepositoryImpl(IdempotencyMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public Optional<IdempotencyRecord> find(String scope, String key) {
        return Optional.ofNullable(mapper.selectByKey(scope, key)).map(IdempotencyRepositoryImpl::toDomain);
    }

    @Override
    public boolean tryInsert(IdempotencyRecord record) {
        IdempotencyDo d = new IdempotencyDo();
        d.setId(record.id() == null ? UUID.randomUUID() : record.id());
        d.setScope(record.scope());
        d.setKey(record.key());
        d.setRequestHash(record.requestHash());
        d.setResponseRef(record.responseRef());
        d.setStatus(record.status() == null ? "in_progress" : record.status());
        d.setExpiresAt(record.expiresAt() == null ? Instant.now().plusSeconds(86400) : record.expiresAt());
        try {
            mapper.insert(d);
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    @Override
    public void complete(String scope, String key, UUID responseRef) {
        if (mapper.complete(scope, key, responseRef) != 1) {
            throw new IllegalStateException("failed to complete idempotency record");
        }
    }

    @Override
    public void markFailed(String scope, String key) {
        mapper.markFailed(scope, key);
    }

    private static IdempotencyRecord toDomain(IdempotencyDo d) {
        return new IdempotencyRecord(d.getId(), d.getScope(), d.getKey(), d.getRequestHash(),
                d.getResponseRef(), d.getStatus(), d.getExpiresAt());
    }
}
