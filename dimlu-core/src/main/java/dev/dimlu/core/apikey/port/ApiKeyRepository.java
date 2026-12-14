package dev.dimlu.core.apikey.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import dev.dimlu.core.apikey.domain.ApiKey;

/**
 * api_keys 端口（P4-SPEC §3.1）：表不在租户拦截器集合内（key 认证发生在
 * TenantContext 建立之前，P4-SPEC §3.1 / P2-SPEC-JWT §3.5 同款已知坑），
 * 因此租户归属条件必须由查询显式携带（E09：归属条件写进查询）。
 */
public interface ApiKeyRepository {

    ApiKey insert(ApiKey key);

    /** 认证查表：按 sha256 全局唯一索引；无租户条件（上下文尚未建立）。 */
    Optional<ApiKey> findByHash(String keyHash);

    /** 管理面查询：显式 tenant 条件（跨租户 id 一律不可见，AC-OA-13）。 */
    Optional<ApiKey> findByIdAndTenant(UUID id, UUID tenantId);

    /** 吊销：守卫 revoked_at IS NULL；返回 false = 已吊销或不存在（第二次 404，无二次副作用）。 */
    boolean markRevoked(UUID id, UUID tenantId);

    List<ApiKey> listByTenant(UUID tenantId, int limit, long offset);

    long countByTenant(UUID tenantId);

    /** last_used_at 延迟批量落库（§5.3 坑 2，分钟级粒度）；只前进不回退。 */
    void touchLastUsed(UUID id, Instant lastUsedAt);
}
