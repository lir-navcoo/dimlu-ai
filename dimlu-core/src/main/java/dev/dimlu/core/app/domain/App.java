package dev.dimlu.core.app.domain;

import java.util.UUID;

/** 应用元数据（§3.3 / P2-SPEC §3.3）。不可变领域对象；version 为目录改名乐观锁（P2 §2.4）。 */
public record App(
        UUID id,
        UUID tenantId,
        String appKey,
        String title,
        String status,
        long revisionSeq,
        long releaseSeq,
        long version) {
}
