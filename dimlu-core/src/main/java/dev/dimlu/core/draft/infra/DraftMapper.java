package dev.dimlu.core.draft.infra;

import java.util.UUID;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import org.apache.ibatis.annotations.Param;

/** draft 数据访问：CRUD + CAS。 */
public interface DraftMapper extends BaseMapper<DraftDo> {

    DraftDo selectByOwner(@Param("appId") UUID appId, @Param("userId") UUID userId);

    int casUpdate(@Param("appId") UUID appId, @Param("userId") UUID userId,
                  @Param("expectedVersion") long expectedVersion,
                  @Param("document") String document, @Param("documentHash") String documentHash);
}
