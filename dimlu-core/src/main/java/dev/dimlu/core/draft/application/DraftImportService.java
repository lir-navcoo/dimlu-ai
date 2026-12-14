package dev.dimlu.core.draft.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.app.application.AppService;
import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.audit.WriteAuditRecorder;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.common.json.CanonicalJson;
import dev.dimlu.core.common.json.StructuralValidator;
import dev.dimlu.core.draft.domain.Draft;
import dev.dimlu.core.draft.port.DraftRepository;
import dev.dimlu.core.release.domain.IdempotencyRecord;
import dev.dimlu.core.release.port.IdempotencyRepository;

/** localStorage 一次性导入（§8.1 / AC-20/21）：绝不自动覆盖。 */
@Service
public class DraftImportService {

    public static final String SCOPE = "draft.import";
    private static final String MAPPER = ObjectMapper.class.getName();

    private final DraftRepository drafts;
    private final IdempotencyRepository idem;
    private final AppService appService;
    private final StructuralValidator validator;
    private final WriteAuditRecorder writeAuditRecorder;

    /** 测试兼容构造：不接写审计。 */
    public DraftImportService(DraftRepository drafts, IdempotencyRepository idem, AppService appService,
                              StructuralValidator validator) {
        this(drafts, idem, appService, validator, WriteAuditRecorder.NO_OP);
    }

    /** Spring 装配构造（P4 写审计接入，P4-SPEC §3.3）。 */
    @org.springframework.beans.factory.annotation.Autowired
    public DraftImportService(DraftRepository drafts, IdempotencyRepository idem, AppService appService,
                              StructuralValidator validator, WriteAuditRecorder writeAuditRecorder) {
        this.drafts = drafts;
        this.idem = idem;
        this.appService = appService;
        this.validator = validator;
        this.writeAuditRecorder = writeAuditRecorder;
    }

    public record ImportResult(long version, String documentHash, String resolution) {}

    @Transactional
    public ImportResult importDraft(UUID appId, String idempotencyKey, JsonNode schema, String localHash) {
        appService.get(appId);

        // tombstone（幂等记录存在）-> 200 noop
        Optional<IdempotencyRecord> tombstone = idem.find(SCOPE, idempotencyKey);
        if (tombstone.isPresent()) {
            Draft d = drafts.findByOwner(appId, TenantContext.userId()).orElse(null);
            writeAuditRecorder.recordSuccess("draft", appId, 200);
            return new ImportResult(d == null ? 1 : d.version(),
                    d == null ? localHash : d.documentHash(), "noop");
        }

        List<StructuralValidator.Issue> issues = validator.validate(schema);
        if (!issues.isEmpty()) throw BusinessException.validation(issues);

        Optional<Draft> existing = drafts.findByOwner(appId, TenantContext.userId());
        if (existing.isPresent() && !existing.get().documentHash().equalsIgnoreCase(localHash)) {
            // 冲突：附双方 hash / 版本，服务端逐字节不变
            throw BusinessException.conflict(conflictPayload(
                    existing.get().version(), existing.get().documentHash(), localHash));
        }

        long version;
        String documentHash;
        if (existing.isEmpty()) {
            String json = writeJson(schema);
            documentHash = CanonicalJson.sha256(schema);
            Draft created = new Draft(UUID.randomUUID(), appId, TenantContext.userId(), 1L,
                    json, documentHash, StructuralValidator.SCHEMA_VERSION, Instant.now());
            drafts.insert(created);
            version = 1L;
        } else {
            version = existing.get().version();
            documentHash = existing.get().documentHash();
        }

        IdempotencyRecord record = new IdempotencyRecord(UUID.randomUUID(), SCOPE, idempotencyKey,
                CanonicalJson.sha256(schema), UUID.randomUUID(), "completed", Instant.now().plusSeconds(86400));
        idem.tryInsert(record);
        // 写审计与业务写同事务（@Transactional 内 insert 参与同一 PG 事务，AC-OA-11/E04）
        writeAuditRecorder.recordSuccess("draft", appId, 200);
        return new ImportResult(version, documentHash, existing.isEmpty() ? "created" : "noop");
    }

    /**
     * F-3b（QA P2-D）：真并发同 owner 首建撞 uq_draft_owner。调用时机在 @Transactional
     * 边界之外（事务已回滚），此刻读到的 draft 即并发胜者落库的权威状态——构造与既有
     * hash 冲突同形的 409 三选一载荷（P2-SPEC §5.2 S5），绝不自动覆盖。
     */
    public BusinessException concurrentCreateConflict(UUID appId, String localHash) {
        Draft winner = drafts.findByOwner(appId, TenantContext.userId())
                .orElseThrow(() -> new IllegalStateException(
                        "unique conflict reported but no draft visible: " + appId));
        return BusinessException.conflict(conflictPayload(
                winner.version(), winner.documentHash(), localHash));
    }

    /**
     * A-1（QA 复验 advisory，P3）：localHash 在 P1 契约非必填，Map.of 不容 null——
     * 缺省请求在并发冲突路径会 NPE→500。改判空构造：缺省时省略该键，不缺字段语义。
     */
    private static Map<String, Object> conflictPayload(long serverVersion, String serverHash, String localHash) {
        Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("serverVersion", serverVersion);
        data.put("serverHash", serverHash);
        if (localHash != null) {
            data.put("localHash", localHash);
        }
        return data;
    }

    private static String writeJson(JsonNode schema) {
        try {
            return new ObjectMapper().writeValueAsString(schema);
        } catch (Exception e) {
            throw new IllegalStateException("serialize schema failed", e);
        }
    }
}
