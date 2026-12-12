package dev.dimlu.core.revision.infra;

import java.time.Instant;
import java.util.UUID;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import dev.dimlu.core.common.config.JsonbStringTypeHandler;
import dev.dimlu.core.common.config.typehandler.UuidTypeHandler;

/** revision 表数据对象（§3.5）。 */
@TableName("revision")
public class RevisionDo {

    @TableId(type = IdType.INPUT)
    private UUID id;
    @TableField(typeHandler = UuidTypeHandler.class, value = "tenant_id", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private UUID tenantId;
    @TableField(value = "app_id", typeHandler = UuidTypeHandler.class)
    private UUID appId;
    @TableField("revision_no")
    private long revisionNo;
    @TableField(value = "draft_id", typeHandler = UuidTypeHandler.class)
    private UUID draftId;
    @TableField("draft_version")
    private long draftVersion;
    @TableField(value = "document", typeHandler = JsonbStringTypeHandler.class)
    private String document;
    @TableField("schema_hash")
    private String schemaHash;
    @TableField("compiler_version")
    private String compilerVersion;
    @TableField("gate_result")
    private String gateResult;
    @TableField(value = "diagnostics", typeHandler = JsonbStringTypeHandler.class)
    private String diagnostics;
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
    public long getRevisionNo() { return revisionNo; }
    public void setRevisionNo(long revisionNo) { this.revisionNo = revisionNo; }
    public UUID getDraftId() { return draftId; }
    public void setDraftId(UUID draftId) { this.draftId = draftId; }
    public long getDraftVersion() { return draftVersion; }
    public void setDraftVersion(long draftVersion) { this.draftVersion = draftVersion; }
    public String getDocument() { return document; }
    public void setDocument(String document) { this.document = document; }
    public String getSchemaHash() { return schemaHash; }
    public void setSchemaHash(String schemaHash) { this.schemaHash = schemaHash; }
    public String getCompilerVersion() { return compilerVersion; }
    public void setCompilerVersion(String compilerVersion) { this.compilerVersion = compilerVersion; }
    public String getGateResult() { return gateResult; }
    public void setGateResult(String gateResult) { this.gateResult = gateResult; }
    public String getDiagnostics() { return diagnostics; }
    public void setDiagnostics(String diagnostics) { this.diagnostics = diagnostics; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public Instant getDeletedAt() { return deletedAt; }
    public void setDeletedAt(Instant deletedAt) { this.deletedAt = deletedAt; }
}
