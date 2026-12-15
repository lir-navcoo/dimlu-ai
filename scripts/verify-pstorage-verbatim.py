"""逐字搬移校验：HEAD 版 project-storage.ts 与拆分后 4 模块做归一化行多重集对比。
归一化：剔除 import/export-from 语句、可见性修饰符（private/protected/declare）、
extends 子句、类名重命名、空行与纯注释差异保留（注释必须原样保留，故参与对比）。
"""
import re
import subprocess
import sys
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PKG = ROOT / "packages" / "editor"
NEW_FILES = [
    "project-storage-types.ts",
    "project-storage-legacy.ts",
    "project-storage-local.ts",
    "project-storage-remote.ts",
]

IMPORT_BLOCK = re.compile(r"^(import|export)\s[\s\S]*?from\s+['\"][^'\"]+['\"];", re.M)


def strip_imports(text: str) -> str:
    return IMPORT_BLOCK.sub("", text)


def normalize(text: str) -> Counter:
    text = strip_imports(text)
    text = text.replace("extends ProjectStorageCore", "")
    text = text.replace("ProjectStorageCore", "ProjectStorage")
    out = []
    for line in text.splitlines():
        line = re.sub(r"\bprivate\s+", "", line)
        line = re.sub(r"\bprotected\s+declare\s+", "", line)
        line = re.sub(r"\bprotected\s+", "", line)
        line = re.sub(r"\bexport\s+", "", line)
        line = re.sub(r"\s+", " ", line).strip()
        if line:
            out.append(line)
    return Counter(out)


def main() -> int:
    head = subprocess.run(
        ["git", "show", "HEAD:packages/editor/project-storage.ts"],
        capture_output=True, text=True, check=True,
    ).stdout
    head_lines = Counter()
    for chunk in strip_imports(head).splitlines():
        pass
    # HEAD 版自身含对 draft-remote 的 re-export（L11-17），barrel 中同样存在，直接剔除后对比。
    old = normalize(head)
    new = Counter()
    for name in NEW_FILES:
        new += normalize((PKG / name).read_text(encoding="utf-8"))

    missing = old - new  # 原文件有、新模块没有的行
    extra = new - old    # 新模块有、原文件没有的行
    # 设计允许的唯一新增：基类两处 protected declare 反向调用声明（含注释）+ @internal 注释 + 双类体多出的右括号。
    allowed_prefixes = (
        "isRemoteDraftPublishable: ",
        "saveRemote: ",
        "// 反向调用点",
        "/** @internal",
        "}",
        "class ProjectStorage {",  # 拆分为基类 + 子类，类声明行多一条
    )
    expected_extra = Counter()
    unexpected_extra = Counter()
    for line, n in extra.items():
        (expected_extra if line.startswith(allowed_prefixes) else unexpected_extra)[line] += n
    status = "PASS"
    if missing or unexpected_extra:
        status = "FAIL"
    print(f"verbatim-migration check: {status}")
    print(f"original normalized lines: {sum(old.values())}, new modules: {sum(new.values())}")
    if missing:
        print("--- missing in new modules ---")
        for line, n in sorted(missing.items()):
            print(f"  x{n}: {line}")
    if expected_extra:
        print("--- expected extras (declare / @internal / class brace) ---")
        for line, n in sorted(expected_extra.items()):
            print(f"  x{n}: {line}")
    if unexpected_extra:
        print("--- unexpected extras ---")
        for line, n in sorted(unexpected_extra.items()):
            print(f"  x{n}: {line}")
    return 0 if status == "PASS" else 1


if __name__ == "__main__":
    sys.exit(main())
