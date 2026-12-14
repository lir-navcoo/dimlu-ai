package dev.dimlu.core.apikey.application;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import dev.dimlu.core.apikey.domain.ApiKey;
import dev.dimlu.core.apikey.port.ApiKeyRepository;
import dev.dimlu.core.auth.application.TokenGenerator;
import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.api.PageResult;
import dev.dimlu.core.common.context.TenantContext;

/**
 * 凭据管理用例（P4-SPEC §4.2 #19-21，契约字段固定）：
 * #19 服务端生成 key（客户端不传 key，CSPRNG 256-bit；明文仅响应一次，之后任何端点只回 keyPrefix）；
 * #20 只返回本租户（created_at DESC，不含 key/hash）；#21 吊销即刻生效、重复吊销 404、不物理删行。
 * 事件日志只含 keyId/keyPrefix，不含明文或 hash 全值（§5.3 坑 3 / §8.3）。
 */
@Service
public class ApiKeyService {

    private static final Logger log = LoggerFactory.getLogger(ApiKeyService.class);

    public static final String KEY_PREFIX_CONSTANT = "dimlu_ak_";
    /** 256-bit CSPRNG -> base64url 无填充 = 43 字符（AC-OA-03）。 */
    private static final int KEY_BYTES = 32;
    private static final int NAME_MAX = 64;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final ApiKeyRepository repository;

    public ApiKeyService(ApiKeyRepository repository) {
        this.repository = repository;
    }

    public record CreatedKey(UUID id, String name, String key, String keyPrefix, Instant createdAt) {}

    /** #19：无幂等键，重试安全（重复 POST 产生两个不同 key，无数据损坏副作用，§4.2 语义细则）。 */
    public CreatedKey create(String name) {
        if (name == null || name.isBlank()) {
            throw invalidName("name must not be blank");
        }
        String trimmed = name.trim();
        if (trimmed.length() > NAME_MAX) {
            throw invalidName("name must be within 64 characters");
        }
        UUID id = UUID.randomUUID();
        String key = KEY_PREFIX_CONSTANT + Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes());
        ApiKey stored = repository.insert(new ApiKey(id, TenantContext.tenantId(), trimmed,
                TokenGenerator.sha256Hex(key), key.substring(0, 12), TenantContext.userId(),
                Instant.now(), null, null, 1L));
        log.info("key_created keyId={} keyPrefix={} createdBy={}",
                stored.id(), stored.keyPrefix(), stored.createdBy());
        return new CreatedKey(stored.id(), stored.name(), key, stored.keyPrefix(), stored.createdAt());
    }

    /** #20：只返回本租户（归属条件显式进查询，E09）；revokedAt 非 null 即已吊销。 */
    public PageResult<ListedKey> list(long page, int limit) {
        long offset = (page - 1) * limit;
        List<ApiKey> rows = repository.listByTenant(TenantContext.tenantId(), limit, offset);
        long total = repository.countByTenant(TenantContext.tenantId());
        List<ListedKey> items = rows.stream().map(k -> new ListedKey(k.id(), k.name(), k.keyPrefix(),
                k.createdBy(), k.createdAt(), k.lastUsedAt(), k.revokedAt())).toList();
        return PageResult.of(items, total, page, limit);
    }

    public record ListedKey(UUID id, String name, String keyPrefix, UUID createdBy, Instant createdAt,
                            Instant lastUsedAt, Instant revokedAt) {}

    /** #21：守卫式吊销（第二次 404，无二次副作用）；跨租户/不存在统一 404（AC-OA-13）。 */
    public UUID revoke(UUID id) {
        if (!repository.markRevoked(id, TenantContext.tenantId())) {
            // 区分不存在与已吊销都不外泄：统一 404（§4.2 #21）
            repository.findByIdAndTenant(id, TenantContext.tenantId())
                    .orElseThrow(BusinessException::notFound);
            throw BusinessException.notFound();
        }
        repository.findByIdAndTenant(id, TenantContext.tenantId()).ifPresent(k ->
                log.info("key_revoked keyId={} keyPrefix={} revokedBy={}",
                        k.id(), k.keyPrefix(), TenantContext.subjectOrNull()));
        return id;
    }

    private static byte[] randomBytes() {
        byte[] raw = new byte[KEY_BYTES];
        RANDOM.nextBytes(raw);
        return raw;
    }

    private static BusinessException invalidName(String message) {
        return BusinessException.badRequest(List.of(Map.of(
                "path", "/name", "code", "invalid", "message", message)));
    }
}
