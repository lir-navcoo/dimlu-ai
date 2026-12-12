package dev.dimlu.core.release.domain;

import java.time.Instant;
import java.util.UUID;

/** releases 列表条目（P2-SPEC §3.2 #15）：不返回 signature/bundleKey/ir——防伪边界在 bundle 读取端点。 */
public record ReleaseListItem(
        UUID releaseId,
        long releaseNo,
        long revisionNo,
        String schemaHash,
        String irFormat,
        String compilerVersion,
        long bundleSize,
        String keyId,
        Instant createdAt) {
}
