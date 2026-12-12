package dev.dimlu.core.auth.infra;

import java.util.List;
import java.util.UUID;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import org.apache.ibatis.annotations.Param;

import dev.dimlu.core.auth.domain.ActiveTenantUser;

/** users CRUD + 失败计数/锁定原子更新（AC-JWT-04）+ 探针租户来源（§7.5）。SQL 全部 #{} 参数化（E02）。 */
public interface UserMapper extends BaseMapper<UserDo> {

    UserDo selectActiveByUsername(@Param("username") String username);

    UserDo selectActiveById(@Param("userId") UUID userId);

    /** 原子自增 + 达阈值同语句置 locked_until（条件更新，不先查后改）。 */
    int recordFailedAttempt(@Param("userId") UUID userId);

    /** 成功登录归零并解除锁定（§4.2 #16）。 */
    int resetFailures(@Param("userId") UUID userId);

    /** jwt 模式探针（§7.5）：每租户任一 active 用户（DISTINCT ON）。 */
    List<ActiveTenantUser> selectOneActiveUserPerTenant();
}
