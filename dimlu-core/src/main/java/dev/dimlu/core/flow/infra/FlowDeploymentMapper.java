package dev.dimlu.core.flow.infra;

import java.util.UUID;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import org.apache.ibatis.annotations.Param;

/** flow_deployments 行操作（§5.2）：台账只增不改；幂等键 uq_flow_dep 查重。 */
public interface FlowDeploymentMapper extends BaseMapper<FlowDeploymentDo> {

    FlowDeploymentDo selectScoped(@Param("tenantId") UUID tenantId, @Param("appId") UUID appId,
                                  @Param("releaseId") UUID releaseId, @Param("flowId") String flowId);

    java.util.List<FlowDeploymentDo> listByRelease(@Param("tenantId") UUID tenantId,
                                                   @Param("appId") UUID appId,
                                                   @Param("releaseId") UUID releaseId);
}
