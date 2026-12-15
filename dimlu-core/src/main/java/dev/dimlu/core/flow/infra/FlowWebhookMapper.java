package dev.dimlu.core.flow.infra;

import java.util.UUID;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import org.apache.ibatis.annotations.Param;

/** flow_webhooks 行操作（§8.2）：归属条件显式携带 tenant_id+app_id（无会话入站面同规则）。 */
public interface FlowWebhookMapper extends BaseMapper<FlowWebhookDo> {

    FlowWebhookDo selectByIdScoped(@Param("tenantId") UUID tenantId, @Param("appId") UUID appId,
                                   @Param("id") UUID id);

    FlowWebhookDo selectByIdForIngress(@Param("appId") UUID appId, @Param("id") UUID id);

    long countByApp(@Param("tenantId") UUID tenantId, @Param("appId") UUID appId);

    java.util.List<FlowWebhookDo> listByApp(@Param("tenantId") UUID tenantId, @Param("appId") UUID appId,
                                            @Param("limit") long limit, @Param("offset") long offset);

    int updateSecret(@Param("tenantId") UUID tenantId, @Param("appId") UUID appId,
                     @Param("id") UUID id, @Param("secretHash") String secretHash,
                     @Param("rotatedAt") java.time.Instant rotatedAt);

    int softDelete(@Param("tenantId") UUID tenantId, @Param("appId") UUID appId, @Param("id") UUID id);
}
