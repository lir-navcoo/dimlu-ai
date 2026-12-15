#!/usr/bin/env python3
"""规格一致性检查 —— S01–S10（纯标准库）。

解决的问题：多智能体最常见的失败模式不是「模型笨」，是**没按规格做**（占 15.7%）。
我们有 PRD、有门禁，但一直没有东西能回答：**交付的东西和 Spec 说的是不是一回事？**

做法：要求 Spec 里每条「必做」都带一个「证据」标识（路由/表名/字段/页面路径），
然后在代码里搜这个标识。搜到 = 有证据；搜不到 = **证据不足**（不是「没实现」，
我们只能证明"没找到"，不能证明"没做"）。

用法:
    python3 spec_check.py --init         生成 SPEC.md 模板
    python3 spec_check.py                检查
    python3 spec_check.py -f PRD.md
    python3 spec_check.py --json

退出码: 0 通过 / 1 不通过 / 2 参数错误 / 3 没有 Spec（未进入开发阶段）
"""
from __future__ import annotations

import json
import re
import sys
from pathlib import Path

CANDS = ["SPEC.md", "docs/SPEC.md", "docs/specs/P1-SPEC.md", "PRD.md", "docs/PRD.md", "spec.md"]
CODE_EXT = {".ts", ".tsx", ".js", ".jsx", ".vue", ".svelte", ".py", ".go",
            ".java", ".rb", ".php", ".sql", ".html", ".prisma"}
SKIP = {"node_modules", ".git", "dist", "build", ".next", ".nuxt", "vendor",
        "coverage", ".visual"}
SKIP_PATHS = {"scripts/gates", "docs", "evidence", "outputs"}
MIN_HIT = 0.8
SELF_NAMES = {"spec_check.py", "gates_engineering.py", "gates.py", "measure_check.py",
              "selftest.py", "visual_diff.py", "research_brief_check.py",
              "question_bank_check.py", "design_choice_check.py", "backup_check.py"}
P1_AC = re.compile(r"^\s*-\s*\[([ xX])\]\s*\*\*(AC-(\d{2}))\*\*.*?（证据：(.+?)）")
P1_AC_IDS = {f"AC-{n:02d}" for n in range(1, 27)}
P1_BEHAVIOR_AC = {f"AC-{n:02d}" for n in range(1, 27)}


def find_root(explicit=None):
    if explicit:
        return Path(explicit).expanduser().resolve()

    # ── 专家包内部运行时不要越界向上爬 ──
    # 实测：装到 ~/.workbuddy/plugins/... 后，向上找根会命中 App 目录（含 app/），
    # 随后 rglob 整个应用目录 → 60 秒超时。撞到包边界或应用目录就直接用 cwd。
    _OVERRUN = {"plugins", "marketplaces", "marketplace", ".workbuddy", ".codebuddy",
                "extensions", "skills", "cache"}
    try:
        _parents = Path(__file__).resolve().parents
    except Exception:
        _parents = []
    if any((_b / ".codebuddy-plugin").is_dir() or _b.name in _OVERRUN for _b in _parents):
        return Path.cwd()

    def looks(p: Path) -> bool:
        return ((p / "package.json").exists() or (p / "pyproject.toml").exists()
                or (p / "go.mod").exists() or (p / "app").is_dir()
                or (p / "src").is_dir() or (p / "server").is_dir()
                or (p / "PROJECT_STATE.md").exists() or (p / "SPEC.md").exists())

    # 优先当前工作目录：脚本可能装在专家包里，从脚本位置向上找会扫到用户主目录
    cwd = Path.cwd()
    if looks(cwd):
        return cwd

    here = Path(__file__).resolve()
    home = Path.home().resolve()
    for base in [here.parent, *here.parents[1:]]:
        if base == home or base.parent == base or len(base.parts) <= 2:
            break
        if looks(base):
            return base
    return cwd


def sections(text: str) -> dict[str, str]:
    out, cur, buf = {}, None, []
    for line in text.splitlines():
        m = re.match(r"^#{2,6}\s+(.+)$", line)
        if m:
            if cur:
                out[cur] = "\n".join(buf)
            cur, buf = m.group(1).strip(), []
        elif cur:
            buf.append(line)
    if cur:
        out[cur] = "\n".join(buf)
    return out


MUST = re.compile(r"^-\s*\[[ xX]\]\s*(.+?)\s*[（(]\s*证据\s*[:：]\s*(.+?)\s*[）)]")
TODO = re.compile(r"^-\s+(.+)$")


def norm_evidence(e: str) -> list[dict]:
    """把证据拆成可匹配的单元。

    「PATCH /api/orders」不能退化成「/api/orders」——那样和 POST /api/orders 无法区分，
    会把缺失的接口判成存在。方法必须参与匹配。
    """
    out = []
    for part in re.split(r"[、,，]|或", e):
        p = part.strip().strip("`'\"")
        m = re.match(r"(?i)^(GET|POST|PUT|PATCH|DELETE|HEAD|OPTIONS)\s+(\S.*)$", p)
        if m:
            out.append({"kind": "route", "method": m.group(1).upper(), "path": m.group(2).strip()})
            continue
        p = re.sub(r"(表|字段|页面|路由|接口|函数|组件)$", "", p).strip().strip("`'\"")
        if len(p) >= 4 or "_" in p:
            out.append({"kind": "str", "value": p})
    return out


def evidence_found(tok: dict, code: str) -> str | None:
    if tok["kind"] == "str":
        return tok["value"] if tok["value"].lower() in code.lower() else None
    m, path = tok["method"], tok["path"]
    # 方法在前（fetch/axios/装饰器）或方法在后（router.patch("/x") 的 .patch 在前，也算）
    pats = [
        rf"(?i)\b{m}\b[^\n]{{0,120}}{re.escape(path)}",
        rf"(?i){re.escape(path)}[^\n]{{0,80}}\b{m}\b",
        rf"(?i)\.{m.lower()}\s*\([^\n]{{0,80}}{re.escape(path)}",
    ]
    for pat in pats:
        mm = re.search(pat, code)
        if mm:
            return f"{m} {path}"
    return None


def is_p1_spec(path: Path) -> bool:
    return path.name == "P1-SPEC.md" and "docs" in path.parts and "specs" in path.parts


def is_generated_evidence(p: Path) -> bool:
    """Generated build bundles in evidence snapshots are not executable acceptance evidence."""
    parts = set(p.parts)
    return "dist" in parts or p.name.startswith("editor.api-")


def collect_behavior_evidence(root: Path) -> dict[str, list[str]]:
    """Collect executable evidence only; source symbols and Spec text do not count."""
    found: dict[str, list[str]] = {key: [] for key in P1_BEHAVIOR_AC}
    roots = (root / "evidence", root / "outputs", root / "dimlu-core" / "src" / "test",
             root / "dimlu-core" / "src" / "integrationTest", root / "src" / "__tests__")
    for base in roots:
        if not base.exists():
            continue
        for p in base.rglob("*"):
            if not p.is_file() or p.suffix.lower() not in {".log", ".txt", ".md", ".json", ".java", ".ts", ".tsx", ".js"}:
                continue
            if is_generated_evidence(p):
                continue
            try:
                text = p.read_text("utf-8")
            except Exception:
                continue
            rel = str(p.relative_to(root))
            for ac in P1_BEHAVIOR_AC:
                marker = re.compile(rf"(?i)(?:\b{ac}\b|\btest(?:case)?[-_ ]?{ac.split('-')[1]}\b)")
                assertion = re.search(r"(?i)(assert|expect|should|status|http|exit|passed|fail|conflict|response)", text)
                if marker.search(text) and assertion:
                    found[ac].append(rel)
    return found


def check_p1_acceptance(path: Path, root: Path, text: str) -> tuple[list[str], dict]:
    rows = []
    for line_no, line in enumerate(text.splitlines(), 1):
        if "**AC-" in line and line.lstrip().startswith("-"):
            match = P1_AC.match(line)
            if match:
                rows.append((match.group(2), line_no, match.group(4).strip(), line))
            else:
                rows.append(("<malformed>", line_no, "", line))
    by_id: dict[str, list[tuple[int, str, str]]] = {}
    for ac, line_no, evidence, raw in rows:
        by_id.setdefault(ac, []).append((line_no, evidence, raw))
    failures = []
    missing = sorted(P1_AC_IDS - set(by_id))
    duplicate = sorted(ac for ac, vals in by_id.items() if len(vals) != 1)
    unknown = sorted(set(by_id) - P1_AC_IDS)
    malformed = sum(1 for ac, _, _, _ in rows if ac == "<malformed>")
    if missing:
        failures.append("P1 AC 缺失：" + ", ".join(missing))
    if duplicate:
        failures.append("P1 AC 重复：" + ", ".join(duplicate))
    if unknown:
        failures.append("P1 AC 未知编号：" + ", ".join(unknown))
    if malformed:
        failures.append(f"P1 AC 格式错误：{malformed} 条必须包含证据标记")

    behavior = collect_behavior_evidence(root)
    behavior_hits = {ac: files for ac, files in behavior.items() if files}
    behavior_miss = sorted(P1_BEHAVIOR_AC - set(behavior_hits))
    result = {"total": len(rows), "expected": len(P1_AC_IDS), "behavior": sorted(P1_BEHAVIOR_AC),
              "behavior_hits": behavior_hits, "behavior_misses": behavior_miss,
              "missing": missing, "duplicate": duplicate, "unknown": unknown}
    return failures, result


def collect_code(root: Path) -> tuple[str, dict[str, str]]:
    blob, per_file = [], {}
    self_name = Path(__file__).name
    for p in root.rglob("*"):
        if p.suffix not in CODE_EXT or not p.is_file():
            continue
        rel = p.relative_to(root).as_posix()
        if SKIP & set(p.parts) or any(rel == x or rel.startswith(x + "/") for x in SKIP_PATHS):
            continue
        # 检查器把自己检出来过一次：字符串常量里的关键字会命中自己
        if p.name == self_name or p.name in SELF_NAMES:
            continue
        try:
            t = p.read_text("utf-8", errors="ignore")
        except Exception:
            continue
        per_file[str(p.relative_to(root))] = t
        blob.append(t)
    return "\n".join(blob), per_file


def main(argv):
    if "--init" in argv:
        root = find_root(argv[argv.index("--root") + 1] if "--root" in argv else None)
        dst = root / "SPEC.md"
        src = Path(__file__).resolve().parent.parent / "spec" / "SPEC.md"
        if dst.exists():
            print(f"{dst} 已存在，未覆盖。")
            return 0
        if not src.exists():
            print(f"[缺少模板] {src}")
            return 2
        dst.write_text(src.read_text("utf-8"), encoding="utf-8")
        print(f"已生成 {dst}。填完后跑：python3 scripts/gates/spec_check.py")
        return 0

    root = find_root(argv[argv.index("--root") + 1] if "--root" in argv else None)
    if not root.is_dir():
        print(f"[根目录错误] 项目根不存在或不是目录：{root}")
        return 2
    print(f"规格一致性检查  root={root}")

    path, text = None, ""
    if "-f" in argv:
        path = Path(argv[argv.index("-f") + 1])
        text = path.read_text("utf-8")
    else:
        for c in CANDS:
            if (root / c).exists():
                path = root / c
                text = path.read_text("utf-8")
                break

    if not path:
        print("\n[N/A] 没有 Spec（SPEC.md）。Phase 1 的产物就是它，没有就还没进开发。")
        print("      开始：python3 scripts/gates/spec_check.py --init")
        return 3

    print(f"Spec：{path}")
    sec = sections(text)
    fails, warns = [], []
    p1_result = None
    if is_p1_spec(path):
        p1_fails, p1_result = check_p1_acceptance(path, root, text)
        fails.extend(p1_fails)
        print(f"P1 验收项 {p1_result['total']}/{p1_result['expected']}；行为证据 "
              f"{len(p1_result['behavior_hits'])}/{len(p1_result['behavior'])}")
        for ac in p1_result["behavior_misses"]:
            print(f"  [缺行为证据] {ac}：需测试断言或真实验收记录，规格/路径/符号不计")

    if p1_result is None:
        # S01 必做项存在且带证据
        must_block = next((v for k, v in sec.items() if "必做" in k), "")
        items = [MUST.match(l.strip()) for l in must_block.splitlines() if MUST.match(l.strip())]
        if not items:
            raw = [l for l in must_block.splitlines() if l.strip().startswith("-")]
            if raw:
                fails.append("S01  有必做条目，但没有一条带「（证据：…）」——无法对账")
            else:
                fails.append("S01  没有「必做」小节")
        if len(items) < 3:
            warns.append(f"S01  必做项只有 {len(items)} 条，MVP 通常 ≥3 条")

        # S02 明确不做
        todo_block = next((v for k, v in sec.items() if "不做" in k), "")
        todos = [TODO.match(l.strip()).group(1).strip() for l in todo_block.splitlines()
                 if TODO.match(l.strip()) and not l.strip().startswith("- [")]
        if len(todos) < 3:
            fails.append(f"S02  「明确不做」只有 {len(todos)} 条，至少 3 条（不砍东西的 MVP 一定会延期）")
    else:
        items = []
        todos = []

    # P1 模式以可执行行为证据计分，不再消费 S03–S04 的符号命中；
    # 跳过 312MB 级源码读取和 S09 的重复 lower()，避免门禁随历史 bundle 增长而超时。
    if p1_result is None:
        code, per_file = collect_code(root)
    else:
        code, per_file = "", {}

    # S03–S04 证据命中
    hits, misses = [], []
    for m in items:
        name, ev = m.group(1).strip(), m.group(2).strip()
        toks = norm_evidence(ev)
        found = next((evidence_found(t, code) for t in toks if evidence_found(t, code)), None)
        if found:
            hits.append({"item": name, "evidence": ev, "found": found})
        else:
            misses.append({"item": name, "evidence": ev, "tried": toks})

    total = len(items) or 1
    rate = len(hits) / total
    if p1_result is not None:
        # For P1, specification tokens only validate the declared evidence shape;
        # the acceptance score is based on executable evidence, not symbol presence.
        total = p1_result["expected"]
        hits = [{"item": ac, "evidence": "; ".join(files), "found": ", ".join(files)}
                for ac, files in p1_result["behavior_hits"].items()]
        misses = [{"item": ac, "evidence": "executable acceptance evidence", "tried": []}
                  for ac in p1_result["behavior_misses"]]
        rate = len(hits) / total
        if rate < MIN_HIT:
            fails.append(f"P1 行为证据覆盖率 {rate:.0%} < {MIN_HIT:.0%}")
        elif p1_result["behavior_misses"]:
            warns.append(f"P1 行为证据未全覆盖（{len(p1_result['behavior_misses'])} 条）："
                         + ", ".join(p1_result["behavior_misses"])
                         + f"；覆盖率 {rate:.0%} 达到 {MIN_HIT:.0%} 下限")

    # S05 四个非功能声明
    own = next((v for k, v in sec.items() if "归属" in k), "")
    if not re.search(r"归属维度|user_id|tenant_id|owner", own):
        fails.append("S05  没写「数据归属维度」——E09 越权就无从判断")

    money = next((v for k, v in sec.items() if "金额" in k), "")
    if not re.search(r"整数分|numeric|bigint|decimal", money, re.I):
        fails.append("S05  没写「金额表示法」——E03 会反复出现")

    tx = next((v for k, v in sec.items() if "事务" in k), "")
    if len(re.sub(r"\s", "", tx)) < 10:
        warns.append("S05  「事务边界」没写清哪几句必须同一事务")

    # S06 有数据库就必须写 RPO/RTO
    has_db = any(p.suffix == ".sql" for p in root.rglob("*.sql")) or "DATABASE_URL" in code
    if has_db:
        # 在全文找：小节名可能是「数据归属」「数据与备份」，按名字猜会取错
        if not re.search(r"RPO", text, re.I):
            fails.append("S06  有数据库但 Spec 没写 RPO")
        if not re.search(r"RTO", text, re.I):
            warns.append("S06  没写 RTO")

    # S07 验收方式
    acc = next((v for k, v in sec.items() if "验收" in k), "")
    acc_n = len([l for l in acc.splitlines() if re.match(r"^-\s*\[[ xX]\]", l.strip())])
    if acc_n < 2:
        warns.append(f"S07  「验收方式」只有 {acc_n} 条，用户无法自己确认")

    # S08 越界实现：明确不做的功能出现在路由/表名里
    for t in todos:
        key = re.sub(r"[：:].*$", "", t).strip()
        k = re.sub(r"\s", "", key)
        if len(k) < 2:
            continue
        if re.search(rf"(?i)(['\"`]/[^'\"`]*{re.escape(k)}|table\s+{re.escape(k)})", code):
            warns.append(f"S08  「明确不做」里的「{k}」疑似出现在路由/表名中，确认是否越界")

    # S09 证据文件分散度是 S03–S04 符号证据的辅助告警；P1 的 hits 是证据文件列表，语义不适用。
    if p1_result is None and hits:
        single = [h for h in hits
                  if sum(1 for t in per_file.values() if h["found"].lower() in t.lower()) == 1]
        if len(single) == len(hits) and len(hits) > 2:
            warns.append("S09  所有证据只各出现在一个文件里，确认不是注释或占位")

    # ── 输出 ────────────────────────────────────────────────
    print(f"\n必做项 {len(items)} 条：有证据 {len(hits)}，证据不足 {len(misses)}"
          f"（命中率 {rate:.0%}，下限 {MIN_HIT:.0%}）\n")

    for h in hits:
        print(f"  [OK]   {h['item']}  ← {h['found']}")
    def show(tok: dict) -> str:
        return f"{tok['method']} {tok['path']}" if tok.get("kind") == "route" else str(tok.get("value"))

    for m in misses:
        tried = " / ".join(show(t) for t in m["tried"]) or m["evidence"]
        print(f"  [缺证] {m['item']}  ← 未找到 {tried}")

    print()
    for f in fails:
        print("  [FAIL] " + f)
    for w in warns:
        print("  [WARN] " + w)

    if "--json" in argv:
        payload = {"spec": str(path), "items": len(items), "hit": len(hits),
                   "rate": round(rate, 3), "misses": misses,
                   "fail": fails, "warn": warns}
        if p1_result is not None:
            payload["p1_acceptance"] = p1_result
        print(json.dumps(payload, ensure_ascii=False, indent=2))

    print()
    if fails or rate < MIN_HIT:
        if rate < MIN_HIT:
            fails.append(f"必做项证据命中率 {rate:.0%} < {MIN_HIT:.0%}")
        print(f"[FAIL] {len(fails)} 项。交付物与 Spec 对不上，先补齐证据或改 Spec。")
        print("       注意：『证据不足』只表示代码里没搜到，不等于没实现——先去核实。")
        return 1
    print("[PASS] 必做项与代码对得上，非功能声明齐全。")
    print("       仍未覆盖：行为正确性（要测试）、体验好坏（要人看）。")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
