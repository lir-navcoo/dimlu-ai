#!/usr/bin/env python3
# RBAC 单点机械核查（P4-SPEC-RBAC §5.3 门禁增量；P2-6 覆盖盲点修复）。
# 规则 1：角色字面量（admin/editor/viewer 双引号、单引号）及 Role.ADMIN/EDITOR/VIEWER 枚举引用
#         在 src/main/java 只允许出现在白名单文件（RoleAuthorizer 单点 + JwtCodec + ReservedAppKey 例外）。
# 规则 2：membership 读面引用只允许出现在白名单：
#         - 下划线表名 app_membership（SQL/配置）；
#         - 驼峰类 AppMembershipRepository / AppMembershipReader（含 Impl）import 与调用：
#           除 RoleAuthorizer 与 membership 模块外一律禁止（Controller/Service 直读仓储 = 权限分叉，E09 同级）。
# 注释（Java //、/* */ 与 XML <!-- -->）在匹配前置空但保留行号，避免文档描述触发误报。
# 用法：python scripts/check-rbac-single-point.py [--root <module-root>]
import argparse
import re
import sys
from pathlib import Path

DEFAULT_ROOT = Path(__file__).resolve().parent.parent

# 规则 1 白名单（§5.3：RoleAuthorizer 及其枚举定义单文件 + JwtCodec claim 校验；
# 其余命中均为既有非角色语义——ReservedAppKey 的保留词登记为例外）。
ROLE_LITERAL_FILES = {
    "src/main/java/dev/dimlu/core/common/rbac/RoleAuthorizer.java",
    "src/main/java/dev/dimlu/core/auth/application/JwtCodec.java",
    "src/main/java/dev/dimlu/core/app/domain/ReservedAppKey.java",  # 保留词例外（非角色语义，E05 既有）
}
ROLE_QUOTED = re.compile(r'"(admin|editor|viewer)"|\'(admin|editor|viewer)\'')
ROLE_ENUM = re.compile(r"\b(?:RoleAuthorizer\.)?Role\.(ADMIN|EDITOR|VIEWER)\b")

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
MEMBERSHIP_PREFIXES = (
    "src/main/java/dev/dimlu/core/membership/",  # membership 模块（port/application/infra）整体白名单
)
MEMBERSHIP_CAMEL = re.compile(r"\bAppMembership(?:Repository|Reader)(?:Impl)?\b")
MEMBERSHIP_TABLE = "app_membership"


def strip_comments(text: str) -> str:
    """把注释字符替换为空格（保留换行与行列位置），不触碰字符串字面量。"""
    chars = list(text)
    n = len(chars)
    i = 0
    in_str = None
    while i < n:
        c = chars[i]
        if in_str is not None:
            if c == "\\":
                i += 2
                continue
            if c == in_str:
                in_str = None
            i += 1
            continue
        if c in ('"', "'"):
            in_str = c
            i += 1
            continue
        end = -1
        if text.startswith("<!--", i):
            end = text.find("-->", i + 4)
            end = n if end < 0 else end + 3
        elif text.startswith("//", i):
            end = text.find("\n", i + 2)
            end = n if end < 0 else end
        elif text.startswith("/*", i):
            end = text.find("*/", i + 2)
            end = n if end < 0 else end + 2
        if end >= 0:
            for j in range(i, end):
                if chars[j] != "\n":
                    chars[j] = " "
            i = end
            continue
        i += 1
    return "".join(chars)


def membership_allowed(rel: str) -> bool:
    return rel in MEMBERSHIP_FILES or rel.startswith(MEMBERSHIP_PREFIXES)


def main() -> int:
    parser = argparse.ArgumentParser(description="RBAC 单点机械核查")
    parser.add_argument("--root", type=Path, default=DEFAULT_ROOT,
                        help="待核查模块根目录（默认脚本上一级）；假阴性夹具用此参数指向独立目录")
    args = parser.parse_args()
    root = args.root.resolve()

    violations = []
    java_files = list((root / "src" / "main" / "java").rglob("*.java"))
    xml_files = list((root / "src" / "main" / "resources" / "mapper").rglob("*.xml"))
    for f in java_files + xml_files:
        rel = f.relative_to(root).as_posix()
        code = strip_comments(f.read_text(encoding="utf-8", errors="replace"))
        lines = code.splitlines()
        role_ok = rel in ROLE_LITERAL_FILES
        membership_ok = membership_allowed(rel)
        for i, line in enumerate(lines, 1):
            if not role_ok:
                if ROLE_QUOTED.search(line):
                    violations.append(f"ROLE-LITERAL {rel}:{i} {line.strip()[:100]}")
                if ROLE_ENUM.search(line):
                    violations.append(f"ROLE-ENUM {rel}:{i} {line.strip()[:100]}")
            if not membership_ok:
                if MEMBERSHIP_CAMEL.search(line) or MEMBERSHIP_TABLE in line:
                    violations.append(f"MEMBERSHIP-ESCAPE {rel}:{i} {line.strip()[:100]}")
    if violations:
        print("RBAC single-point check FAIL:")
        for v in violations:
            print("  " + v)
        return 1
    print(f"RBAC single-point check OK ({root}): role literals/enums and membership references confined to whitelist.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
