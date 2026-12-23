package dev.dimlu.core.app.api;

import dev.dimlu.core.common.rbac.AppMembershipReader;
import dev.dimlu.core.common.rbac.RoleAuthorizer;
import dev.dimlu.core.membership.port.AppMembershipRepository;

/** P2-6 假阴性夹具：Controller 绕过 RoleAuthorizer 直接读 membership 并判定角色（应被门禁拦截）。 */
public class RoleEscapeController {
    private final AppMembershipRepository memberships;
    private final AppMembershipReader reader;

    public RoleEscapeController(AppMembershipRepository memberships, AppMembershipReader reader) {
        this.memberships = memberships;
        this.reader = reader;
    }

    public boolean mayEdit(java.util.UUID tenantId, java.util.UUID appId, java.util.UUID userId) {
        RoleAuthorizer.Role role = reader.find(tenantId, appId, userId).orElse(null);
        return role == RoleAuthorizer.Role.ADMIN || role == RoleAuthorizer.Role.EDITOR
                || Role.ofWire('admin') == role;
    }

    public long countMembers(java.util.UUID appId) {
        return memberships.listByApp(appId).size();
    }
}
