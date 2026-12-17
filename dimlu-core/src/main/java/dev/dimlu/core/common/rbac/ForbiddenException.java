package dev.dimlu.core.common.rbac;

import java.util.Map;

import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.api.ErrorCode;

/**
 * 403 FORBIDDEN（P4-SPEC-RBAC §5.1/§6.3）：已认证用户态请求，但 effective role 不含
 * 所需权限点（租户级角色不足或 membership 不足共用一码一形态——区分即向主体泄露
 * membership 存在性，契约明令不做）。data 恒为 {permission}，不含角色名与
 * membership 状态；继承 BusinessException 由 GlobalExceptionHandler 统一归一化。
 */
public class ForbiddenException extends BusinessException {

    private final String permission;

    public ForbiddenException(String permission) {
        super(ErrorCode.FORBIDDEN, ErrorCode.FORBIDDEN.defaultMessage(), Map.of("permission", permission));
        this.permission = permission;
    }

    public String permission() {
        return permission;
    }
}
