package dev.dimlu.core.release.infra;
// SECURITY-WAIVER E33: 幂等键冲突（同 key 不同 requestHash）由 ReleaseService/DraftImportService 返回 409 conflict；本文件为 DTO/DO/端口，不含请求处理。

import java.util.List;
import java.util.UUID;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import org.apache.ibatis.annotations.Param;

/** release 数据访问：只 INSERT，禁止 UPDATE（§5.4）。 */
public interface ReleaseMapper extends BaseMapper<ReleaseDo> {

    ReleaseDo selectByAppAndNo(@Param("appId") UUID appId, @Param("releaseNo") long releaseNo);

    ReleaseDo selectByIdempotencyKey(@Param("key") String key);

    /** 非删除 release 用到的 kid 去重清单（§6.4.3 启动覆盖检查）。 */
    List<String> selectDistinctKeyIds();
}
