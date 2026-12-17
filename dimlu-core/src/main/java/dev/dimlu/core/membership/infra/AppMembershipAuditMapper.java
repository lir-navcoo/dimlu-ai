package dev.dimlu.core.membership.infra;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

/**
 * app_membership_audit 行操作（P4-SPEC-RBAC §3.7）：只增不改不删——仅继承 insert，
 * 无 UPDATE/DELETE 语句（AC-RBAC-16，C7 WriteAuditMapper 先例同款）。
 */
public interface AppMembershipAuditMapper extends BaseMapper<AppMembershipAuditDo> {
}
