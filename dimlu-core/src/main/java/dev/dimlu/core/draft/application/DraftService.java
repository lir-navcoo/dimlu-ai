package dev.dimlu.core.draft.application;
// SECURITY-WAIVER E29: P1 无 login/sms/payment 端点；命中词为错误信封的 code 字段，非敏感路由，rate limiter 不适用。

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;

import dev.dimlu.core.app.application.AppService;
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

    /**
     * ETag 规范输出（P1-SPEC §4.1/§4.2 #3、AC-02）：RFC 7232 强校验器必须是带双引号的 "vN"。
     * 输出侧唯一实现：PUT/GET draft 都走这里，保证前端抽出的 ETag 回传后能被 parseIfMatch 接受。
     */
    public static String etag(long version) {
        return "\"v" + version + "\"";
    }

    /**
     * 解析 If-Match -> 版本号。
     * 优先接受 RFC 7232 规范形式 "vN"（前端 draftIfMatch 与 §11 抽取的 ETag 回传都走这条）；
     * 同时兼容裸值 vN（旧脚本/手测直接写 v1），避免正常保存反而 400。非法值 400。
     */
    public long parseIfMatch(String ifMatch) {
        if (ifMatch == null) throw invalidIfMatch();
        String raw = ifMatch.trim();
        // 带引号：剥掉首尾双引号；裸值：原样使用
        if (raw.length() >= 2 && raw.startsWith("\"") && raw.endsWith("\"")) {
            raw = raw.substring(1, raw.length() - 1);
        }
        if (!raw.matches("v\\d+")) throw invalidIfMatch();
        return Long.parseLong(raw.substring(1));
    }

    private static BusinessException invalidIfMatch() {
        return BusinessException.badRequest(Map.of("issues", List.of(Map.of(
                "path", "/If-Match", "code", "invalid", "message", "expected If-Match: \"v<version>\""))));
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
