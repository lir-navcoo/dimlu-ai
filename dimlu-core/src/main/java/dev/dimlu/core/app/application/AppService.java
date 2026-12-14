package dev.dimlu.core.app.application;
// SECURITY-WAIVER E29: 登录路径 rate-limiter 类门禁由账号锁定替代（AC-JWT-04：连续 5 次失败锁 15min，users.failed_attempts）；IP 维度限流显式不做（P2-SPEC-JWT §13，解除条件：公网暴露或开放注册回签）。命中词为错误信封的 code 字段，非敏感路由。

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.dimlu.core.app.domain.App;
import dev.dimlu.core.app.domain.AppListItem;
import dev.dimlu.core.app.domain.ReservedAppKey;
import dev.dimlu.core.app.port.AppRepository;
import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.api.PageResult;
import dev.dimlu.core.common.audit.WriteAuditRecorder;
import dev.dimlu.core.pointer.port.PointerRepository;

/** 应用元数据用例（AC-01；P2 目录列表/改名/删除，P2-SPEC §3.2 #12-14）。 */
@Service
public class AppService {

    private final AppRepository repo;
    private final PointerRepository pointers;
    private final WriteAuditRecorder writeAuditRecorder;

    /** 测试兼容构造：不接写审计（key 态审计由 Spring 装配构造承担）。 */
    public AppService(AppRepository repo, PointerRepository pointers) {
        this(repo, pointers, WriteAuditRecorder.NO_OP);
    }

    /** Spring 装配构造（P4 写审计接入，P4-SPEC §3.3）。 */
    @org.springframework.beans.factory.annotation.Autowired
    public AppService(AppRepository repo, PointerRepository pointers, WriteAuditRecorder writeAuditRecorder) {
        this.repo = repo;
        this.pointers = pointers;
        this.writeAuditRecorder = writeAuditRecorder;
    }

    /**
     * 创建应用。不加 @Transactional：单条 INSERT 自身原子；需要在其后 re-读权威状态，
     * 事务内捕获后任何后续 SQL 都会撞上 PG aborted transaction。
     *
     * F-3a（QA P2-D）：真并发双设备同 appKey 时预检查防不住（§5.4 自愈承诺）——
     * 撞 uq_app_tenant_key 抛 DuplicateKeyException（Spring 仅对唯一约束 23505 转译，其他
     * PSQLException 走 DataIntegrityViolationException/其他类型，不会误吞）→ 400 duplicate，
     * 编排器回 S1 命中分支采用既有身份（P2-SPEC §5.2 S1）。
     */
    public App create(String appKey, String title) {
        if (!ReservedAppKey.isValid(appKey) || title == null || title.isBlank()) {
            throw BusinessException.badRequest(List.of(Map.of(
                    "path", "/appKey", "code", "invalid", "message", "invalid or reserved appKey")));
        }
        if (repo.findByAppKey(appKey).isPresent()) {
            throw BusinessException.badRequest(List.of(Map.of(
                    "path", "/appKey", "code", "duplicate", "message", "appKey already exists")));
        }
        App app = new App(UUID.randomUUID(), null, appKey, title, "active", 0L, 0L, 1L);
        try {
            App inserted = repo.insert(app);
            // 写审计（key 态才落，用户态 no-op）：单条 INSERT 自身原子，审计紧随其后（P4-SPEC §3.3）
            writeAuditRecorder.recordSuccess("app", inserted.id(), 201);
            return inserted;
        } catch (org.springframework.dao.DuplicateKeyException dupe) {
            // 并发败者：与预检查命中同一契约语义，前端按 400 duplicate 自愈采用
            throw duplicateAppKey();
        }
    }

    private static BusinessException duplicateAppKey() {
        return BusinessException.badRequest(List.of(Map.of(
                "path", "/appKey", "code", "duplicate", "message", "appKey already exists")));
    }

    public App get(UUID appId) {
        return repo.findById(appId).orElseThrow(BusinessException::notFound);
    }

    /** 目录列表（#12）。越界分页在 Controller 入口已 400；这里只做查询。 */
    public PageResult<AppListItem> list(String appKey, long page, int limit) {
        return repo.list(appKey, page, limit);
    }

    /** 目录改名（#13）：只进 title；CAS 失败 409 + currentVersion；title 空白 422（AC-P2-05/06）。 */
    @Transactional
    public App rename(UUID appId, String title, long expectedVersion) {
        if (title == null || title.isBlank()) {
            throw BusinessException.validation(List.of(Map.of(
                    "path", "/title", "code", "invalid", "message", "title must not be blank")));
        }
        App current = repo.findById(appId).orElseThrow(BusinessException::notFound);
        if (!repo.casRename(appId, expectedVersion, title)) {
            throw BusinessException.conflict(Map.of("currentVersion", current.version()));
        }
        // 写审计与本事务原子（key 态才落；@Transactional 内 insert 参与同一 PG 事务，E04/AC-OA-11）
        writeAuditRecorder.recordSuccess("app", appId, 200);
        return repo.findById(appId).orElseThrow(BusinessException::notFound);
    }

    /**
     * 目录删除（#14，AC-P2-09）：app 与 deployment_pointer 软删同事务（E04：>=2 写同事务）；
     * draft/revision/release 行与 bundle 不删（历史不可变）。重复删除：findById 已过滤软删行
     * -> 404，不产生二次副作用（AC-P2-10）。删除最后一个应用服务端放行（UI 约束，P2-SPEC §12 #2）。
     */
    @Transactional
    public void delete(UUID appId) {
        repo.findById(appId).orElseThrow(BusinessException::notFound);
        repo.softDelete(appId);
        pointers.softDeleteByApp(appId);
    }
}
