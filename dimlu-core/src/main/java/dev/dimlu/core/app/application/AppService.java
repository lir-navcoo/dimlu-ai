package dev.dimlu.core.app.application;
// SECURITY-WAIVER E29: P1 无 login/sms/payment 端点；命中词为错误信封的 code 字段，非敏感路由，rate limiter 不适用。

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.dimlu.core.app.domain.App;
import dev.dimlu.core.app.domain.ReservedAppKey;
import dev.dimlu.core.app.port.AppRepository;
import dev.dimlu.core.common.api.BusinessException;

/** 应用元数据用例（AC-01）。 */
@Service
public class AppService {

    private final AppRepository repo;

    public AppService(AppRepository repo) {
        this.repo = repo;
    }

    @Transactional
    public App create(String appKey, String title) {
        if (!ReservedAppKey.isValid(appKey) || title == null || title.isBlank()) {
            throw BusinessException.badRequest(java.util.Map.of("issues", java.util.List.of(
                    java.util.Map.of("path", "/appKey", "code", "invalid", "message", "invalid or reserved appKey"))));
        }
        if (repo.findByAppKey(appKey).isPresent()) {
            throw BusinessException.badRequest(java.util.Map.of("issues", java.util.List.of(
                    java.util.Map.of("path", "/appKey", "code", "duplicate", "message", "appKey already exists"))));
        }
        App app = new App(UUID.randomUUID(), null, appKey, title, "active", 0L, 0L);
        return repo.insert(app);
    }

    public App get(UUID appId) {
        return repo.findById(appId).orElseThrow(BusinessException::notFound);
    }
}
