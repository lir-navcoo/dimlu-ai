package dev.dimlu.core.storage.application;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.springframework.stereotype.Service;

import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.config.DimluProperties;
import dev.dimlu.core.storage.domain.CapabilitySnapshot;
import dev.dimlu.core.storage.infra.S3CapabilityProbe;

/** 探测结果缓存；发布前检查必需操作仍可用（§7.2 / AC-18）。 */
@Service
public class StorageProbeService {

    private final S3CapabilityProbe probe;
    private final DimluProperties props;
    private final AtomicReference<CapabilitySnapshot> snapshot = new AtomicReference<>();

    public StorageProbeService(S3CapabilityProbe probe, DimluProperties props) {
        this.probe = probe;
        this.props = props;
    }

    public CapabilitySnapshot capabilities() {
        CapabilitySnapshot cached = snapshot.get();
        if (cached == null) {
            synchronized (this) {
                cached = snapshot.get();
                if (cached == null) {
                    cached = probe.probe();
                    snapshot.set(cached);
                }
            }
        }
        return cached;
    }

    /** 启动探测：必需操作失败即抛错退出（fail-fast）。 */
    public void probeAtStartup() {
        if (!props.getStorage().isProbeOnStartup()) return;
        CapabilitySnapshot snap = probe.probe();
        snapshot.set(snap);
        if (!snap.healthy()) {
            throw new IllegalStateException("RUSTFS_PROBE required operations unsupported: "
                    + snap.unsupportedRequired());
        }
    }

    /** 发布前检查 PutObject/HeadObject（§7.2）。 */
    public void assertWritable() {
        CapabilitySnapshot snap = capabilities();
        if (!snap.supported("PutObject") || !snap.supported("HeadObject")) {
            throw BusinessException.storageUnsupported(snap.unsupportedRequired());
        }
    }

    public Map<String, Boolean> capabilityMap() {
        return capabilities().capabilities();
    }
}
