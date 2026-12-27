package dev.dimlu.core.flow.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * flow_deployments 台账领域对象（P4-SPEC-ORCHESTRATION §5.2 DDL）。
 * releaseKey→deploymentId 映射：bpmn_hash 与 bundle.flowHashes[flow_id]（即该 flow 的 bpmnHash）一致（内容寻址锁定，ADR-0022）。
 */
public record FlowDeploymentRecord(
        UUID id,
        UUID tenantId,
        UUID appId,
        UUID releaseId,
        String flowId,
        String deploymentId,
        String definitionId,
        String bpmnHash,
        Instant createdAt) {}
