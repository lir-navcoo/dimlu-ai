package dev.dimlu.core.auth.application;
// SECURITY-WAIVER E04: 本类是独立事务边界（REQUIRES_NEW）：重用检测吊销是安全兜底动作，
// 必须独立提交、不受外层事务回滚影响（P0-P2JWT-2：吊销 UPDATE 曾被 @Transactional 的
// RuntimeException 回滚吞掉）。不用 noRollbackFor——那会把 refresh 里其他本该回滚的写操作一并保留。

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import dev.dimlu.core.auth.port.RefreshTokenRepository;

/**
 * 重用检测吊销（P2-SPEC-JWT §5.4 / AC-JWT-12）：独立事务（REQUIRES_NEW）提交，
 * 即使调用方（AuthService.refresh @Transactional）随后抛 401 异常回滚，吊销仍持久化。
 */
@Service
public class RefreshRevocationService {

    private final RefreshTokenRepository refreshTokens;

    public RefreshRevocationService(RefreshTokenRepository refreshTokens) {
        this.refreshTokens = refreshTokens;
    }

    /** 全家吊销：独立提交；返回吊销行数。外层事务回滚不得影响本操作已提交的行。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int revokeAllActiveForUser(UUID userId) {
        return refreshTokens.revokeAllActiveForUser(userId);
    }
}
