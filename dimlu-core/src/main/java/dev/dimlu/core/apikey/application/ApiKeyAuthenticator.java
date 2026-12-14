package dev.dimlu.core.apikey.application;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;

import dev.dimlu.core.apikey.domain.ApiKey;
import dev.dimlu.core.apikey.port.ApiKeyRepository;
import dev.dimlu.core.auth.application.TokenGenerator;

/**
 * API Key 鉴权查表（P4-SPEC §4.3）：sha256(原文) 查 uq_api_key_hash；
 * 无匹配 -> invalid_api_key；revoked_at 非空 -> revoked_api_key（message 由拦截器统一）。
 * 每请求查表是吊销即刻生效的代价（§5.1 定案）；命中活跃 key 顺带登记 last_used_at（内存聚合）。
 */
@Service
public class ApiKeyAuthenticator {

    /** 鉴权裁决：keyId/tenantId 供上下文注入；revoked 只参与 reason 细分，不对外区分文案。 */
    public record AuthResult(UUID keyId, UUID tenantId, boolean revoked) {

        public static AuthResult noMatch() {
            return new AuthResult(null, null, false);
        }

        public static AuthResult active(UUID keyId, UUID tenantId) {
            return new AuthResult(keyId, tenantId, false);
        }

        public static AuthResult revoked(UUID keyId, UUID tenantId) {
            return new AuthResult(keyId, tenantId, true);
        }
    }

    private final ApiKeyRepository repository;
    private final ApiKeyLastUsedRecorder lastUsedRecorder;

    public ApiKeyAuthenticator(ApiKeyRepository repository, ApiKeyLastUsedRecorder lastUsedRecorder) {
        this.repository = repository;
        this.lastUsedRecorder = lastUsedRecorder;
    }

    public AuthResult authenticate(String rawKey) {
        Optional<ApiKey> found = repository.findByHash(TokenGenerator.sha256Hex(rawKey));
        if (found.isEmpty()) return AuthResult.noMatch();
        ApiKey key = found.get();
        if (key.revoked()) return AuthResult.revoked(key.id(), key.tenantId());
        lastUsedRecorder.touch(key.id());
        // key 态结构化日志上下文：keyId + keyPrefix（只落指纹前缀，不含明文/hash 全值，§5.3 坑 3 / §8.3）
        org.slf4j.MDC.put("keyId", key.id().toString());
        org.slf4j.MDC.put("keyPrefix", key.keyPrefix());
        return AuthResult.active(key.id(), key.tenantId());
    }
}
