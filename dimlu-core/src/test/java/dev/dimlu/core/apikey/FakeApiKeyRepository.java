package dev.dimlu.core.apikey;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import dev.dimlu.core.apikey.domain.ApiKey;
import dev.dimlu.core.apikey.port.ApiKeyRepository;

/** api_keys 内存端口实现（测试用）：语义与真实 SQL 一致（守卫式吊销、created_at DESC、归属过滤）。 */
public class FakeApiKeyRepository implements ApiKeyRepository {

    public final Map<UUID, ApiKey> byId = new ConcurrentHashMap<>();
    public final Map<String, ApiKey> byHash = new ConcurrentHashMap<>();

    @Override
    public ApiKey insert(ApiKey key) {
        byId.put(key.id(), key);
        byHash.put(key.keyHash(), key);
        return key;
    }

    @Override
    public Optional<ApiKey> findByHash(String keyHash) {
        return Optional.ofNullable(byHash.get(keyHash));
    }

    @Override
    public Optional<ApiKey> findByIdAndTenant(UUID id, UUID tenantId) {
        ApiKey k = byId.get(id);
        if (k == null || !k.tenantId().equals(tenantId)) return Optional.empty();
        return Optional.of(k);
    }

    @Override
    public boolean markRevoked(UUID id, UUID tenantId) {
        ApiKey k = byId.get(id);
        if (k == null || !k.tenantId().equals(tenantId) || k.revoked()) return false;
        byId.put(id, new ApiKey(k.id(), k.tenantId(), k.name(), k.keyHash(), k.keyPrefix(),
                k.createdBy(), k.createdAt(), k.lastUsedAt(), Instant.now(), k.version()));
        return true;
    }

    @Override
    public List<ApiKey> listByTenant(UUID tenantId, int limit, long offset) {
        return byId.values().stream()
                .filter(k -> k.tenantId().equals(tenantId))
                .sorted(Comparator.comparing(ApiKey::createdAt).reversed())
                .skip(offset)
                .limit(limit)
                .toList();
    }

    @Override
    public long countByTenant(UUID tenantId) {
        return byId.values().stream().filter(k -> k.tenantId().equals(tenantId)).count();
    }

    @Override
    public void touchLastUsed(UUID id, Instant lastUsedAt) {
        ApiKey k = byId.get(id);
        if (k == null) return;
        Instant current = k.lastUsedAt();
        if (current == null || current.isBefore(lastUsedAt)) {
            byId.put(id, new ApiKey(k.id(), k.tenantId(), k.name(), k.keyHash(), k.keyPrefix(),
                    k.createdBy(), k.createdAt(), lastUsedAt, k.revokedAt(), k.version()));
        }
    }
}
