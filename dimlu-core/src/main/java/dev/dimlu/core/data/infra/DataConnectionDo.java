package dev.dimlu.core.data.infra;

import java.time.Instant;
import java.util.UUID;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import dev.dimlu.core.common.config.typehandler.UuidTypeHandler;

/** data_connections 表数据对象（P4-SPEC-DATA §2.4 + C5 §15 双轨）：env 引用名或 v1 密文，不存明文凭据。 */
@TableName("data_connections")
public class DataConnectionDo {

    @TableId(type = IdType.INPUT)
    private UUID id;
    @TableField(value = "tenant_id", typeHandler = UuidTypeHandler.class,
            insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private UUID tenantId;
    @TableField(value = "app_id", typeHandler = UuidTypeHandler.class)
    private UUID appId;
    private String name;
    private String kind;
    private String endpoint;
    @TableField("credential_env")
    private String credentialEnv;
    @TableField("credential_cipher")
    private String credentialCipher;
    @TableField(value = "created_by", typeHandler = UuidTypeHandler.class)
    private UUID createdBy;
    @TableField("created_at")
    private Instant createdAt;
    @TableField("updated_at")
    private Instant updatedAt;
    @TableField("deleted_at")
    private Instant deletedAt;

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public UUID getTenantId() { return tenantId; }
    public void setTenantId(UUID tenantId) { this.tenantId = tenantId; }
    public UUID getAppId() { return appId; }
    public void setAppId(UUID appId) { this.appId = appId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getKind() { return kind; }
    public void setKind(String kind) { this.kind = kind; }
    public String getEndpoint() { return endpoint; }
    public void setEndpoint(String endpoint) { this.endpoint = endpoint; }
    public String getCredentialEnv() { return credentialEnv; }
    public void setCredentialEnv(String credentialEnv) { this.credentialEnv = credentialEnv; }
    public String getCredentialCipher() { return credentialCipher; }
    public void setCredentialCipher(String credentialCipher) { this.credentialCipher = credentialCipher; }
    public UUID getCreatedBy() { return createdBy; }
    public void setCreatedBy(UUID createdBy) { this.createdBy = createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public Instant getDeletedAt() { return deletedAt; }
    public void setDeletedAt(Instant deletedAt) { this.deletedAt = deletedAt; }
}
