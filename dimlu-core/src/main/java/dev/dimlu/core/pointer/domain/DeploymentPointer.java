package dev.dimlu.core.pointer.domain;

import java.time.Instant;
import java.util.UUID;

/** 部署指针（§3.7）：唯一可变状态，version 递增。 */
public record DeploymentPointer(
        UUID id,
        UUID appId,
        UUID releaseId,
        long version,
        Instant activatedAt,
        UUID activatedBy) {
}
