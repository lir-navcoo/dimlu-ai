package dev.dimlu.core.apikey.infra;

import java.time.Instant;
import java.util.UUID;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import dev.dimlu.core.common.config.typehandler.UuidTypeHandler;

/** api_keys 表数据对象（P4-SPEC §3.1）：key_hash = sha256(明文)，明文永不落库（§5.3 坑 3）。 */
@TableName("api_keys")
public class ApiKeyDo {

    @TableId(type = IdType.INPUT)
    private UUID id;
    @TableField(value = "tenant_id", typeHandler = UuidTypeHandler.class)
    private UUID tenantId;
    @TableField("name")
    private String name;
    @TableField("key_hash")
    private String keyHash;
    @TableField("key_prefix")
    private String keyPrefix;
    @TableField(value = "created_by", typeHandler = UuidTypeHandler.class)
    private UUID createdBy;
    @TableField("created_at")
    private Instant createdAt;
    @TableField("last_used_at")
    private Instant lastUsedAt;
    @TableField("revoked_at")
    private Instant revokedAt;
    @TableField("version")
    private Long version;

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public UUID getTenantId() { return tenantId; }
    public void setTenantId(UUID tenantId) { this.tenantId = tenantId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getKeyHash() { return keyHash; }
    public void setKeyHash(String keyHash) { this.keyHash = keyHash; }
    public String getKeyPrefix() { return keyPrefix; }
    public void setKeyPrefix(String keyPrefix) { this.keyPrefix = keyPrefix; }
    public UUID getCreatedBy() { return createdBy; }
    public void setCreatedBy(UUID createdBy) { this.createdBy = createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getLastUsedAt() { return lastUsedAt; }
    public void setLastUsedAt(Instant lastUsedAt) { this.lastUsedAt = lastUsedAt; }
    public Instant getRevokedAt() { return revokedAt; }
    public void setRevokedAt(Instant revokedAt) { this.revokedAt = revokedAt; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
}
