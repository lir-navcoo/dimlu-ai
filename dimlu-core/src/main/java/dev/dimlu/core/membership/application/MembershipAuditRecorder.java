package dev.dimlu.core.membership.application;

import org.springframework.transaction.annotation.Transactional;

import dev.dimlu.core.membership.port.AppMembershipAuditEntry;
import dev.dimlu.core.membership.port.AppMembershipAuditWriter;

/**
 * 被拒操作（403/404）审计补记（P4-SPEC-RBAC §3.7/§6.5/AC-RBAC-16）：此时不存在可原子同行的
 * 业务写，审计行独立事务落库即满足「含被拒操作也落审计」。REQUIRES_NEW = 调用方事务存在时
 * 挂起外层独立提交（不被外层回滚吞掉——404 判定后即抛异常回滚外层），不存在时单行事务
 * 自身原子（C7 recordRejected 先例同构：业务事务已回滚，审计独立落库）。
 */
@org.springframework.stereotype.Service
public class MembershipAuditRecorder {

    private final AppMembershipAuditWriter writer;

    public MembershipAuditRecorder(AppMembershipAuditWriter writer) {
        this.writer = writer;
    }

    /** 被拒操作补记：REQUIRES_NEW 独立提交。 */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void recordRejected(AppMembershipAuditEntry entry) {
        writer.insert(entry);
    }
}
