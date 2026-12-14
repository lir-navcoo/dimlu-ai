package dev.dimlu.core.apikey.infra;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Repository;

import dev.dimlu.core.apikey.domain.ApiKey;
import dev.dimlu.core.apikey.port.ApiKeyRepository;

/** api_keys 端口实现：DO <-> 领域对象转换；不回传 hash（领域对象仅供鉴权/管理内部使用）。 */
@Repository
public class ApiKeyRepositoryImpl implements ApiKeyRepository {

    private final ApiKeyMapper mapper;

    public ApiKeyRepositoryImpl(ApiKeyMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public ApiKey insert(ApiKey key) {
        ApiKeyDo d = new ApiKeyDo();
        d.setId(key.id());
        d.setTenantId(key.tenantId());
        d.setName(key.name());
        d.setKeyHash(key.keyHash());
        d.setKeyPrefix(key.keyPrefix());
        d.setCreatedBy(key.createdBy());
        d.setCreatedAt(key.createdAt());
        d.setVersion(key.version());
        mapper.insert(d);
        return key;
    }

    @Override
    public Optional<ApiKey> findByHash(String keyHash) {
        return Optional.ofNullable(mapper.selectByHash(keyHash)).map(ApiKeyRepositoryImpl::toDomain);
    }

    @Override
    public Optional<ApiKey> findByIdAndTenant(UUID id, UUID tenantId) {
        return Optional.ofNullable(mapper.selectByIdAndTenant(id, tenantId)).map(ApiKeyRepositoryImpl::toDomain);
    }

    @Override
    public boolean markRevoked(UUID id, UUID tenantId) {
        return mapper.markRevoked(id, tenantId, Instant.now()) == 1;
    }

    @Override
    public List<ApiKey> listByTenant(UUID tenantId, int limit, long offset) {
        return mapper.selectPageByTenant(tenantId, limit, offset).stream()
                .map(ApiKeyRepositoryImpl::toDomain).toList();
    }

    @Override
    public long countByTenant(UUID tenantId) {
        return mapper.countByTenant(tenantId);
    }

    @Override
    public void touchLastUsed(UUID id, Instant lastUsedAt) {
        mapper.touchLastUsed(id, lastUsedAt);
    }

    private static ApiKey toDomain(ApiKeyDo d) {
        return new ApiKey(d.getId(), d.getTenantId(), d.getName(), d.getKeyHash(), d.getKeyPrefix(),
                d.getCreatedBy(), d.getCreatedAt(), d.getLastUsedAt(), d.getRevokedAt(), d.getVersion());
    }
}
