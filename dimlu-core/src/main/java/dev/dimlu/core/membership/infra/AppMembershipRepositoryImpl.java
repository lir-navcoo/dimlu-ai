package dev.dimlu.core.membership.infra;

import java.util.UUID;

import org.springframework.stereotype.Component;

import dev.dimlu.core.common.api.PageResult;
import dev.dimlu.core.common.rbac.RoleAuthorizer;
import dev.dimlu.core.membership.domain.AppMembership;
import dev.dimlu.core.membership.port.AppMembershipRepository;
import dev.dimlu.core.common.rbac.AppMembershipReader;

/**
 * membership 端口实现：DO <-> 领域对象转换。
 * 同类实现两个读面：授权判定点查（AppMembershipReader -> RoleAuthorizer 单点，§5.1）
 * 与管理面查询（AppMembershipRepository -> MembershipService #35，§5.3 白名单）。
 */
@Component
public class AppMembershipRepositoryImpl implements AppMembershipRepository, AppMembershipReader {

    private final AppMembershipMapper mapper;

    public AppMembershipRepositoryImpl(AppMembershipMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public java.util.Optional<RoleAuthorizer.Role> findActiveRole(UUID tenantId, UUID appId, UUID userId) {
        AppMembershipDo row = mapper.selectActiveByUserApp(tenantId, appId, userId);
        return row == null ? java.util.Optional.empty() : RoleAuthorizer.Role.ofWire(row.getRole());
    }

    @Override
    public java.util.Optional<AppMembership> findActiveByUserApp(UUID tenantId, UUID appId, UUID userId) {
        return java.util.Optional.ofNullable(mapper.selectActiveByUserApp(tenantId, appId, userId))
                .map(AppMembershipRepositoryImpl::toDomain);
    }

    @Override
    public java.util.Optional<UUID> findSoftDeletedId(UUID tenantId, UUID appId, UUID userId) {
        AppMembershipDo row = mapper.selectSoftDeletedId(tenantId, appId, userId);
        return row == null ? java.util.Optional.empty() : java.util.Optional.of(row.getId());
    }

    @Override
    public PageResult<AppMembership> listByApp(UUID tenantId, UUID appId, long page, int limit) {
        long total = mapper.countByApp(tenantId, appId);
        long offset = (page - 1) * limit;
        var items = mapper.selectPageByApp(tenantId, appId, offset, limit).stream()
                .map(AppMembershipRepositoryImpl::toDomain)
                .toList();
        return PageResult.of(items, total, page, limit);
    }

    @Override
    public AppMembership insert(AppMembership membership) {
        AppMembershipDo d = new AppMembershipDo();
        d.setId(membership.id());
        d.setAppId(membership.appId());
        d.setUserId(membership.userId());
        d.setRole(membership.role());
        d.setCreatedAt(membership.createdAt());
        d.setUpdatedAt(membership.updatedAt());
        mapper.insert(d);
        return membership;
    }

    @Override
    public boolean revive(UUID tenantId, UUID appId, UUID userId, String newRole) {
        return mapper.reviveRow(tenantId, appId, userId, newRole) == 1;
    }

    @Override
    public boolean updateRole(UUID tenantId, UUID appId, UUID userId, String newRole) {
        return mapper.updateRoleRow(tenantId, appId, userId, newRole) == 1;
    }

    @Override
    public boolean softDelete(UUID tenantId, UUID appId, UUID userId) {
        return mapper.softDeleteRow(tenantId, appId, userId) == 1;
    }

    private static AppMembership toDomain(AppMembershipDo d) {
        return new AppMembership(d.getId(), d.getTenantId(), d.getAppId(), d.getUserId(),
                d.getRole(), d.getCreatedAt(), d.getUpdatedAt());
    }
}
