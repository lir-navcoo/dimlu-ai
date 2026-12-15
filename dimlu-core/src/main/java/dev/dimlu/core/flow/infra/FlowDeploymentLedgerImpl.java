package dev.dimlu.core.flow.infra;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;

import dev.dimlu.core.flow.domain.FlowDeploymentRecord;
import dev.dimlu.core.flow.port.FlowDeploymentLedger;

/** flow_deployments 台账实现（§5.2）：同 (tenant,app,release,flow) 唯一键幂等。 */
@Repository
public class FlowDeploymentLedgerImpl implements FlowDeploymentLedger {

    private final FlowDeploymentMapper mapper;

    public FlowDeploymentLedgerImpl(FlowDeploymentMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public FlowDeploymentRecord insert(FlowDeploymentRecord record) {
        FlowDeploymentDo d = new FlowDeploymentDo();
        d.setId(record.id());
        d.setTenantId(record.tenantId());
        d.setAppId(record.appId());
        d.setReleaseId(record.releaseId());
        d.setFlowId(record.flowId());
        d.setDeploymentId(record.deploymentId());
        d.setDefinitionId(record.definitionId());
        d.setBpmnHash(record.bpmnHash());
        d.setCreatedAt(record.createdAt());
        try {
            mapper.insert(d);
        } catch (DuplicateKeyException already) {
            // 并发重激活：唯一键兜底幂等（§5.2 部署幂等）
            return find(record.tenantId(), record.appId(), record.releaseId(), record.flowId())
                    .orElse(record);
        }
        return record;
    }

    @Override
    public Optional<FlowDeploymentRecord> find(UUID tenantId, UUID appId, UUID releaseId, String flowId) {
        return Optional.ofNullable(mapper.selectScoped(tenantId, appId, releaseId, flowId))
                .map(FlowDeploymentLedgerImpl::toDomain);
    }

    @Override
    public List<FlowDeploymentRecord> listByRelease(UUID tenantId, UUID appId, UUID releaseId) {
        return mapper.listByRelease(tenantId, appId, releaseId).stream()
                .map(FlowDeploymentLedgerImpl::toDomain).toList();
    }

    private static FlowDeploymentRecord toDomain(FlowDeploymentDo d) {
        return new FlowDeploymentRecord(d.getId(), d.getTenantId(), d.getAppId(), d.getReleaseId(),
                d.getFlowId(), d.getDeploymentId(), d.getDefinitionId(), d.getBpmnHash(), d.getCreatedAt());
    }
}
