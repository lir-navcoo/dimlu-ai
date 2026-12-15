package dev.dimlu.core.flow.port;

import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * active release bundle 读取端口（流程域视角）：pointer → release → bundle（验签）
 * → {releaseId, document, flowHashes}。实现 = FlowReleaseBundleAdapter（§5.2 部署链输入）。
 * 定义源随 bundle 不可变；历史 release 按自身快照（pointer 切回旧 release 旧流程恢复可触发）。
 */
public interface ActiveReleaseFlowBundle {

    record ReleaseBundle(UUID releaseId, JsonNode document, Map<String, String> flowHashes) {}

    /** 无 pointer 或无 release → null（调用方统一 404/零部署）。 */
    ReleaseBundle load(UUID appId);
}
