package dev.dimlu.core.app.infra;

import java.util.List;
import java.util.UUID;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import org.apache.ibatis.annotations.Param;

/** app CRUD + 行锁序号分配。SQL 全部在 XML mapper 中用 #{} 参数化（E02）。 */
public interface AppMapper extends BaseMapper<AppDo> {

    AppDo selectByAppKey(@Param("appKey") String appKey);

    /** SELECT ... FOR UPDATE：同事务行锁，读取当前 revision_seq。 */
    Long lockRevisionSeq(@Param("appId") UUID appId);

    /** SELECT ... FOR UPDATE：同事务行锁，读取当前 release_seq。 */
    Long lockReleaseSeq(@Param("appId") UUID appId);

    int writeRevisionSeq(@Param("appId") UUID appId, @Param("seq") long seq);

    int writeReleaseSeq(@Param("appId") UUID appId, @Param("seq") long seq);

    List<AppDo> selectAll();
}
