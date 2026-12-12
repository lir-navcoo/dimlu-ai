package dev.dimlu.core.app.infra;

import java.util.List;
import java.util.UUID;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import org.apache.ibatis.annotations.Param;

import dev.dimlu.core.app.domain.AppListItem;

/** app CRUD + 行锁序号分配 + 目录列表/改名/软删（P2 §2.4/§3.2）。SQL 全部 #{} 参数化（E02）。 */
public interface AppMapper extends BaseMapper<AppDo> {

    AppDo selectByAppKey(@Param("appKey") String appKey);

    /** SELECT ... FOR UPDATE：同事务行锁，读取当前 revision_seq。 */
    Long lockRevisionSeq(@Param("appId") UUID appId);

    /** SELECT ... FOR UPDATE：同事务行锁，读取当前 release_seq。 */
    Long lockReleaseSeq(@Param("appId") UUID appId);

    int writeRevisionSeq(@Param("appId") UUID appId, @Param("seq") long seq);

    int writeReleaseSeq(@Param("appId") UUID appId, @Param("seq") long seq);

    List<AppDo> selectAll();

    /** 只读未软删行（P2-SPEC §3.4：已软删 app 一律 404）。 */
    AppDo selectActiveById(@Param("appId") UUID appId);

    /** 目录列表：pageCount 实时从当前用户 draft jsonb 推导（AC-P2-03），不落冗余列。 */
    List<AppListItem> selectListPage(@Param("appKey") String appKey, @Param("userId") UUID userId,
            @Param("limit") int limit, @Param("offset") long offset);

    long countList(@Param("appKey") String appKey);

    /** 目录改名 CAS：只进 title，version+1；影响行数 0 = 版本不符（P2-SPEC §3.2 #13）。 */
    int casRename(@Param("appId") UUID appId, @Param("expectedVersion") long expectedVersion,
            @Param("title") String title);

    /** 软删 app（P2-SPEC §2.4）：deleted_at 置位；历史行不删。 */
    int softDelete(@Param("appId") UUID appId);
}
