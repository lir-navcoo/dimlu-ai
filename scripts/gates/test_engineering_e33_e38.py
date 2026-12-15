#!/usr/bin/env python3
"""E33–E38 双向基线：坏样本必须报，干净样本不许报。

用法: python3 test_engineering_e33_e38.py
退出码: 0 全过 / 1 有失效
"""
import re
import subprocess
import sys
import tempfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
SCRIPT = HERE / "gates_engineering.py"

BAD = {
    "E33": 'router.post("/orders", async (req, res) => {\n  const k = req.headers["idempotency-key"];\n  await createOrder(k, req.body);\n});',
    "E34": 'router.get("/orders", async (req, res) => {\n  const rows = await db.query("select * from orders limit $1", [n]);\n  res.json({ data: rows });\n});',
    "E35": 'router.post("/export", async (req,res)=>{ await sleep(8000); res.json({ok:true}); });',
    "E36": 'res.status(400).json({ message: "invalid" });',
    "E37": 'router.delete("/orders/:id", async (req,res)=>{ await del(req.params.id); res.json({ok:true}); });',
    "E38": 'res.status(429).json({ message: "too many" });',
}
GOOD = {
    "E33": 'router.post("/orders", async (req, res) => {\n  const k = req.headers["idempotency-key"];\n  await createOrder(k, req.body).onConflict(k).ignore();\n  if (dup) return res.status(409).json({code:"IDEMPOTENCY_CONFLICT"});\n});',
    "E34": 'const rows = await db.query("select * from orders limit $1", [n]);\nres.json({ data: rows, has_more: true, next_page_token: "abc" });',
    "E35": 'router.post("/export", async (req,res)=>{ const job = await createJob(); res.status(202).json({location:job.url}); });',
    "E36": 'res.status(400).json({ code: "LIMIT_INVALID", param: "limit", type: "invalid_request_error", message: "invalid" });',
    "E37": 'router.delete("/orders/:id", async (req,res)=>{ await del(req.params.id); res.status(204).end(); });',
    "E38": 'res.status(429).set("Retry-After", "30").json({ message: "too many" });',
}


def run(code, extra_files=None):
    with tempfile.TemporaryDirectory() as d:
        root = Path(d) / "proj"
        (root / "src").mkdir(parents=True)
        (root / "src" / "routes.js").write_text(code, encoding="utf-8")
        for name, content in (extra_files or {}).items():
            target = root / name
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text(content, encoding="utf-8")
        r = subprocess.run([sys.executable, str(SCRIPT)], cwd=root, capture_output=True, text=True)
        return r.stdout + r.stderr


def main():
    fails = []
    outbound = 'await client.request("POST", "/orders", { headers: { "Idempotency-Key": key }, body });'
    out = run(outbound)
    if re.search(r"\bE33\b.*FAIL", out):
        fails.append("E33 出站客户端误报")
    else:
        print("  ✓ E33 出站客户端不计为入站冲突处理器")
    delegated_bad = 'const service = new OrderService();\nrouter.post("/orders", async (req, res) => {\n  const k = req.headers["idempotency-key"];\n  await service.createOrder(k, req.body);\n});'
    delegated_service = 'class OrderService {\n  if (sameKey && differentHash) throw conflict(409);\n}'
    if re.search(r"\bE33\b.*FAIL", run(delegated_bad, {"src/service/order_service.js": delegated_service})):
        fails.append("E33 跨文件 Service 委派误报")
    else:
        print("  ✓ E33 识别 Service 层冲突委派")
    for rule, code in BAD.items():
        out = run(code)
        if not re.search(rf"\b{rule}\b", out):
            fails.append(f"{rule} 坏样本未命中")
        else:
            print(f"  ✓ {rule} 坏样本命中")
    for rule, code in GOOD.items():
        out = run(code)
        if re.search(rf"\b{rule}\b.*FAIL", out):
            fails.append(f"{rule} 干净样本误报")
        else:
            print(f"  ✓ {rule} 干净样本通过")
    print()
    if fails:
        print("失效:", *fails, sep="\n  ")
        return 1
    print("E33–E38 双向基线全过。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
