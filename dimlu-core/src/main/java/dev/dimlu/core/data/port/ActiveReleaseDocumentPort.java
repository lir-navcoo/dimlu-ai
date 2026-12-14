package dev.dimlu.core.data.port;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 当前激活 release 的 bundle.document 读取端口（P4-SPEC-DATA §4.1/§6）：
 * pointer → release → bundle（验签）→ document。历史 release 按自身 bundle 快照解析模型定义；
 * 写入只认当前 active release，草稿态模型不接收业务写入（AC-DA-03/10）。
 * 本端口只取 document，不复制 TS 语义校验规则（§5.1 权威边界）。
 */
public interface ActiveReleaseDocumentPort {

    /** appId 无 active release -> null（服务层转 422 dataModel.missing）。 */
    JsonNode currentDocument(java.util.UUID appId);

    /** 指定 releaseId 的 bundle.document（历史快照；不存在/验签失败由实现抛业务异常）。 */
    JsonNode documentOfRelease(java.util.UUID appId, java.util.UUID releaseId);
}
