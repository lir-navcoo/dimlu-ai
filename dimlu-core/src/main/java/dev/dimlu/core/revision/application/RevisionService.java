package dev.dimlu.core.revision.application;
// SECURITY-WAIVER E29: 登录路径 rate-limiter 类门禁由账号锁定替代（AC-JWT-04：连续 5 次失败锁 15min，users.failed_attempts）；IP 维度限流显式不做（P2-SPEC-JWT §13，解除条件：公网暴露或开放注册回签）。命中词为错误信封的 code 字段，非敏感路由。

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.app.port.AppRepository;
import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.audit.WriteAuditRecorder;
import dev.dimlu.core.draft.domain.Draft;
import dev.dimlu.core.draft.port.DraftRepository;
import dev.dimlu.core.release.port.CompileGateContract;
import dev.dimlu.core.release.port.CompileGatePort;
import dev.dimlu.core.revision.domain.Revision;
import dev.dimlu.core.revision.port.RevisionRepository;

/**
 * 冻结草稿为不可变 Revision（AC-06/07；P3 AC-07 gate_result 扩展）。
 * 只注入 DraftRepository / AppRepository / CompileGatePort，跨上下文走 port（§2.1）。
 * gate_result 由 CompileResult.compilerVersion 推导（CompileGateContract，契约 C5）：
 * node-0.1.0 -> deep-pass，structural-0.1.0 -> structural-pass；白名单按 compilerVersion 校验
 * 而非按本机模式（§9.5，跨模式不产生孤儿数据）。
 */
@Service
public class RevisionService {

    private static final Set<String> COMPILER_WHITELIST = CompileGateContract.ALLOWED_COMPILER_VERSIONS;

    private final RevisionRepository revisions;
    private final DraftRepository drafts;
    private final AppRepository apps;
    private final CompileGatePort compileGate;
    private final WriteAuditRecorder writeAuditRecorder;

    /** 测试兼容构造：不接写审计。 */
    public RevisionService(RevisionRepository revisions, DraftRepository drafts,
                           AppRepository apps, CompileGatePort compileGate) {
        this(revisions, drafts, apps, compileGate, WriteAuditRecorder.NO_OP);
    }

    /** Spring 装配构造（P4 写审计接入，P4-SPEC §3.3）。 */
    @org.springframework.beans.factory.annotation.Autowired
    public RevisionService(RevisionRepository revisions, DraftRepository drafts,
                           AppRepository apps, CompileGatePort compileGate,
                           WriteAuditRecorder writeAuditRecorder) {
        this.revisions = revisions;
        this.drafts = drafts;
        this.apps = apps;
        this.compileGate = compileGate;
        this.writeAuditRecorder = writeAuditRecorder;
    }

    public record CreateResult(UUID revisionId, long revisionNo, String schemaHash, String gateResult) {}

    @Transactional
    public CreateResult create(UUID appId, long draftVersion) {
        if (apps.findById(appId).isEmpty()) throw BusinessException.notFound();

        // P4-B5 共编解耦（P4-SPEC-RBAC §8.1）：共享草稿 app 键控，revision 冻结不再依赖 owner
        Draft draft = drafts.findByApp(appId).orElseThrow(BusinessException::notFound);

        // 内容幂等：相同 (app, draft, version) 返回同一条（AC-07）
        Optional<Revision> existing = revisions.findByAppDraftVersion(appId, draft.id(), draftVersion);
        if (existing.isPresent()) {
            Revision r = existing.get();
            writeAuditRecorder.recordSuccess("revision", r.id(), 200);
            return new CreateResult(r.id(), r.revisionNo(), r.schemaHash(), r.gateResult());
        }
        if (draft.version() != draftVersion) {
            throw BusinessException.conflict(Map.of("currentVersion", draft.version()));
        }

        JsonNode document;
        try {
            document = new ObjectMapper().readTree(draft.documentJson());
        } catch (Exception e) {
            throw new IllegalStateException("parse draft document failed", e);
        }
        CompileGatePort.CompileResult compiled = compileGate.compile(document);
        if (!COMPILER_WHITELIST.contains(compiled.compilerVersion())) {
            throw BusinessException.badRequest(Map.of("issues", java.util.List.of(Map.of(
                    "path", "/compilerVersion", "code", "unsupported", "message", "compiler version not allowed"))));
        }
        String gateResult = CompileGateContract.gateResultFor(compiled.compilerVersion());

        // 同事务：行锁分配 revision_no + INSERT revision（§5.3）
        long revisionNo = apps.nextRevisionNo(appId);
        Revision revision = new Revision(UUID.randomUUID(), appId, revisionNo, draft.id(), draftVersion,
                draft.documentJson(), compiled.schemaHash(), compiled.compilerVersion(), gateResult,
                compiled.diagnosticsJson(), Instant.now());
        revisions.insert(revision);
        // 写审计与业务写同事务（@Transactional 内 insert 参与同一 PG 事务，AC-OA-11/E04）
        writeAuditRecorder.recordSuccess("revision", revision.id(), 200);
        return new CreateResult(revision.id(), revisionNo, revision.schemaHash(), revision.gateResult());
    }
}
