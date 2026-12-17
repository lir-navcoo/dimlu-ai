package dev.dimlu.core.data.infra;

import java.util.List;
import java.util.UUID;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import org.apache.ibatis.annotations.Param;

/** data_connections 行操作（P4-SPEC-DATA §2.4 + C5 §5.2）：归属条件显式携带 app_id，tenant 由拦截器注入。 */
public interface DataConnectionMapper extends BaseMapper<DataConnectionDo> {

    DataConnectionDo selectByAppAndName(@Param("appId") UUID appId, @Param("name") String name);

    DataConnectionDo selectByAppAndId(@Param("appId") UUID appId, @Param("id") UUID id);

    /** #38 分页列表（稳定排序 created_at,id；kind 可选过滤，null/空 = 全部）。 */
    List<DataConnectionDo> selectPageByApp(@Param("appId") UUID appId, @Param("kind") String kind,
                                           @Param("offset") long offset, @Param("limit") int limit);

    long countByApp(@Param("appId") UUID appId, @Param("kind") String kind);

    /** #41 软删；返回 0 = 已删/不存在（上层二次 404）。 */
    int softDeleteById(@Param("appId") UUID appId, @Param("id") UUID id);

    /** #39/#40 写入面：Service 层合并后的完整目标态覆盖。 */
    int updateRow(@Param("appId") UUID appId, @Param("id") UUID id, @Param("name") String name,
                  @Param("kind") String kind, @Param("endpoint") String endpoint,
                  @Param("credentialEnv") String credentialEnv,
                  @Param("credentialCipher") String credentialCipher);
}
