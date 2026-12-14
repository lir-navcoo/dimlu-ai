package dev.dimlu.core.apikey.infra;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import org.apache.ibatis.annotations.Param;

/** api_keys 行操作（P4-SPEC §3.1/§4.2）：SQL 全部 #{} 参数化（E02）；租户条件显式携带（E09）。 */
public interface ApiKeyMapper extends BaseMapper<ApiKeyDo> {

    ApiKeyDo selectByHash(@Param("keyHash") String keyHash);

    ApiKeyDo selectByIdAndTenant(@Param("id") UUID id, @Param("tenantId") UUID tenantId);

    /** 吊销守卫：仅对未吊销且归属当前租户的行生效；返回 0 = 已吊销/跨租户/不存在。 */
    int markRevoked(@Param("id") UUID id, @Param("tenantId") UUID tenantId,
                    @Param("revokedAt") Instant revokedAt);

    List<ApiKeyDo> selectPageByTenant(@Param("tenantId") UUID tenantId,
                                      @Param("limit") int limit, @Param("offset") long offset);

    long countByTenant(@Param("tenantId") UUID tenantId);

    /** last_used_at 只前进不回退（§5.3 坑 2：分钟级延迟聚合写）。 */
    int touchLastUsed(@Param("id") UUID id, @Param("lastUsedAt") Instant lastUsedAt);
}
