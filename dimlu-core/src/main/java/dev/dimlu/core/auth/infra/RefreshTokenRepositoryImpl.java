package dev.dimlu.core.auth.infra;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Repository;

import dev.dimlu.core.auth.domain.RefreshToken;
import dev.dimlu.core.auth.port.RefreshTokenRepository;

/** refresh_tokens 端口实现：DO <-> 领域对象转换；只写 sha256（§3.5 坑 3）。 */
@Repository
public class RefreshTokenRepositoryImpl implements RefreshTokenRepository {

    private final RefreshTokenMapper mapper;

    public RefreshTokenRepositoryImpl(RefreshTokenMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public void insert(RefreshToken token) {
        RefreshTokenDo d = new RefreshTokenDo();
        d.setId(token.id());
        d.setUserId(token.userId());
        d.setTokenHash(token.tokenHash());
        d.setExpiresAt(token.expiresAt());
        mapper.insert(d);
    }

    @Override
    public Optional<RefreshToken> findByHash(String tokenHash) {
        return Optional.ofNullable(mapper.selectByTokenHash(tokenHash)).map(RefreshTokenRepositoryImpl::toDomain);
    }

    @Override
    public int markRotated(UUID id) {
        return mapper.markRotated(id);
    }

    @Override
    public void markRevoked(UUID id) {
        mapper.markRevoked(id);
    }

    @Override
    public int revokeAllActiveForUser(UUID userId) {
        return mapper.revokeAllActiveForUser(userId);
    }

    private static RefreshToken toDomain(RefreshTokenDo d) {
        return new RefreshToken(d.getId(), d.getUserId(), d.getTokenHash(), d.getExpiresAt(),
                d.getRotatedAt(), d.getRevokedAt());
    }
}
