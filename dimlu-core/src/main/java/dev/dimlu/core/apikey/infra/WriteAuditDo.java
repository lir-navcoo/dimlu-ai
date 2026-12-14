package dev.dimlu.core.apikey.infra;

import java.time.Instant;
import java.util.UUID;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import dev.dimlu.core.common.config.typehandler.UuidTypeHandler;

/** api_write_audit 表数据对象（P4-SPEC §3.3 契约 C7）：不含请求体；只增不改不删（无 UPDATE/DELETE 路径）。 */
@TableName("api_write_audit")
public class WriteAuditDo {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;
    @TableField(value = "tenant_id", typeHandler = UuidTypeHandler.class)
    private UUID tenantId;
    @TableField(value = "api_key_id", typeHandler = UuidTypeHandler.class)
    private UUID apiKeyId;
    @TableField("method")
    private String method;
    @TableField("path")
    private String path;
    @TableField("resource_type")
    private String resourceType;
    @TableField(value = "resource_id", typeHandler = UuidTypeHandler.class)
    private UUID resourceId;
    @TableField("request_id")
    private String requestId;
    @TableField("status_code")
    private Integer statusCode;
    @TableField("created_at")
    private Instant createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public UUID getTenantId() { return tenantId; }
    public void setTenantId(UUID tenantId) { this.tenantId = tenantId; }
    public UUID getApiKeyId() { return apiKeyId; }
    public void setApiKeyId(UUID apiKeyId) { this.apiKeyId = apiKeyId; }
    public String getMethod() { return method; }
    public void setMethod(String method) { this.method = method; }
    public String getPath() { return path; }
    public void setPath(String path) { this.path = path; }
    public String getResourceType() { return resourceType; }
    public void setResourceType(String resourceType) { this.resourceType = resourceType; }
    public UUID getResourceId() { return resourceId; }
    public void setResourceId(UUID resourceId) { this.resourceId = resourceId; }
    public String getRequestId() { return requestId; }
    public void setRequestId(String requestId) { this.requestId = requestId; }
    public Integer getStatusCode() { return statusCode; }
    public void setStatusCode(Integer statusCode) { this.statusCode = statusCode; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
