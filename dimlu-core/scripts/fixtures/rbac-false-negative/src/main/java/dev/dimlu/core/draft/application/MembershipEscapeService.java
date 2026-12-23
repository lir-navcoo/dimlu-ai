package dev.dimlu.core.draft.application;

import dev.dimlu.core.common.rbac.RoleAuthorizer;
import dev.dimlu.core.membership.port.AppMembershipRepository;

/** P2-6 假阴性夹具：Service 直接注入仓储并用单引号角色字面量绕过权限单点（应被门禁拦截）。 */
public class MembershipEscapeService {
    private final AppMembershipRepository memberships;

    public MembershipEscapeService(AppMembershipRepository memberships) {
        this.memberships = memberships;
    }

    public boolean isViewer(RoleAuthorizer.Role role) {
        return role == RoleAuthorizer.Role.VIEWER || Role.ofWire('viewer') == role;
    }
}
