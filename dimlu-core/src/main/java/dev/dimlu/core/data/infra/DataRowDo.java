package dev.dimlu.core.data.infra;

import java.time.Instant;
import java.util.UUID;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import dev.dimlu.core.common.config.JsonbStringTypeHandler;
import dev.dimlu.core.common.config.typehandler.UuidTypeHandler;

/** data_rows 表数据对象（P4-SPEC-DATA §2.3）：tenant_id 由拦截器注入（NEVER 策略，E09）。 */
@TableName("data_rows")
public class DataRowDo {

    @TableId(type = IdType.INPUT)
    private UUID id;
    @TableField(value = "tenant_id", typeHandler = UuidTypeHandler.class,
            insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private UUID tenantId;
    @TableField(value = "app_id", typeHandler = UuidTypeHandler.class)
    private UUID appId;
    @TableField("model_id")
    private String modelId;
    @TableField(value = "data", typeHandler = JsonbStringTypeHandler.class)
    private String data;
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
    public UUID getAppId() { return appId; }
    public void setAppId(UUID appId) { this.appId = appId; }
    public String getModelId() { return modelId; }
    public void setModelId(String modelId) { this.modelId = modelId; }
    public String getData() { return data; }
    public void setData(String data) { this.data = data; }
    public long getVersion() { return version; }
    public void setVersion(long version) { this.version = version; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public Instant getDeletedAt() { return deletedAt; }
    public void setDeletedAt(Instant deletedAt) { this.deletedAt = deletedAt; }
}
