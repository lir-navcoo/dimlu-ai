package dev.dimlu.core.release.infra;
// SECURITY-WAIVER E33: 幂等键冲突（同 key 不同 requestHash）由 ReleaseService/DraftImportService 返回 409 conflict；本文件为 DTO/DO/端口，不含请求处理。

import java.time.Instant;
import java.util.UUID;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import dev.dimlu.core.common.config.JsonbStringTypeHandler;
import dev.dimlu.core.common.config.typehandler.UuidTypeHandler;

/** release 表数据对象（§3.6）。 */
@TableName("release")
public class ReleaseDo {

    @TableId(type = IdType.INPUT)
    private UUID id;
    @TableField(typeHandler = UuidTypeHandler.class, value = "tenant_id", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private UUID tenantId;
    @TableField(value = "app_id", typeHandler = UuidTypeHandler.class)
    private UUID appId;
    @TableField("release_no")
    private long releaseNo;
    @TableField(value = "revision_id", typeHandler = UuidTypeHandler.class)
    private UUID revisionId;
    @TableField("bundle_key")
    private String bundleKey;
    @TableField("bundle_size")
    private long bundleSize;
    @TableField("ir_format")
    private String irFormat;
    @TableField("compiler_version")
    private String compilerVersion;
    @TableField("schema_hash")
    private String schemaHash;
    @TableField("diagnostics_digest")
    private String diagnosticsDigest;
    @TableField(value = "capabilities", typeHandler = JsonbStringTypeHandler.class)
    private String capabilities;
    private String signature;
    @TableField("key_id")
    private String keyId;
    @TableField("idempotency_key")
    private String idempotencyKey;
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
    public long getReleaseNo() { return releaseNo; }
    public void setReleaseNo(long releaseNo) { this.releaseNo = releaseNo; }
    public UUID getRevisionId() { return revisionId; }
    public void setRevisionId(UUID revisionId) { this.revisionId = revisionId; }
    public String getBundleKey() { return bundleKey; }
    public void setBundleKey(String bundleKey) { this.bundleKey = bundleKey; }
    public long getBundleSize() { return bundleSize; }
    public void setBundleSize(long bundleSize) { this.bundleSize = bundleSize; }
    public String getIrFormat() { return irFormat; }
    public void setIrFormat(String irFormat) { this.irFormat = irFormat; }
    public String getCompilerVersion() { return compilerVersion; }
    public void setCompilerVersion(String compilerVersion) { this.compilerVersion = compilerVersion; }
    public String getSchemaHash() { return schemaHash; }
    public void setSchemaHash(String schemaHash) { this.schemaHash = schemaHash; }
    public String getDiagnosticsDigest() { return diagnosticsDigest; }
    public void setDiagnosticsDigest(String diagnosticsDigest) { this.diagnosticsDigest = diagnosticsDigest; }
    public String getCapabilities() { return capabilities; }
    public void setCapabilities(String capabilities) { this.capabilities = capabilities; }
    public String getSignature() { return signature; }
    public void setSignature(String signature) { this.signature = signature; }
    public String getKeyId() { return keyId; }
    public void setKeyId(String keyId) { this.keyId = keyId; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public Instant getDeletedAt() { return deletedAt; }
    public void setDeletedAt(Instant deletedAt) { this.deletedAt = deletedAt; }
}
