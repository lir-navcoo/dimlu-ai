package dev.dimlu.core.pointer.infra;

import java.util.UUID;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import org.apache.ibatis.annotations.Param;

/** pointer 数据访问：CAS 切换（§5.2）。 */
public interface PointerMapper extends BaseMapper<PointerDo> {

    PointerDo selectByApp(@Param("appId") UUID appId);

    int casSwitch(@Param("appId") UUID appId, @Param("releaseId") UUID releaseId,
                  @Param("expectedVersion") long expectedVersion, @Param("activatedBy") UUID activatedBy);
}
