package dev.dimlu.core.data.infra;

import java.util.List;
import java.util.UUID;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import org.apache.ibatis.annotations.Param;

import dev.dimlu.core.data.port.DataRowRepository.Filter;

/** data_rows 行操作（P4-SPEC-DATA §2.3）：值全部 #{} 绑定；filter field 由服务层白名单校验（E02）。 */
public interface DataRowMapper extends BaseMapper<DataRowDo> {

    DataRowDo selectByAppAndId(@Param("appId") UUID appId, @Param("rowId") UUID rowId);

    List<DataRowDo> selectPage(@Param("appId") UUID appId, @Param("modelId") String modelId,
                               @Param("filters") List<Filter> filters,
                               @Param("sortField") String sortField, @Param("sortDesc") boolean sortDesc,
                               @Param("limit") int limit, @Param("offset") long offset);

    long countPage(@Param("appId") UUID appId, @Param("modelId") String modelId,
                   @Param("filters") List<Filter> filters);

    int casUpdate(@Param("appId") UUID appId, @Param("rowId") UUID rowId,
                  @Param("expectedVersion") long expectedVersion, @Param("data") String data);

    int softDelete(@Param("appId") UUID appId, @Param("rowId") UUID rowId);
}
