package dev.dimlu.core.revision.infra;

import java.util.UUID;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import org.apache.ibatis.annotations.Param;

/** revision 数据访问：只 INSERT，禁止 UPDATE（§5.4）。 */
public interface RevisionMapper extends BaseMapper<RevisionDo> {

    RevisionDo selectByAppDraftVersion(@Param("appId") UUID appId, @Param("draftId") UUID draftId,
                                       @Param("draftVersion") long draftVersion);

    RevisionDo selectByAppAndNo(@Param("appId") UUID appId, @Param("revisionNo") long revisionNo);
}
