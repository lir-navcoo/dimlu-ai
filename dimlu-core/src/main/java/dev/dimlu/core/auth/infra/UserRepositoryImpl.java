package dev.dimlu.core.auth.infra;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Repository;

import dev.dimlu.core.auth.domain.ActiveTenantUser;
import dev.dimlu.core.auth.domain.AuthUser;
import dev.dimlu.core.auth.port.UserRepository;

/** users 端口实现：DO <-> 领域对象转换；无租户条件（users 不进 TENANT_TABLES，AC-JWT-20）。 */
@Repository
public class UserRepositoryImpl implements UserRepository {

    private final UserMapper mapper;

    public UserRepositoryImpl(UserMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public Optional<AuthUser> findByUsername(String username) {
        return Optional.ofNullable(mapper.selectActiveByUsername(username)).map(UserRepositoryImpl::toDomain);
    }

    @Override
    public Optional<AuthUser> findById(UUID id) {
        return Optional.ofNullable(mapper.selectActiveById(id)).map(UserRepositoryImpl::toDomain);
    }

    @Override
    public void recordFailedAttempt(UUID userId) {
        mapper.recordFailedAttempt(userId);
    }

    @Override
    public void resetFailures(UUID userId) {
        mapper.resetFailures(userId);
    }

    @Override
    public List<ActiveTenantUser> findActiveUsersByTenant() {
        return mapper.selectOneActiveUserPerTenant();
    }

    private static AuthUser toDomain(UserDo d) {
        return new AuthUser(d.getId(), d.getTenantId(), d.getUsername(), d.getPasswordHash(),
                d.getStatus(), d.getFailedAttempts(), d.getLockedUntil(), d.getRole());
    }
}
