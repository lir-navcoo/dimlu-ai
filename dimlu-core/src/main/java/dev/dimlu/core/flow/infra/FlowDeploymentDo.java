package dev.dimlu.core.flow.infra;

import java.time.Instant;
import java.util.UUID;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import dev.dimlu.core.common.config.typehandler.UuidTypeHandler;

/** flow_deployments 表数据对象（§5.2）：部署台账，只增不改。 */
@TableName("flow_deployments")
public class FlowDeploymentDo {

    @TableId(type = IdType.INPUT)
    private UUID id;
    // api_keys 先例：不在 TENANT_TABLES（#34 入站无上下文），插入显式携带（FieldStrategy.DEFAULT + 写入方赋值）
    @TableField(value = "tenant_id", typeHandler = UuidTypeHandler.class)
    private UUID tenantId;
    @TableField(value = "app_id", typeHandler = UuidTypeHandler.class)
    private UUID appId;
    @TableField(value = "release_id", typeHandler = UuidTypeHandler.class)
    private UUID releaseId;
    @TableField("flow_id")
    private String flowId;
    @TableField("deployment_id")
    private String deploymentId;
    @TableField("definition_id")
    private String definitionId;
    @TableField("bpmn_hash")
    private String bpmnHash;
    @TableField("created_at")
    private Instant createdAt;

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public UUID getTenantId() { return tenantId; }
    public void setTenantId(UUID tenantId) { this.tenantId = tenantId; }
    public UUID getAppId() { return appId; }
    public void setAppId(UUID appId) { this.appId = appId; }
    public UUID getReleaseId() { return releaseId; }
    public void setReleaseId(UUID releaseId) { this.releaseId = releaseId; }
    public String getFlowId() { return flowId; }
    public void setFlowId(String flowId) { this.flowId = flowId; }
    public String getDeploymentId() { return deploymentId; }
    public void setDeploymentId(String deploymentId) { this.deploymentId = deploymentId; }
    public String getDefinitionId() { return definitionId; }
    public void setDefinitionId(String definitionId) { this.definitionId = definitionId; }
    public String getBpmnHash() { return bpmnHash; }
    public void setBpmnHash(String bpmnHash) { this.bpmnHash = bpmnHash; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
