package dev.dimlu.core.common.rbac;
// SECURITY-WAIVER E08: 认证由认证拦截器承担（P2-SPEC-JWT §9）；授权由本类承担（P4-SPEC-RBAC §4.3）；
// mode=env 沿用 P1 §1.3 显式风险。本文件是全项目唯一角色判定与权限矩阵权威（§5.3 机械核查白名单）。

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import dev.dimlu.core.common.api.UnauthenticatedException;
import dev.dimlu.core.common.api.UnauthenticatedReason;
import dev.dimlu.core.common.config.AuthModeGuard;
import dev.dimlu.core.common.context.TenantContext;

/**
 * 【权限检查单点 —— P4-SPEC-RBAC §5（契约核心）】
 * 全项目只有本类判定角色与读取 membership（AppMembershipReader 点查）；Controller/Service
 * 只允许以权限点常量调用 require()，出现角色字面量或 membership 直查即 P1 违规（§5.3 门禁）。
 *
 * <p>形态边界（§5.2，两条永久边界的 RBAC 延伸）：权限 = 封闭权限点枚举 × 固定矩阵 ×
 * §3.4 单调取大规则。禁止权限表达式/策略引擎/运行时可变矩阵/按资源实例动态判定；
 * 判定输入只有三个：role claim（租户级）、membership（一次点查）、PermissionPoint 常量。
 *
 * <p>双模式（§7）：env 直通全权限（不查 membership、不读 claim，全部端点与批次 4 逐字节
 * 一致）；key 态直通（授权边界 = C7 开放面圈定本身，机器主体无角色）；jwt 用户态强制矩阵。
 * 非用户态分派收敛在本类内部（§5.1）。
 */
@Component
public class RoleAuthorizer {

    private final AuthModeGuard authModeGuard;
    private final AppMembershipReader membershipReader;

    public RoleAuthorizer(AuthModeGuard authModeGuard, AppMembershipReader membershipReader) {
        this.authModeGuard = authModeGuard;
        this.membershipReader = membershipReader;
    }

    /** 角色三值封闭（租户级与 app 级同值集，两轴一套矩阵，§3.4）。wire 值 = 小写字面量。 */
    public enum Role {
        ADMIN("admin"), EDITOR("editor"), VIEWER("viewer");

        private final String wire;

        Role(String wire) { this.wire = wire; }

        /** wire 值；claim 校验（JwtCodec）与 membership CHECK 同源此三值。 */
        public String wire() { return wire; }

        /** wire -> 枚举；非法值返回 empty（调用方决定 400/401 语义，本类不做 HTTP 决策）。 */
        public static Optional<Role> ofWire(String raw) {
            if (raw == null) return Optional.empty();
            for (Role r : values()) {
                if (r.wire.equals(raw)) return Optional.of(r);
            }
            return Optional.empty();
        }

        /** 单调取大（§3.4）：admin > editor > viewer；membership 只能升不能降，deny 不存在。 */
        static Role max(Role a, Role b) {
            if (a == null) return b;
            if (b == null) return a;
            return a.ordinal() <= b.ordinal() ? a : b;
        }
    }

    /** 权限点封闭枚举（19 个，§4.1 + P4-SPEC-INTEGRATION §6 + P4-SPEC-CONSOLE §4.3；
     * 新增须回对应 Spec 签发）。wire 值用于 403 data.permission。 */
    public enum PermissionPoint {
        APP_MANAGE("app:manage"),
        APP_READ("app:read"),
        DRAFT_WRITE("draft:write"),
        DRAFT_READ("draft:read"),
        REVISION_CREATE("revision:create"),
        RELEASE_PUBLISH("release:publish"),
        RELEASE_READ("release:read"),
        POINTER_READ("pointer:read"),
        POINTER_ACTIVATE("pointer:activate"),
        APIKEY_MANAGE("apikey:manage"),
        DATA_WRITE("data:write"),
        DATA_READ("data:read"),
        // P4-SPEC-CONSOLE §4.3：导出 = 批量外泄通道（一键全表），风险等级与逐页浏览不同，
        // 独立权限点让授权矩阵可精确收放（admin/editor 可导，viewer N）——矩阵 18→19
        DATA_EXPORT("data:export"),
        FLOW_RUN("flow:run"),
        FLOW_READ("flow:read"),
        WEBHOOK_MANAGE("webhook:manage"),
        USER_MANAGE("user:manage"),
        // P4-SPEC-INTEGRATION §6.1：连接管理面（app 域；read 三值 / manage admin only）
        CONNECTION_READ("connection:read"),
        CONNECTION_MANAGE("connection:manage");

        private final String wire;

        PermissionPoint(String wire) { this.wire = wire; }

        public String wire() { return wire; }
    }

    /**
     * 固定角色矩阵（§4.1，裁定值锁定：release:publish 含 editor；user:manage 仅 admin 且
     * 只按租户级判定——防自利升级，app 级 effective admin 无资格管理授权面）。
     */
    private static final Map<PermissionPoint, Set<Role>> MATRIX = buildMatrix();

    private static Map<PermissionPoint, Set<Role>> buildMatrix() {
        Map<PermissionPoint, Set<Role>> m = new EnumMap<>(PermissionPoint.class);
        m.put(PermissionPoint.APP_MANAGE, EnumSet.of(Role.ADMIN));
        m.put(PermissionPoint.APP_READ, EnumSet.of(Role.ADMIN, Role.EDITOR, Role.VIEWER));
        m.put(PermissionPoint.DRAFT_WRITE, EnumSet.of(Role.ADMIN, Role.EDITOR));
        m.put(PermissionPoint.DRAFT_READ, EnumSet.of(Role.ADMIN, Role.EDITOR, Role.VIEWER));
        m.put(PermissionPoint.REVISION_CREATE, EnumSet.of(Role.ADMIN, Role.EDITOR));
        m.put(PermissionPoint.RELEASE_PUBLISH, EnumSet.of(Role.ADMIN, Role.EDITOR));
        m.put(PermissionPoint.RELEASE_READ, EnumSet.of(Role.ADMIN, Role.EDITOR, Role.VIEWER));
        m.put(PermissionPoint.POINTER_READ, EnumSet.of(Role.ADMIN, Role.EDITOR, Role.VIEWER));
        m.put(PermissionPoint.POINTER_ACTIVATE, EnumSet.of(Role.ADMIN));
        m.put(PermissionPoint.APIKEY_MANAGE, EnumSet.of(Role.ADMIN));
        m.put(PermissionPoint.DATA_WRITE, EnumSet.of(Role.ADMIN, Role.EDITOR));
        m.put(PermissionPoint.DATA_READ, EnumSet.of(Role.ADMIN, Role.EDITOR, Role.VIEWER));
        // P4-SPEC-CONSOLE §4.3：data:export app 域 editor+（viewer 一键全表导出被否，AC-CN-18）
        m.put(PermissionPoint.DATA_EXPORT, EnumSet.of(Role.ADMIN, Role.EDITOR));
        m.put(PermissionPoint.FLOW_RUN, EnumSet.of(Role.ADMIN, Role.EDITOR));
        m.put(PermissionPoint.FLOW_READ, EnumSet.of(Role.ADMIN, Role.EDITOR, Role.VIEWER));
        m.put(PermissionPoint.WEBHOOK_MANAGE, EnumSet.of(Role.ADMIN));
        m.put(PermissionPoint.USER_MANAGE, EnumSet.of(Role.ADMIN));
        // P4-SPEC-INTEGRATION §6.1：connection:read 三值（编辑器起草 transport/流程依赖）；
        // connection:manage admin only（出站面 + secret 治理同级，对齐 webhook:manage 先例）
        m.put(PermissionPoint.CONNECTION_READ, EnumSet.of(Role.ADMIN, Role.EDITOR, Role.VIEWER));
        m.put(PermissionPoint.CONNECTION_MANAGE, EnumSet.of(Role.ADMIN));
        return java.util.Collections.unmodifiableMap(m);
    }

    /**
     * 租户级判定（无 appId 端点：#1/#12/#19/#21 与 #35–37）：只看 role claim（零查库）。
     * #35–37 user:manage 按租户级角色判定 = 防自利升级裁决（§3.6）——本方法不接受 appId，
     * 形态上排除 app 级 membership 参与，membership admin 无法繁殖授权面。
     */
    public void require(PermissionPoint point) {
        if (!mustEnforce()) {
            return; // env 直通 / key 态开放面（§7.1/§7.4），非用户态分派收敛在此
        }
        Role role = currentRole();
        if (!MATRIX.get(point).contains(role)) {
            throw new ForbiddenException(point.wire());
        }
    }

    /**
     * effective role 判定（带 {appId} 端点）：max(tenantRole, membershipRole)（§3.4）。
     * 租户级角色已满足时短路（ membership 不查询——点查每请求至多一次，§5.1）；
     * 不足时一次索引点查 app_membership，无行退化为租户级角色。
     */
    public void require(PermissionPoint point, UUID appId) {
        if (!mustEnforce()) {
            return;
        }
        Role tenantRole = currentRole();
        if (MATRIX.get(point).contains(tenantRole)) {
            return; // 下限保证已够（含租户 admin 全权），membership 无需存在
        }
        Role appRole = membershipReader.findActiveRole(
                        TenantContext.tenantId(), appId, TenantContext.userId())
                .orElse(null);
        Role effective = Role.max(tenantRole, appRole);
        if (!MATRIX.get(point).contains(effective)) {
            // 403 体不含角色名/membership 状态，只含权限点（§6.3 单形态，不区分缺失原因）
            throw new ForbiddenException(point.wire());
        }
    }

    /** 非用户态直通判定（§5.1：env 直通、key 态收敛在本类内部）。true = 需强制矩阵。 */
    private boolean mustEnforce() {
        if (authModeGuard.mode() == AuthModeGuard.Mode.ENV) {
            return false; // env 直通：不读 claim、不查 membership（AC-RBAC-11）
        }
        return !TenantContext.isApiKeyState(); // key 态：授权边界 = C7 开放面圈定（AC-RBAC-12）
    }

    /** 当前租户级角色（claim 来源，拦截器已校验）；jwt 用户态缺失 = 无效 token fail-closed。 */
    private static Role currentRole() {
        String raw = TenantContext.roleOrNull();
        Role role = Role.ofWire(raw).orElse(null);
        if (role == null) {
            // 防御分支：jwt 模式 role claim 恒经 JwtCodec 第六步校验；走到这里即语义不全的
            // 伪造/异常上下文——按 AC-RBAC-08 同语义 401，不降级为任何角色。
            throw new UnauthenticatedException(UnauthenticatedReason.INVALID_TOKEN);
        }
        return role;
    }
}
