package dev.dimlu.core.flow.port;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import dev.dimlu.core.flow.domain.FlowWebhook;

/** flow_webhooks 端口（§8.2）：全查询显式携带 tenantId+appId（第二隔离维度，E09/E17）。 */
public interface FlowWebhookRepository {

    FlowWebhook insert(FlowWebhook hook);

    Optional<FlowWebhook> findById(UUID tenantId, UUID appId, UUID id);

    /** 入站解析（#34）：无会话路径——tenantId 由 URL appId 反查得出，显式携带。 */
    Optional<FlowWebhook> findByIdForIngress(UUID appId, UUID id);

    /** 分页列表（#31）：deleted_at IS NULL，created_at DESC。 */
    List<FlowWebhook> listByApp(UUID tenantId, UUID appId, long limit, long offset);

    long countByApp(UUID tenantId, UUID appId);

    /** 轮换：CAS 更新 secret_hash 与 last_rotated_at；未命中（含已删）false。 */
    boolean updateSecret(UUID tenantId, UUID appId, UUID id, String newSecretHash);

    /** 软删（#33）：deleted_at；未命中 false（重复删除 404）。 */
    boolean softDelete(UUID tenantId, UUID appId, UUID id);
}
