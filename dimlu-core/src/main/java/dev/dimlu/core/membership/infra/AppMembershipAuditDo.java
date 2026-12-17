package dev.dimlu.core.membership.infra;

import java.time.Instant;
import java.util.UUID;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import dev.dimlu.core.common.config.typehandler.UuidTypeHandler;

/**
 * app_membership_audit 表数据对象（P4-SPEC-RBAC §3.7）。不进 TenantLineConfig.TENANT_TABLES
 * （对齐 C7 api_write_audit 豁免先例）：tenant_id 由写入方显式携带（E09 显式归属）。
 * 只增不改不删（无 UPDATE/DELETE 代码路径，AC-RBAC-16）。
 */
@TableName("app_membership_audit")
public class AppMembershipAuditDo {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;
    @TableField(value = "tenant_id", typeHandler = UuidTypeHandler.class)
    private UUID tenantId;
    @TableField(value = "operator_id", typeHandler = UuidTypeHandler.class)
    private UUID operatorId;
    @TableField(value = "target_user_id", typeHandler = UuidTypeHandler.class)
    private UUID targetUserId;
    @TableField(value = "app_id", typeHandler = UuidTypeHandler.class)
    private UUID appId;
    @TableField("action")
    private String action;
    @TableField("old_role")
    private String oldRole;
    @TableField("new_role")
    private String newRole;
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
    public UUID getOperatorId() { return operatorId; }
    public void setOperatorId(UUID operatorId) { this.operatorId = operatorId; }
    public UUID getTargetUserId() { return targetUserId; }
    public void setTargetUserId(UUID targetUserId) { this.targetUserId = targetUserId; }
    public UUID getAppId() { return appId; }
    public void setAppId(UUID appId) { this.appId = appId; }
    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }
    public String getOldRole() { return oldRole; }
    public void setOldRole(String oldRole) { this.oldRole = oldRole; }
    public String getNewRole() { return newRole; }
    public void setNewRole(String newRole) { this.newRole = newRole; }
    public String getRequestId() { return requestId; }
    public void setRequestId(String requestId) { this.requestId = requestId; }
    public Integer getStatusCode() { return statusCode; }
    public void setStatusCode(Integer statusCode) { this.statusCode = statusCode; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
