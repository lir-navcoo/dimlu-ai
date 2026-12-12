package dev.dimlu.core.auth.infra;

import java.util.UUID;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import org.apache.ibatis.annotations.Param;

/** refresh_tokens 行操作：轮换/吊销/重用吊销（P2-SPEC-JWT §4.2 #17/#18）。SQL 全部 #{} 参数化（E02）。 */
public interface RefreshTokenMapper extends BaseMapper<RefreshTokenDo> {

    RefreshTokenDo selectByTokenHash(@Param("tokenHash") String tokenHash);

    /** 轮换守卫：仅对未轮换未吊销行生效；返回 0 = 并发竞速败者。 */
    int markRotated(@Param("id") UUID id);

    /** 吊销守卫：revoked_at 已置位时不再更新（登出幂等，AC-JWT-13）。 */
    int markRevoked(@Param("id") UUID id);

    /** 重用检测全家吊销（§5.4，同事务）：用户全部未过期、未轮换、未吊销行。 */
    int revokeAllActiveForUser(@Param("userId") UUID userId);
}
