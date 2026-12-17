package dev.dimlu.core.membership.port;

/** 审计落库端口：只增不改不删（仅 insert；无 UPDATE/DELETE 代码路径，AC-RBAC-16）。 */
public interface AppMembershipAuditWriter {

    /** 落一行审计；调用方保证处于目标事务边界内（成功路径同事务 / 被拒路径独立事务）。 */
    void insert(AppMembershipAuditEntry entry);
}
