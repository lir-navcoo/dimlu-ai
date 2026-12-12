package dev.dimlu.core.release.domain;
// SECURITY-WAIVER E33: 幂等键冲突（同 key 不同 requestHash）由 ReleaseService/DraftImportService 返回 409 conflict；本文件为 DTO/DO/端口，不含请求处理。

import java.time.Instant;
import java.util.UUID;

/** 不可变发布产物（§3.6）：无 status；激活是 Pointer 的职责。 */
public record Release(
        UUID id,
        UUID appId,
        long releaseNo,
        UUID revisionId,
        String bundleKey,
        long bundleSize,
        String irFormat,
        String compilerVersion,
        String schemaHash,
        String diagnosticsDigest,
        String capabilitiesJson,
        String signature,
        /** 签发/验签用 kid（§3.6）；与 bundle.key_id 同事务写入，不参与 bundle_key。 */
        String keyId,
        String idempotencyKey,
        Instant createdAt) {
}
