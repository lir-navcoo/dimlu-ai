package dev.dimlu.core.flow.infra;

import java.time.Instant;
import java.util.UUID;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import dev.dimlu.core.common.config.typehandler.UuidTypeHandler;

/** flow_webhooks 表数据对象（§8.2）：secret_hash 单向，明文永不落库（E07）。 */
@TableName("flow_webhooks")
public class FlowWebhookDo {

    @TableId(type = IdType.INPUT)
    private UUID id;
    // api_keys 先例：不在 TENANT_TABLES（#34 入站无上下文），插入显式携带（FieldStrategy.DEFAULT + 写入方赋值）
    @TableField(value = "tenant_id", typeHandler = UuidTypeHandler.class)
    private UUID tenantId;
    @TableField(value = "app_id", typeHandler = UuidTypeHandler.class)
    private UUID appId;
    @TableField("flow_id")
    private String flowId;
    private String name;
    @TableField("secret_hash")
    private String secretHash;
    private Boolean enabled;
    @TableField(value = "created_by", typeHandler = UuidTypeHandler.class)
    private UUID createdBy;
    @TableField("created_at")
    private Instant createdAt;
    @TableField("updated_at")
    private Instant updatedAt;
    @TableField("last_rotated_at")
    private Instant lastRotatedAt;
    @TableField("deleted_at")
    private Instant deletedAt;

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public UUID getTenantId() { return tenantId; }
    public void setTenantId(UUID tenantId) { this.tenantId = tenantId; }
    public UUID getAppId() { return appId; }
    public void setAppId(UUID appId) { this.appId = appId; }
    public String getFlowId() { return flowId; }
    public void setFlowId(String flowId) { this.flowId = flowId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getSecretHash() { return secretHash; }
    public void setSecretHash(String secretHash) { this.secretHash = secretHash; }
    public Boolean getEnabled() { return enabled; }
    public void setEnabled(Boolean enabled) { this.enabled = enabled; }
    public UUID getCreatedBy() { return createdBy; }
    public void setCreatedBy(UUID createdBy) { this.createdBy = createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public Instant getLastRotatedAt() { return lastRotatedAt; }
    public void setLastRotatedAt(Instant lastRotatedAt) { this.lastRotatedAt = lastRotatedAt; }
    public Instant getDeletedAt() { return deletedAt; }
    public void setDeletedAt(Instant deletedAt) { this.deletedAt = deletedAt; }
}
