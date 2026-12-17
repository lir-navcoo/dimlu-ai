package dev.dimlu.core.membership.infra;

import java.util.List;
import java.util.UUID;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import org.apache.ibatis.annotations.Param;

/** app_membership 数据访问：CRUD + 点查 + 分页（XML 显式携带 tenant_id 双保险，E09 同形先例）。 */
public interface AppMembershipMapper extends BaseMapper<AppMembershipDo> {

    AppMembershipDo selectActiveByUserApp(@Param("tenantId") UUID tenantId, @Param("appId") UUID appId,
                                          @Param("userId") UUID userId);

    AppMembershipDo selectSoftDeletedId(@Param("tenantId") UUID tenantId, @Param("appId") UUID appId,
                                        @Param("userId") UUID userId);

    List<AppMembershipDo> selectPageByApp(@Param("tenantId") UUID tenantId, @Param("appId") UUID appId,
                                          @Param("offset") long offset, @Param("limit") int limit);

    long countByApp(@Param("tenantId") UUID tenantId, @Param("appId") UUID appId);

    int reviveRow(@Param("tenantId") UUID tenantId, @Param("appId") UUID appId,
                  @Param("userId") UUID userId, @Param("newRole") String newRole);

    int updateRoleRow(@Param("tenantId") UUID tenantId, @Param("appId") UUID appId,
                      @Param("userId") UUID userId, @Param("newRole") String newRole);

    int softDeleteRow(@Param("tenantId") UUID tenantId, @Param("appId") UUID appId,
                      @Param("userId") UUID userId);
}
