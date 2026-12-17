package dev.dimlu.core.membership.application;
// SECURITY-WAIVER E08: 认证由认证拦截器承担；授权由 RoleAuthorizer 承担（P4-SPEC-RBAC §4.3，
// 本模块写面权限点 user:manage 按租户级判定——防自利升级，§3.6）。角色 wire 值只经
// RoleAuthorizer.Role 封闭枚举流转，本文件不出现角色字面量。

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.dimlu.core.app.application.AppService;
import dev.dimlu.core.auth.domain.AuthUser;
import dev.dimlu.core.auth.port.UserRepository;
import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.api.PageResult;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.common.rbac.RoleAuthorizer;
import dev.dimlu.core.membership.domain.AppMembership;
import dev.dimlu.core.membership.port.AppMembershipAuditEntry;
import dev.dimlu.core.membership.port.AppMembershipAuditWriter;
import dev.dimlu.core.membership.port.AppMembershipRepository;

/**
 * membership 管理面用例（#35–37，P4-SPEC-RBAC §6.5）。开通面与管理面分治（§6.4）：
 * 本服务只管已有用户在 app 内的角色；目标用户必须本租户存在（跨租户/不存在统一 404
 * 逐字节无泄漏，裁决 3）。成功路径审计与业务写同一事务（E04）；被拒路径经
 * MembershipAuditRecorder 独立事务补记（含被拒 403/404，AC-RBAC-16）。
 */
@Service
public class MembershipService {

    private final AppMembershipRepository memberships;
    private final AppMembershipAuditWriter auditWriter;
    private final MembershipAuditRecorder auditRecorder;
    private final UserRepository users;
    private final AppService appService;

    public MembershipService(AppMembershipRepository memberships, AppMembershipAuditWriter auditWriter,
                             MembershipAuditRecorder auditRecorder, UserRepository users,
                             AppService appService) {
        this.memberships = memberships;
        this.auditWriter = auditWriter;
        this.auditRecorder = auditRecorder;
        this.users = users;
        this.appService = appService;
    }

    /** #36 成员视图响应形状（契约字段：userId/role/createdAt/updatedAt）。 */
    public record MemberView(UUID userId, String role, Instant createdAt, Instant updatedAt) {}

    /** #35 成员列表（admin only，分页；跨租户 app 统一 404）。 */
    public PageResult<MemberView> list(UUID tenantId, UUID appId, long page, int limit) {
        appService.get(appId); // 404 if not found / cross-tenant（#35 NOT_FOUND 语义）
        PageResult<AppMembership> rows = memberships.listByApp(tenantId, appId, page, limit);
        return PageResult.of(rows.items().stream()
                        .map(m -> new MemberView(m.userId(), m.role(), m.createdAt(), m.updatedAt()))
                        .toList(),
                rows.total(), rows.page(), rows.limit());
    }

    /**
     * #36 upsert 三合一（新建/变更角色/复活软删行，§6.5 裁决 1/3）：同 role 重放 = 幂等 noop
     * 返回当前态。@Transactional 内完成：目标用户校验、membership 写、审计行同事务落库。
     */
    @Transactional
    public MemberView upsert(UUID operatorId, UUID appId, UUID targetUserId, String roleWire) {
        UUID tenantId = TenantContext.tenantId();
        checkAppOrAudit(tenantId, operatorId, appId, targetUserId, AppMembershipAuditEntry.ACTION_UPSERT);
        requireTenantUser(tenantId, appId, targetUserId, AppMembershipAuditEntry.ACTION_UPSERT, operatorId);

        RoleAuthorizer.Role newRole = RoleAuthorizer.Role.ofWire(roleWire).orElseThrow(
                () -> BusinessException.badRequest(java.util.List.of(java.util.Map.of(
                        "path", "/role", "code", "invalid", "message",
                        "role must be one of the closed role enumeration"))));

        Optional<AppMembership> active = memberships.findActiveByUserApp(tenantId, appId, targetUserId);
        Instant now = Instant.now();
        String oldRole = active.map(AppMembership::role).orElse(null);

        if (active.isPresent() && active.get().role().equals(newRole.wire())) {
            // 同 role 幂等重放：noop 返回当前态（§6.5 成功列）；审计照落（AC-RBAC-16 全调用覆盖）
            auditWriter.insert(entry(tenantId, operatorId, targetUserId, appId,
                    AppMembershipAuditEntry.ACTION_UPSERT, oldRole, newRole.wire(), 200));
            return toView(active.get());
        }
        if (active.isPresent()) {
            memberships.updateRole(tenantId, appId, targetUserId, newRole.wire());
        } else if (memberships.findSoftDeletedId(tenantId, appId, targetUserId).isPresent()) {
            memberships.revive(tenantId, appId, targetUserId, newRole.wire());
        } else {
            memberships.insert(new AppMembership(UUID.randomUUID(), tenantId, appId, targetUserId,
                    newRole.wire(), now, now));
        }
        auditWriter.insert(entry(tenantId, operatorId, targetUserId, appId,
                AppMembershipAuditEntry.ACTION_UPSERT, oldRole, newRole.wire(), 200));
        // 写后重读权威状态（复活/变更时间戳以库为准；不依赖驱动返回行数推断）
        AppMembership fresh = memberships.findActiveByUserApp(tenantId, appId, targetUserId)
                .orElseThrow(() -> new IllegalStateException("membership upsert reported success but row missing"));
        return toView(fresh);
    }

    /**
     * #37 摘除（软删，裁决 2）：不存在或已摘除（含重复摘除第二次）统一 404，对齐 AC-OA-04 先例；
     * 不做幂等 noop（避免掩盖重复调用异常）。
     */
    @Transactional
    public UUID remove(UUID operatorId, UUID appId, UUID targetUserId) {
        UUID tenantId = TenantContext.tenantId();
        checkAppOrAudit(tenantId, operatorId, appId, targetUserId, AppMembershipAuditEntry.ACTION_REMOVE);
        Optional<AppMembership> active = memberships.findActiveByUserApp(tenantId, appId, targetUserId);
        if (active.isEmpty()) {
            auditRecorder.recordRejected(entry(tenantId, operatorId, targetUserId, appId,
                    AppMembershipAuditEntry.ACTION_REMOVE, null, null, 404));
            throw BusinessException.notFound();
        }
        memberships.softDelete(tenantId, appId, targetUserId);
        auditWriter.insert(entry(tenantId, operatorId, targetUserId, appId,
                AppMembershipAuditEntry.ACTION_REMOVE, active.get().role(), null, 200));
        return targetUserId;
    }

    /**
     * app 归属前置校验：跨租户/不存在统一 404（FK 前置，不依赖约束报错 500）；
     * 被拒 404 审计独立提交（AC-RBAC-16 含被拒操作）。
     */
    private void checkAppOrAudit(UUID tenantId, UUID operatorId, UUID appId, UUID targetUserId, String action) {
        try {
            appService.get(appId);
        } catch (BusinessException notFound) {
            auditRecorder.recordRejected(entry(tenantId, operatorId, targetUserId, appId, action,
                    null, null, 404));
            throw notFound;
        }
    }

    /**
     * #36 目标用户校验（裁决 3，Controller 前）：{userId} 必须是本租户 users 行；
     * 跨租户/不存在统一 404 逐字节无泄漏。被拒审计经 REQUIRES_NEW 独立提交
     * （本方法事务随后回滚，审计不可随之回滚——AC-RBAC-16）。
     */
    private void requireTenantUser(UUID tenantId, UUID appId, UUID targetUserId, String action, UUID operatorId) {
        Optional<AuthUser> target = users.findById(targetUserId);
        if (target.isEmpty() || !target.get().tenantId().equals(tenantId)) {
            auditRecorder.recordRejected(entry(tenantId, operatorId, targetUserId, appId, action, null, null, 404));
            throw BusinessException.notFound();
        }
    }

    private static AppMembershipAuditEntry entry(UUID tenantId, UUID operatorId, UUID targetUserId,
                                                 UUID appId, String action, String oldRole,
                                                 String newRole, int statusCode) {
        return new AppMembershipAuditEntry(tenantId, operatorId, targetUserId, appId, action,
                oldRole, newRole, TenantContext.requestId(), statusCode);
    }

    private static MemberView toView(AppMembership m) {
        return new MemberView(m.userId(), m.role(), m.createdAt(), m.updatedAt());
    }
}
