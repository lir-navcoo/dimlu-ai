package dev.dimlu.core.storage.api;
// SECURITY-WAIVER E08: 内部健康/能力端点仅容器网络可达（Nginx 不暴露 /internal/**，P1 §4.2 前提不变）；
// jwt 模式下不要求认证（P2-SPEC-JWT §4.3），requestId 照常注入、无租户上下文。

import java.util.Map;
import java.util.UUID;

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
        // tenantContext 诊断字段：env 模式恒为 env 注入 UUID（P1 逐字节不变）；jwt 模式无租户上下文，报 none
        UUID tenantId = TenantContext.tenantIdOrNull();
        return ApiResponse.ok(Map.of("status", "UP",
                "tenantContext", tenantId == null ? "none" : tenantId.toString(),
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
