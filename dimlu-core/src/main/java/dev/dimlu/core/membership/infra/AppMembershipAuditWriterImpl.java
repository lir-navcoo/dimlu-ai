package dev.dimlu.core.membership.infra;

import org.springframework.stereotype.Component;

import dev.dimlu.core.membership.port.AppMembershipAuditEntry;
import dev.dimlu.core.membership.port.AppMembershipAuditWriter;

/** 审计落库端口实现：只增不改不删（仅 insert；tenant_id 写入方显式携带，§3.7 豁免先例）。 */
@Component
public class AppMembershipAuditWriterImpl implements AppMembershipAuditWriter {

    private final AppMembershipAuditMapper mapper;

    public AppMembershipAuditWriterImpl(AppMembershipAuditMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public void insert(AppMembershipAuditEntry e) {
        AppMembershipAuditDo d = new AppMembershipAuditDo();
        d.setTenantId(e.tenantId());
        d.setOperatorId(e.operatorId());
        d.setTargetUserId(e.targetUserId());
        d.setAppId(e.appId());
        d.setAction(e.action());
        d.setOldRole(e.oldRole());
        d.setNewRole(e.newRole());
        d.setRequestId(e.requestId());
        d.setStatusCode(e.statusCode());
        d.setCreatedAt(java.time.Instant.now());
        mapper.insert(d);
    }
}
