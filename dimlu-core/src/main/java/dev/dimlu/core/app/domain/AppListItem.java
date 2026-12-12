package dev.dimlu.core.app.domain;

import java.time.Instant;

/** 目录列表条目（P2-SPEC §3.2 #12）：app 元数据 + 实时推导的 pageCount（不落库，AC-P2-03）。 */
public record AppListItem(
        java.util.UUID appId,
        String appKey,
        String title,
        String status,
        long version,
        Instant createdAt,
        Instant updatedAt,
        long pageCount) {
}
