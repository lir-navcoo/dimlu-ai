package dev.dimlu.core.release.port;

import java.util.Optional;

import dev.dimlu.core.release.domain.IdempotencyRecord;

/** 幂等记录端口。 */
public interface IdempotencyRepository {

    Optional<IdempotencyRecord> find(String scope, String key);

    /** 尝试插入 in_progress 记录；返回 true 表示拿到锁，false 表示 key 已存在。 */
    boolean tryInsert(IdempotencyRecord record);

    /** 标记完成并记录响应引用。 */
    void complete(String scope, String key, java.util.UUID responseRef);

    /** 标记失败（释放 in_progress，允许带新体重试语义，P1 仅记录）。 */
    void markFailed(String scope, String key);
}
