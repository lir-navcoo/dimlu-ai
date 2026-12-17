package dev.dimlu.core.auth.infra;

import java.time.Instant;
import java.util.UUID;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableName;

import dev.dimlu.core.common.config.typehandler.UuidTypeHandler;

/** users 表数据对象（P2-SPEC-JWT §3.1；P4-SPEC-RBAC §3.1 增 role 列）。users 不进 TENANT_TABLES：登录发生在租户上下文建立前。 */
@TableName("users")
public class UserDo {

    @TableId(type = IdType.INPUT)
    private UUID id;
    @TableField(value = "tenant_id", typeHandler = UuidTypeHandler.class)
    private UUID tenantId;
    private String username;
    @TableField("password_hash")
    private String passwordHash;
    private String status;
    // P4-SPEC-RBAC §3.1：租户级角色，NOT NULL DEFAULT 'admin'（迁移工件）；CHECK 封闭三值
    private String role;
    @TableField("failed_attempts")
    private int failedAttempts;
    @TableField("locked_until")
    private Instant lockedUntil;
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
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getPasswordHash() { return passwordHash; }
    public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getRole() { return role; }
    public void setRole(String role) { this.role = role; }
    public int getFailedAttempts() { return failedAttempts; }
    public void setFailedAttempts(int failedAttempts) { this.failedAttempts = failedAttempts; }
    public Instant getLockedUntil() { return lockedUntil; }
    public void setLockedUntil(Instant lockedUntil) { this.lockedUntil = lockedUntil; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public Instant getDeletedAt() { return deletedAt; }
    public void setDeletedAt(Instant deletedAt) { this.deletedAt = deletedAt; }
}
