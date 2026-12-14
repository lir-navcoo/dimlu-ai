package dev.dimlu.core.pointer.application;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.dimlu.core.app.port.AppRepository;
import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.audit.WriteAuditRecorder;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.pointer.domain.DeploymentPointer;
import dev.dimlu.core.pointer.port.PointerRepository;
import dev.dimlu.core.release.port.ObjectStorePort;
import dev.dimlu.core.release.port.ReleaseRepository;

/** 部署指针：乐观锁切换 / 回退（AC-12/13/14）。 */
@Service
public class PointerService {

    private final PointerRepository pointers;
    private final ReleaseRepository releases;
    private final AppRepository apps;
    private final ObjectStorePort store;
    private final WriteAuditRecorder writeAuditRecorder;

    /** 测试兼容构造：不接写审计。 */
    public PointerService(PointerRepository pointers, ReleaseRepository releases,
                          AppRepository apps, ObjectStorePort store) {
        this(pointers, releases, apps, store, WriteAuditRecorder.NO_OP);
    }

    /** Spring 装配构造（P4 写审计接入，P4-SPEC §3.3）。 */
    @org.springframework.beans.factory.annotation.Autowired
    public PointerService(PointerRepository pointers, ReleaseRepository releases,
                          AppRepository apps, ObjectStorePort store,
                          WriteAuditRecorder writeAuditRecorder) {
        this.pointers = pointers;
        this.releases = releases;
        this.apps = apps;
        this.store = store;
        this.writeAuditRecorder = writeAuditRecorder;
    }

    public record SwitchResult(UUID releaseId, long releaseNo, long version, Instant activatedAt) {}

    public DeploymentPointer get(UUID appId) {
        return pointers.findByApp(appId).orElseThrow(BusinessException::notFound);
    }

    /** 供 GET pointer 返回 releaseNo（§4.2 #9）。 */
    public long releaseNoOf(DeploymentPointer pointer) {
        return releases.findById(pointer.releaseId())
                .map(r -> r.releaseNo()).orElse(0L);
    }

    @Transactional
    public SwitchResult switchTo(UUID appId, UUID releaseId, long expectedVersion) {
        if (apps.findById(appId).isEmpty()) throw BusinessException.notFound();
        var release = releases.findById(releaseId).orElseThrow(BusinessException::notFound);
        if (!release.appId().equals(appId)) throw BusinessException.notFound();

        String objectKey = "bundles/" + TenantContext.tenantId() + "/" + release.bundleKey() + ".json";
        if (!store.exists(objectKey)) {
            throw BusinessException.storageUnsupported(java.util.List.of("HeadObject:" + release.bundleKey()));
        }

        Optional<DeploymentPointer> current = pointers.findByApp(appId);
        // 同 target 短路 200，version 不递增（AC-14）
        if (current.isPresent() && current.get().releaseId().equals(releaseId)) {
            writeAuditRecorder.recordSuccess("pointer", appId, 200);
            return new SwitchResult(current.get().releaseId(), release.releaseNo(),
                    current.get().version(), current.get().activatedAt());
        }
        if (current.isEmpty()) {
            // 首次激活：version=1
            DeploymentPointer p = new DeploymentPointer(UUID.randomUUID(), appId, releaseId, 1L,
                    Instant.now(), TenantContext.userId());
            pointers.insert(p);
            // 写审计与业务写同事务（@Transactional 内 insert 参与同一 PG 事务，AC-OA-11/E04）
            writeAuditRecorder.recordSuccess("pointer", appId, 200);
            return new SwitchResult(releaseId, release.releaseNo(), 1L, p.activatedAt());
        }
        if (current.get().version() != expectedVersion) {
            throw BusinessException.conflict(Map.of("currentVersion", current.get().version()));
        }
        if (!pointers.casSwitch(appId, releaseId, expectedVersion, TenantContext.userId())) {
            DeploymentPointer fresh = pointers.findByApp(appId).orElseThrow(BusinessException::notFound);
            throw BusinessException.conflict(Map.of("currentVersion", fresh.version()));
        }
        writeAuditRecorder.recordSuccess("pointer", appId, 200);
        DeploymentPointer updated = pointers.findByApp(appId).orElseThrow(BusinessException::notFound);
        return new SwitchResult(updated.releaseId(), release.releaseNo(), updated.version(), updated.activatedAt());
    }
}
