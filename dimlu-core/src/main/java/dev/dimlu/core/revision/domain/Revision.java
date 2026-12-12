package dev.dimlu.core.revision.domain;

import java.time.Instant;
import java.util.UUID;

/** 不可变快照（§3.5）：一旦写入禁止 UPDATE。 */
public record Revision(
        UUID id,
        UUID appId,
        long revisionNo,
        UUID draftId,
        long draftVersion,
        String documentJson,
        String schemaHash,
        String compilerVersion,
        String gateResult,
        String diagnosticsJson,
        Instant createdAt) {
}
