package dev.dimlu.core.draft.infra;

import java.time.Instant;
import java.util.UUID;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import dev.dimlu.core.common.config.JsonbStringTypeHandler;
import dev.dimlu.core.common.config.typehandler.UuidTypeHandler;

/** draft 表数据对象（§3.4）。 */
@TableName("draft")
public class DraftDo {

    @TableId(type = IdType.INPUT)
    private UUID id;
    @TableField(typeHandler = UuidTypeHandler.class, value = "tenant_id", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private UUID tenantId;
    @TableField(value = "app_id", typeHandler = UuidTypeHandler.class)
    private UUID appId;
    @TableField(value = "user_id", typeHandler = UuidTypeHandler.class)
    private UUID userId;
    private long version;
    @TableField(value = "document", typeHandler = JsonbStringTypeHandler.class)
    private String document;
    @TableField("document_hash")
    private String documentHash;
    @TableField("schema_version")
    private String schemaVersion;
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
    public UUID getUserId() { return userId; }
    public void setUserId(UUID userId) { this.userId = userId; }
    public long getVersion() { return version; }
    public void setVersion(long version) { this.version = version; }
    public String getDocument() { return document; }
    public void setDocument(String document) { this.document = document; }
    public String getDocumentHash() { return documentHash; }
    public void setDocumentHash(String documentHash) { this.documentHash = documentHash; }
    public String getSchemaVersion() { return schemaVersion; }
    public void setSchemaVersion(String schemaVersion) { this.schemaVersion = schemaVersion; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public Instant getDeletedAt() { return deletedAt; }
    public void setDeletedAt(Instant deletedAt) { this.deletedAt = deletedAt; }
}
