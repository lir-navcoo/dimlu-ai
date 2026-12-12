package dev.dimlu.core.draft.domain;

import java.time.Instant;
import java.util.UUID;

/** 工作副本（§3.4）：可变，version 递增。不是状态机状态。 */
public record Draft(
        UUID id,
        UUID appId,
        UUID userId,
        long version,
        String documentJson,
        String documentHash,
        String schemaVersion,
        Instant updatedAt) {
}
