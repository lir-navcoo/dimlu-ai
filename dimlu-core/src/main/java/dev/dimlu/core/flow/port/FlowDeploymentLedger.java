package dev.dimlu.core.flow.port;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import dev.dimlu.core.flow.domain.FlowDeploymentRecord;

/** flow_deployments 台账端口（§5.2）：releaseKey→deploymentId 映射；同 release 重激活幂等键。 */
public interface FlowDeploymentLedger {

    FlowDeploymentRecord insert(FlowDeploymentRecord record);

    /** 幂等判定（uq_flow_dep）：同 (tenant, app, release, flow) 已有记录则不重复部署。 */
    Optional<FlowDeploymentRecord> find(UUID tenantId, UUID appId, UUID releaseId, String flowId);

    /** 旧 release 的部署记录（发布切换：旧 timer 取消的 definitionId 来源）。 */
    List<FlowDeploymentRecord> listByRelease(UUID tenantId, UUID appId, UUID releaseId);
}
