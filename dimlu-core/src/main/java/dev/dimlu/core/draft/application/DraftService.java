package dev.dimlu.core.draft.application;
// SECURITY-WAIVER E29: P1 无 login/sms/payment 端点；命中词为错误信封的 code 字段，非敏感路由，rate limiter 不适用。

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;

import dev.dimlu.core.app.application.AppService;
import dev.dimlu.core.common.api.ETag;
import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.common.json.CanonicalJson;
import dev.dimlu.core.common.json.StructuralValidator;
import dev.dimlu.core.draft.domain.Draft;
import dev.dimlu.core.draft.port.DraftRepository;

/** 草稿保存/读取用例（AC-02/03/04/05）。 */
@Service
public class DraftService {

    private final DraftRepository repo;
    private final AppService appService;
    private final StructuralValidator validator;

    public DraftService(DraftRepository repo, AppService appService, StructuralValidator validator) {
        this.repo = repo;
        this.appService = appService;
        this.validator = validator;
    }

    public record SaveResult(long version, String documentHash) {}

    /** ETag 规范输出（AC-02）：唯一实现见 common.api.ETag，draft/app 两条端点共用。 */
    public static String etag(long version) {
        return ETag.format(version);
    }

    /**
     * 解析 If-Match -> 版本号（规范 "vN" + 裸值兼容，非法 400）。
     * 唯一实现见 common.api.ETag，draft/app 两条端点共用。
     */
    public long parseIfMatch(String ifMatch) {
        return ETag.parse(ifMatch);
    }

    /** 写入草稿：首次创建 v1；后续 CAS 递增。 */
    public SaveResult save(UUID appId, long expectedVersion, JsonNode schema) {
        appService.get(appId); // 404 if not found / not owned
        List<StructuralValidator.Issue> issues = validator.validate(schema);
        if (!issues.isEmpty()) throw BusinessException.validation(issues);

        String documentJson;
        try {
            documentJson = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(schema);
        } catch (Exception e) {
            throw new IllegalStateException("serialize schema failed", e);
        }
        String hash = CanonicalJson.sha256(schema);

        Optional<Draft> existing = repo.findByOwner(appId, TenantContext.userId());
        if (existing.isEmpty()) {
            // 首次写入：无锁；允许 expectedVersion=1（前端约定 v1）
            repo.insert(new Draft(UUID.randomUUID(), appId, TenantContext.userId(), 1L,
                    documentJson, hash, StructuralValidator.SCHEMA_VERSION, null));
            return new SaveResult(1L, hash);
        }
        Draft current = existing.get();
        if (current.version() != expectedVersion) {
            throw BusinessException.conflict(Map.of("currentVersion", current.version()));
        }
        if (!repo.casUpdate(appId, TenantContext.userId(), expectedVersion, documentJson, hash)) {
            Draft fresh = repo.findByOwner(appId, TenantContext.userId()).orElseThrow(BusinessException::notFound);
            throw BusinessException.conflict(Map.of("currentVersion", fresh.version()));
        }
        return new SaveResult(expectedVersion + 1, hash);
    }

    /** 读取草稿；无草稿返回 404（AC-05）。 */
    public Draft get(UUID appId) {
        appService.get(appId);
        return repo.findByOwner(appId, TenantContext.userId()).orElseThrow(BusinessException::notFound);
    }
}
