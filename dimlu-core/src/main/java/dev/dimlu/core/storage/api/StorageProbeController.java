package dev.dimlu.core.storage.api;
// SECURITY-WAIVER E08: 内部健康/能力端点仅容器网络可达；P1 无 token，tenant guard 从 env 注入。

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import dev.dimlu.core.common.api.ApiResponse;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.storage.application.StorageProbeService;
import dev.dimlu.core.storage.domain.CapabilitySnapshot;

/** §4.2 I1/I2：/internal/health、/internal/storage/capabilities（仅容器网络可达）。 */
@RestController
public class StorageProbeController {

    private final StorageProbeService service;

    public StorageProbeController(StorageProbeService service) {
        this.service = service;
    }

    @GetMapping("/internal/health")
    public ApiResponse<Object> health() {
        CapabilitySnapshot snap = service.capabilities();
        if (!snap.healthy()) {
            throw dev.dimlu.core.common.api.BusinessException.storageUnsupported(snap.unsupportedRequired());
        }
        return ApiResponse.ok(Map.of("status", "UP", "tenantContext", TenantContext.tenantId().toString(),
                "rustfsProbe", snap.healthy()));
    }

    @GetMapping("/internal/storage/capabilities")
    public ApiResponse<Object> capabilities() {
        CapabilitySnapshot snap = service.capabilities();
        if (!snap.healthy()) {
            throw dev.dimlu.core.common.api.BusinessException.storageUnsupported(snap.unsupportedRequired());
        }
        return ApiResponse.ok(snap.capabilities());
    }
}
