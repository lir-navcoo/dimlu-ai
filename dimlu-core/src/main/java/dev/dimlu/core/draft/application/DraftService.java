package dev.dimlu.core.draft.application;
// SECURITY-WAIVER E29: 登录路径 rate-limiter 类门禁由账号锁定替代（AC-JWT-04：连续 5 次失败锁 15min，users.failed_attempts）；IP 维度限流显式不做（P2-SPEC-JWT §13，解除条件：公网暴露或开放注册回签）。命中词为错误信封的 code 字段，非敏感路由。

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;

import dev.dimlu.core.app.application.AppService;
import dev.dimlu.core.common.api.ETag;
import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.audit.WriteAuditRecorder;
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
    private final WriteAuditRecorder writeAuditRecorder;

    /** 测试兼容构造：不接写审计。 */
    public DraftService(DraftRepository repo, AppService appService, StructuralValidator validator) {
        this(repo, appService, validator, WriteAuditRecorder.NO_OP);
    }

    /** Spring 装配构造（P4 写审计接入，P4-SPEC §3.3）。 */
    @org.springframework.beans.factory.annotation.Autowired
    public DraftService(DraftRepository repo, AppService appService, StructuralValidator validator,
                        WriteAuditRecorder writeAuditRecorder) {
        this.repo = repo;
        this.appService = appService;
        this.validator = validator;
        this.writeAuditRecorder = writeAuditRecorder;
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

        Optional<Draft> existing = repo.findByApp(appId);
        if (existing.isEmpty()) {
            // 首次写入：无锁；允许 expectedVersion=1（前端约定 v1）。
            // user_id 语义 = created_by（P4-SPEC-RBAC §3.5）：仅记录创建者，不参与键控
            //（P4-B5 共编解耦：一 app 一共享草稿，后续保存者可不同）。
            repo.insert(new Draft(UUID.randomUUID(), appId, TenantContext.userId(), 1L,
                    documentJson, hash, StructuralValidator.SCHEMA_VERSION, null));
            writeAuditRecorder.recordSuccess("draft", appId, 200);
            return new SaveResult(1L, hash);
        }
        Draft current = existing.get();
        if (current.version() != expectedVersion) {
            throw BusinessException.conflict(Map.of("currentVersion", current.version()));
        }
        if (!repo.casUpdate(appId, expectedVersion, documentJson, hash)) {
            Draft fresh = repo.findByApp(appId).orElseThrow(BusinessException::notFound);
            throw BusinessException.conflict(Map.of("currentVersion", fresh.version()));
        }
        writeAuditRecorder.recordSuccess("draft", appId, 200);
        return new SaveResult(expectedVersion + 1, hash);
    }

    /**
     * P2-3：真并发双设备首次 PUT 同一 app 撞 uq_draft_app 后的 409 出口（与 CAS 版本冲突同形）。
     * 在 @Transactional 边界之外调用：此刻读到的 draft 即并发胜者落库的权威状态；
     * 返回与 save() CAS 分支一致的 currentVersion 载荷，绝不自动覆盖。
     */
    public BusinessException concurrentCreateConflict(UUID appId) {
        Draft winner = get(appId); // 仍不可见则 404，不伪造版本
        return BusinessException.conflict(Map.of("currentVersion", winner.version()));
    }

    /** 读取草稿（app 键控共享草稿，任一角色可读——draft:read 三值 Y，§8.1）；无草稿返回 404（AC-05）。 */
    public Draft get(UUID appId) {
        appService.get(appId);
        return repo.findByApp(appId).orElseThrow(BusinessException::notFound);
    }
}
