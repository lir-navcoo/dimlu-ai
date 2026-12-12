package dev.dimlu.core.app.infra;

import java.time.Instant;
import java.util.UUID;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import dev.dimlu.core.common.config.typehandler.UuidTypeHandler;

/** app 表数据对象（§3.3）。tenant_id 由 TenantLineInnerInterceptor 注入，不在业务中手写。 */
@TableName("app")
public class AppDo {

    @TableId(type = com.baomidou.mybatisplus.annotation.IdType.INPUT)
    private UUID id;
    @TableField(typeHandler = UuidTypeHandler.class, value = "tenant_id", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private UUID tenantId;
    @TableField("app_key")
    private String appKey;
    private String title;
    private String status;
    @TableField("revision_seq")
    private long revisionSeq;
    @TableField("release_seq")
    private long releaseSeq;
    /** 目录改名乐观锁（P2-SPEC §2.3）：CAS 递增，不匹配 409。 */
    private long version;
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
    public String getAppKey() { return appKey; }
    public void setAppKey(String appKey) { this.appKey = appKey; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public long getRevisionSeq() { return revisionSeq; }
    public void setRevisionSeq(long revisionSeq) { this.revisionSeq = revisionSeq; }
    public long getReleaseSeq() { return releaseSeq; }
    public void setReleaseSeq(long releaseSeq) { this.releaseSeq = releaseSeq; }
    public long getVersion() { return version; }
    public void setVersion(long version) { this.version = version; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public Instant getDeletedAt() { return deletedAt; }
    public void setDeletedAt(Instant deletedAt) { this.deletedAt = deletedAt; }
}
