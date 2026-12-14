package dev.dimlu.core.data.infra;

import java.util.UUID;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import org.apache.ibatis.annotations.Param;

/** data_connections 行操作（P4-SPEC-DATA §2.4）：归属条件显式携带 app_id，tenant 由拦截器注入。 */
public interface DataConnectionMapper extends BaseMapper<DataConnectionDo> {

    DataConnectionDo selectByAppAndName(@Param("appId") UUID appId, @Param("name") String name);

    DataConnectionDo selectByAppAndId(@Param("appId") UUID appId, @Param("id") UUID id);
}
