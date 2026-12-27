#!/usr/bin/env python3
"""将 C5 主密钥（及可选签名/JWT 密钥）离线封存到独立介质，避免与密文备份同域。

用法（插入 U 盘后）：
  python dimlu-core/scripts/backup/escrow-master-key.py --out E:/dimlu-offline-keys
  python dimlu-core/scripts/backup/escrow-master-key.py --out E:/dimlu-offline-keys --check

安全约束：
- --out 必填，且拒绝指向仓库目录或 outputs/backup*（评审 D-05：不得与密文备份同域）。
- 只输出密钥行与 SHA-256 指纹，不在终端打印密钥明文；不自动删除任何既有文件。
- 写盘后收紧权限：POSIX chmod 600；Windows icacls 仅保留当前用户。
"""
import argparse
import hashlib
import os
import re
import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path

CORE_KEYS = ("DIMLU_C2_CREDENTIALS_MASTER_KEY",)
EXTRA_KEYS = (
    "DIMLU_P1_SIGNING_SECRET",
    "DIMLU_P1_SIGNING_ACTIVE_KID",
    "DIMLU_P2_JWT_SECRET",
    "DIMLU_RUSTFS_SECRET_KEY",
)
REPO_ROOT = Path(__file__).resolve().parents[3]
ENV_FILE = REPO_ROOT / "dimlu-core" / ".env"


def read_env(path: Path) -> dict[str, str]:
    out: dict[str, str] = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        s = line.strip()
        if not s or s.startswith("#") or "=" not in s:
            continue
        k, v = s.split("=", 1)
        out[k.strip()] = v.strip()
    return out


def validate_out(out: Path) -> Path:
    out = out.resolve()
    try:
        out.relative_to(REPO_ROOT.resolve())
    except ValueError:
        pass
    else:
        raise SystemExit(f"拒绝输出：{out} 位于仓库内，必须与密文备份异域（D-05）。")
    low = str(out).replace("\\", "/").lower()
    if "/outputs/backup" in low or low.endswith("/outputs/backup-log"):
        raise SystemExit(f"拒绝输出：{out} 属于密文备份域（D-05）。")
    return out


def restrict_acl(path: Path) -> None:
    if os.name == "nt":
        user = os.environ.get("USERNAME") or os.environ.get("USER")
        if user:
            subprocess.run(["icacls", str(path), "/inheritance:r", "/grant:r", f"{user}:F"],
                           capture_output=True, check=False)
    else:
        os.chmod(path, 0o600)


def digest(value: str) -> str:
    return hashlib.sha256(value.encode("utf-8")).hexdigest()[:16]


def main() -> int:
    ap = argparse.ArgumentParser(description="C5 主密钥离线封存")
    ap.add_argument("--out", required=True, help="离线介质目录（不得在仓库或备份域内）")
    ap.add_argument("--all-secrets", action="store_true", help="同时封存签名/JWT/RustFS 密钥")
    ap.add_argument("--env", default=str(ENV_FILE), help="源 .env 路径")
    ap.add_argument("--check", action="store_true", help="仅校验离线副本与 .env 一致（输出指纹）")
    args = ap.parse_args()

    env_path = Path(args.env).resolve()
    if not env_path.is_file():
        raise SystemExit(f"源 .env 不存在：{env_path}")
    values = read_env(env_path)
    keys = CORE_KEYS + (EXTRA_KEYS if args.all_secrets else ())
    missing = [k for k in keys if not values.get(k)]
    if missing:
        raise SystemExit("缺少密钥项：" + ", ".join(missing))

    out_dir = validate_out(Path(args.out))
    out_dir.mkdir(parents=True, exist_ok=True)
    stamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    target = out_dir / f"dimlu-master-key-escrow-{stamp}.env"

    if args.check:
        candidates = sorted(out_dir.glob("dimlu-master-key-escrow-*.env"), reverse=True)
        if not candidates:
            raise SystemExit(f"离线目录无封存文件：{out_dir}")
        escrow = read_env(candidates[0])
        for k in keys:
            if escrow.get(k) != values.get(k):
                raise SystemExit(f"校验失败：{k} 与 .env 不一致（{candidates[0].name}）")
        print(f"校验通过：{candidates[0].name}，{len(keys)} 项一致")
        for k in keys:
            print(f"  {k} sha256[:16]={digest(values[k])}")
        return 0

    lines = [
        "# Dimlu 离线密钥封存——纸质保险柜 / 独立密码管理器保管，禁止与密文备份同域",
        f"# created_utc={stamp} source={env_path.name}",
        "# 本文件权限已收紧；如删除仓库内 outputs/backup-log/master-key-backup.env 请先确认本封存校验通过",
    ]
    for k in keys:
        lines.append(f"{k}={values[k]}")
        print(f"  封存 {k} sha256[:16]={digest(values[k])}")
    target.write_text("\n".join(lines) + "\n", encoding="utf-8")
    restrict_acl(target)
    print(f"已写入离线介质：{target}")
    print("下一步：运行 --check 校验后，再手工移除同域副本 outputs/backup-log/master-key-backup.env")
    return 0


if __name__ == "__main__":
    sys.exit(main())
