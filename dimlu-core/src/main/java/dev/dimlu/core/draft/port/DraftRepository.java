package dev.dimlu.core.draft.port;

import java.util.Optional;
import java.util.UUID;

import dev.dimlu.core.draft.domain.Draft;

/**
 * draft 数据访问端口。P4-B5 共编解耦（P4-SPEC-RBAC §3.5/§8.1）：一 app 一共享草稿，
 * 读写全部 app 键控（findByApp/casUpdate(appId, ...)）；draft.user_id 语义重注解为
 * created_by（草稿创建者），不再参与任何读写键控。
 */
public interface DraftRepository {

    /** 本 app 唯一活跃共享草稿（uq_draft_app：tenant+app WHERE deleted_at IS NULL）。 */
    Optional<Draft> findByApp(UUID appId);

    Draft insert(Draft draft);

    /** CAS 更新：仅当 version == expected 时更新并返回 true；否则返回 false（AC-03）。 */
    boolean casUpdate(UUID appId, long expectedVersion, String documentJson, String documentHash);
}
