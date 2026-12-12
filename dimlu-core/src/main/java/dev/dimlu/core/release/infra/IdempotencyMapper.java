package dev.dimlu.core.release.infra;

import java.util.UUID;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import org.apache.ibatis.annotations.Param;

/** 幂等记录数据访问。 */
public interface IdempotencyMapper extends BaseMapper<IdempotencyDo> {

    IdempotencyDo selectByKey(@Param("scope") String scope, @Param("key") String key);

    int complete(@Param("scope") String scope, @Param("key") String key, @Param("responseRef") UUID responseRef);

    int markFailed(@Param("scope") String scope, @Param("key") String key);
}
