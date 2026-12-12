package dev.dimlu.core.auth.port;

import java.util.Optional;
import java.util.UUID;

import dev.dimlu.core.auth.domain.RefreshToken;

/** 刷新凭证数据访问端口：只写 sha256，轮换/吊销/重用吊销全部为行操作（§4.2 #17/#18）。 */
public interface RefreshTokenRepository {

    void insert(RefreshToken token);

    Optional<RefreshToken> findByHash(String tokenHash);

    /** 轮换：旧行置 rotated_at；返回 0 = 已被并发请求抢先轮换（竞速败者按会话失效处理）。 */
    int markRotated(UUID id);

    /** 吊销（登出）；幂等：revoked_at 已置位时不再更新。 */
    void markRevoked(UUID id);

    /** 重用检测：吊销该用户全部未过期未轮换未吊销的 refresh（§5.4，同事务）。 */
    int revokeAllActiveForUser(UUID userId);
}
