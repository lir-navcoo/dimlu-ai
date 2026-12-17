package dev.dimlu.core.draft.infra;

import java.util.UUID;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import org.apache.ibatis.annotations.Param;

/** draft 数据访问：CRUD + CAS（P4-B5 共编解耦：app 键控，user_id 仅为 created_by 注解）。 */
public interface DraftMapper extends BaseMapper<DraftDo> {

    DraftDo selectByApp(@Param("appId") UUID appId);

    int casUpdate(@Param("appId") UUID appId,
                  @Param("expectedVersion") long expectedVersion,
                  @Param("document") String document, @Param("documentHash") String documentHash);
}
