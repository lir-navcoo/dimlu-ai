package dev.dimlu.core.release.domain;

import java.time.Instant;
import java.util.UUID;

/** 幂等记录（§3.8）。scope: release.create / draft.import。 */
public record IdempotencyRecord(
        UUID id,
        String scope,
        String key,
        String requestHash,
        UUID responseRef,
        String status,
        Instant expiresAt) {
}
