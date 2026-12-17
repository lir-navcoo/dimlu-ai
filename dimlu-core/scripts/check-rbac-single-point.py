#!/usr/bin/env python3
# RBAC 单点机械核查（P4-SPEC-RBAC §5.3 门禁增量；随批次 5 交付）。
# 规则 1：角色字面量（admin/editor/viewer 作字符串）在 src/main/java 只允许出现在白名单文件。
# 规则 2：app_membership 引用面只允许出现在白名单（RoleAuthorizer 单点读 + membership 模块存储/写面
#         + TenantLineConfig 隔离登记）——逃逸出白名单 = 权限逻辑分叉，E09 同级违规。
# 规则 3：PermissionPoint/Role 引用面（require 调用形态 = 权限点常量，Controller 允许；
#         角色字面量比较才违规，规则 1 已覆盖）。
# 用法：python scripts/check-rbac-single-point.py   （在 dimlu-core 目录下执行）
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

# 规则 1 白名单（§5.3：RoleAuthorizer 及其枚举定义单文件 + JwtCodec claim 校验；
# 其余命中均为既有非角色语义——ReservedAppKey 的保留词登记为例外）。
ROLE_LITERAL_FILES = {
    "src/main/java/dev/dimlu/core/common/rbac/RoleAuthorizer.java",
    "src/main/java/dev/dimlu/core/auth/application/JwtCodec.java",
    "src/main/java/dev/dimlu/core/app/domain/ReservedAppKey.java",  # 保留词例外（非角色语义，E05 既有）
}
ROLE_LITERAL = re.compile(r'"(admin|editor|viewer)"')

# 规则 2 白名单（§5.3 例外登记：存储 DO/Mapper、隔离登记、单点读、写面单点）。
MEMBERSHIP_FILES = {
    "src/main/java/dev/dimlu/core/common/rbac/RoleAuthorizer.java",
    "src/main/java/dev/dimlu/core/common/rbac/AppMembershipReader.java",
    "src/main/java/dev/dimlu/core/infra/config/TenantLineConfig.java",
    "src/main/java/dev/dimlu/core/membership/infra/AppMembershipDo.java",
    "src/main/java/dev/dimlu/core/membership/infra/AppMembershipAuditDo.java",
    "src/main/java/dev/dimlu/core/membership/infra/AppMembershipMapper.java",
    "src/main/java/dev/dimlu/core/membership/infra/AppMembershipAuditMapper.java",
    "src/main/resources/mapper/AppMembershipMapper.xml",
}


def main() -> int:
    violations = []
    java_files = list((ROOT / "src" / "main" / "java").rglob("*.java"))
    xml_files = list((ROOT / "src" / "main" / "resources" / "mapper").rglob("*.xml"))
    for f in java_files + xml_files:
        rel = f.relative_to(ROOT).as_posix()
        text = f.read_text(encoding="utf-8", errors="replace")
        if rel not in ROLE_LITERAL_FILES and ROLE_LITERAL.search(text):
            for i, line in enumerate(text.splitlines(), 1):
                if ROLE_LITERAL.search(line):
                    violations.append(f"ROLE-LITERAL {rel}:{i} {line.strip()[:100]}")
        if "app_membership" in text and rel not in MEMBERSHIP_FILES:
            for i, line in enumerate(text.splitlines(), 1):
                if "app_membership" in line:
                    violations.append(f"MEMBERSHIP-ESCAPE {rel}:{i} {line.strip()[:100]}")
    if violations:
        print("RBAC single-point check FAIL:")
        for v in violations:
            print("  " + v)
        return 1
    print("RBAC single-point check OK: role literals and app_membership references confined to whitelist.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
