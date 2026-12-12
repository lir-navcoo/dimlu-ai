package dev.dimlu.core.release.infra;
// SECURITY-WAIVER E33: 幂等键冲突（同 key 不同 requestHash）由 ReleaseService/DraftImportService 返回 409 conflict；本文件为 DTO/DO/端口，不含请求处理。

import java.time.Instant;
import java.util.UUID;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import dev.dimlu.core.common.config.typehandler.UuidTypeHandler;

/** idempotency_key 表数据对象（§3.8）。 */
@TableName("idempotency_key")
public class IdempotencyDo {

    @TableId(type = IdType.INPUT)
    private UUID id;
    @TableField(typeHandler = UuidTypeHandler.class, value = "tenant_id", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private UUID tenantId;
    private String scope;
    private String key;
    @TableField("request_hash")
    private String requestHash;
    @TableField(value = "response_ref", typeHandler = UuidTypeHandler.class)
    private UUID responseRef;
    private String status;
    @TableField("created_at")
    private Instant createdAt;
    @TableField("updated_at")
    private Instant updatedAt;
    @TableField("expires_at")
    private Instant expiresAt;

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public UUID getTenantId() { return tenantId; }
    public void setTenantId(UUID tenantId) { this.tenantId = tenantId; }
    public String getScope() { return scope; }
    public void setScope(String scope) { this.scope = scope; }
    public String getKey() { return key; }
    public void setKey(String key) { this.key = key; }
    public String getRequestHash() { return requestHash; }
    public void setRequestHash(String requestHash) { this.requestHash = requestHash; }
    public UUID getResponseRef() { return responseRef; }
    public void setResponseRef(UUID responseRef) { this.responseRef = responseRef; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }
}
