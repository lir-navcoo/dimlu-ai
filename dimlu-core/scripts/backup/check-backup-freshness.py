#!/usr/bin/env python3
"""备份新鲜度告警检查（D-04 / RPO<=5min 兜底，纯标准库）。

读取 scheduled-backup.sh 的成功锚点 `.last-success` 与最近产物 mtime：
- 超过 --max-age 秒（默认 600 = 2×RPO）即视为备份断档，退出 1；
- 供任务计划/Webhook 告警或人工巡检调用，不代替真实恢复演练。

用法: python3 check-backup-freshness.py [--dir DIR] [--max-age SEC] [--json]
退出码: 0 新鲜 / 1 过期或缺失 / 2 参数错误
"""
from __future__ import annotations

import argparse
import json
import sys
import time
from pathlib import Path

DEFAULT_DIR = Path(__file__).resolve().parents[3] / "outputs" / "backup"


def check(backup_dir: Path, max_age: float, now: float | None = None) -> dict:
    now = time.time() if now is None else now
    marker = backup_dir / ".last-success"
    reasons: list[str] = []
    details: dict[str, object] = {"dir": str(backup_dir), "max_age_s": max_age}

    if not marker.is_file():
        reasons.append("missing_success_marker")
        details["marker_age_s"] = None
    else:
        age = now - marker.stat().st_mtime
        details["marker_age_s"] = round(age, 2)
        if age > max_age:
            reasons.append("stale_success_marker")

    for label, pattern in (("pg_dump", "base-*.dump"), ("rustfs", "rustfs-*.tar.gz")):
        files = sorted(backup_dir.glob(pattern), key=lambda p: p.stat().st_mtime, reverse=True)
        if not files:
            reasons.append(f"missing_{label}")
            details[f"{label}_age_s"] = None
            continue
        age = now - files[0].stat().st_mtime
        details[f"{label}_age_s"] = round(age, 2)
        if age > max_age:
            reasons.append(f"stale_{label}")

    return {
        "ok": not reasons,
        "reasons": reasons,
        "details": details,
        "message": ("[OK] backup fresh " + json.dumps(details, ensure_ascii=False)) if not reasons
                   else ("[ALERT] backup stale/missing: " + ",".join(reasons) + " "
                         + json.dumps(details, ensure_ascii=False)),
    }


def main(argv: list[str]) -> int:
    ap = argparse.ArgumentParser(description="Dimlu 备份新鲜度告警检查")
    ap.add_argument("--dir", type=Path, default=DEFAULT_DIR, help="备份目录")
    ap.add_argument("--max-age", type=float, default=600.0, help="允许的最大年龄（秒，默认 600=2×RPO）")
    ap.add_argument("--json", action="store_true", help="输出 JSON")
    args = ap.parse_args(argv)
    if args.max_age <= 0:
        print("--max-age 必须 > 0", file=sys.stderr)
        return 2
    result = check(args.dir, args.max_age)
    print(json.dumps(result, ensure_ascii=False) if args.json else result["message"])
    return 0 if result["ok"] else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
