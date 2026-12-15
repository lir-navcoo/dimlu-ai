package dev.dimlu.core.flow.infra;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Repository;

import dev.dimlu.core.flow.domain.FlowWebhook;
import dev.dimlu.core.flow.port.FlowWebhookRepository;

/** flow_webhooks 端口实现（§8.2）：归属条件显式携带 tenantId（E09），双保险同形。 */
@Repository
public class FlowWebhookRepositoryImpl implements FlowWebhookRepository {

    private final FlowWebhookMapper mapper;

    public FlowWebhookRepositoryImpl(FlowWebhookMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public FlowWebhook insert(FlowWebhook hook) {
        FlowWebhookDo d = new FlowWebhookDo();
        d.setId(hook.id());
        d.setTenantId(hook.tenantId());
        d.setAppId(hook.appId());
        d.setFlowId(hook.flowId());
        d.setName(hook.name());
        d.setSecretHash(hook.secretHash());
        d.setEnabled(hook.enabled());
        d.setCreatedBy(hook.createdBy());
        d.setCreatedAt(hook.createdAt());
        d.setUpdatedAt(hook.updatedAt());
        d.setLastRotatedAt(hook.lastRotatedAt());
        mapper.insert(d);
        return hook;
    }

    @Override
    public Optional<FlowWebhook> findById(UUID tenantId, UUID appId, UUID id) {
        return Optional.ofNullable(mapper.selectByIdScoped(tenantId, appId, id))
                .map(FlowWebhookRepositoryImpl::toDomain);
    }

    @Override
    public Optional<FlowWebhook> findByIdForIngress(UUID appId, UUID id) {
        return Optional.ofNullable(mapper.selectByIdForIngress(appId, id))
                .map(FlowWebhookRepositoryImpl::toDomain);
    }

    @Override
    public List<FlowWebhook> listByApp(UUID tenantId, UUID appId, long limit, long offset) {
        return mapper.listByApp(tenantId, appId, limit, offset).stream()
                .map(FlowWebhookRepositoryImpl::toDomain).toList();
    }

    @Override
    public long countByApp(UUID tenantId, UUID appId) {
        return mapper.countByApp(tenantId, appId);
    }

    @Override
    public boolean updateSecret(UUID tenantId, UUID appId, UUID id, String newSecretHash) {
        return mapper.updateSecret(tenantId, appId, id, newSecretHash, Instant.now()) == 1;
    }

    @Override
    public boolean softDelete(UUID tenantId, UUID appId, UUID id) {
        return mapper.softDelete(tenantId, appId, id) == 1;
    }

    private static FlowWebhook toDomain(FlowWebhookDo d) {
        return new FlowWebhook(d.getId(), d.getTenantId(), d.getAppId(), d.getFlowId(), d.getName(),
                d.getSecretHash(), Boolean.TRUE.equals(d.getEnabled()), d.getCreatedBy(),
                d.getCreatedAt(), d.getUpdatedAt(), d.getLastRotatedAt(), d.getDeletedAt());
    }
}
