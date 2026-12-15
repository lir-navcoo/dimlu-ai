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
    /** C3 部署链钩子（P4-SPEC-ORCHESTRATION §5.2）：切换事务内部署/取消旧 timer；测试用 NO_OP。 */
    private final FlowActivationHook activationHook;

    /** C3 激活钩子接口（pointer → flow 部署器的窄依赖，避免应用服务互引）。 */
    public interface FlowActivationHook {
        void onPointerSwitch(UUID appId, UUID oldReleaseId, UUID newReleaseId);
    }

    private static final FlowActivationHook NO_OP_HOOK = (appId, oldReleaseId, newReleaseId) -> { };

    /** 测试兼容构造：不接写审计、不接 C3 部署钩子。 */
    public PointerService(PointerRepository pointers, ReleaseRepository releases,
                          AppRepository apps, ObjectStorePort store) {
        this(pointers, releases, apps, store, WriteAuditRecorder.NO_OP, NO_OP_HOOK);
    }

    /** 既有测试兼容构造（P4 写审计已接入、C3 钩子 NO_OP）。 */
    public PointerService(PointerRepository pointers, ReleaseRepository releases,
                          AppRepository apps, ObjectStorePort store,
                          WriteAuditRecorder writeAuditRecorder) {
        this(pointers, releases, apps, store, writeAuditRecorder, NO_OP_HOOK);
    }

    /** 全参私有装配（测试可直调带自定义钩子）。 */
    public PointerService(PointerRepository pointers, ReleaseRepository releases,
                          AppRepository apps, ObjectStorePort store,
                          WriteAuditRecorder writeAuditRecorder, FlowActivationHook activationHook) {
        this.pointers = pointers;
        this.releases = releases;
        this.apps = apps;
        this.store = store;
        this.writeAuditRecorder = writeAuditRecorder;
        this.activationHook = activationHook == null ? NO_OP_HOOK : activationHook;
    }

    /** Spring 装配构造（P4 写审计接入；C3 钩子按注入装配，未注入则 NO_OP）。 */
    @org.springframework.beans.factory.annotation.Autowired
    public PointerService(PointerRepository pointers, ReleaseRepository releases,
                          AppRepository apps, ObjectStorePort store,
                          WriteAuditRecorder writeAuditRecorder,
                          org.springframework.beans.factory.ObjectProvider<FlowActivationHook> activationHook) {
        this(pointers, releases, apps, store, writeAuditRecorder, activationHook.getIfAvailable());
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
        UUID previousReleaseId = current.map(DeploymentPointer::releaseId).orElse(null);
        // 同 target 短路 200，version 不递增（AC-14）——同 release 不重部署（部署幂等，§5.2）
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
            // C3 部署链：同事务部署新 release 流程（首激活无旧 timer 可取消）
            activationHook.onPointerSwitch(appId, null, releaseId);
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
        // C3 部署链：同事务部署新 release 流程 + 取消旧 release timer job（裁定 A，§5.2）
        activationHook.onPointerSwitch(appId, previousReleaseId, releaseId);
        writeAuditRecorder.recordSuccess("pointer", appId, 200);
        DeploymentPointer updated = pointers.findByApp(appId).orElseThrow(BusinessException::notFound);
        return new SwitchResult(updated.releaseId(), release.releaseNo(), updated.version(), updated.activatedAt());
    }
}
