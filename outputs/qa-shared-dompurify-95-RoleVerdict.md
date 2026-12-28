# #95 共享树 DOMPurify 修复独立复验

**verdict: pass（局部：#94 合入到共享树的 DOMPurify 双层修复，在范围、锁、审计、产物归属、测试计数与工具保护处置上均通过独立核对）**。这是实现合入验收，**不是生产放行**；生产维持 **NO-GO**。QA 未改候选/共享树/测试，未启动服务、未碰 #80/#65/后端、未部署、未做漏洞复现。

## Blocking

无。六项委托逐项通过，见下。

## 逐项裁决

| # | 委托项 | 判定 | 独立证据 |
|---|---|---|---|
| 1 | 只改四白名单文件、其余混合改动未被覆盖 | PASS | `package.json` `1a763503…`、`package-lock.json` `5cf890f6…`、`vite.config.ts` `494c54a2…`、`scripts/monaco-purify.ts` `caf6679b…` 四个 `--no-filters` SHA-1 与隔离候选逐字节一致（QA 复算）。影子工作树把三个 tracked 文件替换为合入前内容（baseline，哈希精确等于 #94 改前 `900453a1…/55e2209d…/137e467b…`）后，完整 diff 指纹回到 `306503f9b02a66956f68a744e8ccca571544d085`，与 #92 合入前记录精确命中——证明其余 16 个 tracked 混合改动逐字节未变，`scripts/monaco-purify.ts` 为新增文件。当前完整 diff 指纹 `b94004f3af6b8dc6f75ebe2913e06a1c522fc958`，QA 操作前后不变。 |
| 2 | 生产 audit 六类为 0 | PASS（独立复跑） | QA 用公开 registry 独立复跑 `npm.cmd audit --omit=dev --audit-level=high --json --userconfig=NUL --registry=https://registry.npmjs.org --cache …/npm-cache`，`qa-shared-dompurify-95-audit-exit.txt` = `audit_exit=0`；`qa-shared-dompurify-95-audit.json` 的 info/low/moderate/high/critical/total = 0/0/0/0/0/0，无 `error` 字段，stderr 空。不依赖 #94 存档 `shared-dompurify-94-audit.json`（其内容亦为全 0）。 |
| 3 | lock 仅三字段差、ls/explain、本地 ESM SHA | PASS | 脚本比对 `package-lock.json` 与 baseline：DOMPurify 条目仅 `version/resolved/integrity` 变化（3.4.15→3.5.1），其余 package 条目变化数 = 0；resolved `https://registry.npmjs.org/dompurify/-/dompurify-3.5.1.tgz`，integrity `sha512-9fRTM0QJ…`。`shared-dompurify-94-ls.json`/`explain.json` 显示 monaco 0.57.0 → dompurify 3.5.1 overridden（rawSpec 3.4.15）。本地 `node_modules/dompurify/dist/purify.es.mjs` SHA-256 = `28fc777156fb3fcd565e6cd6521743b8928191517ea795c8a86913bfd1c8b8d7`，等于 SRI 所用 ESM 摘要。 |
| 4 | 产物映射、sourcemap、两入口、四 Worker | PASS（独立产物审计） | `qa-shared-dompurify-95-audit.py`/`-static.log`（`static_audit_exit=0`）：build 与 build-repeat 63 文件逐字节一致；manifest SHA `4de46c3e…`；`index.html` 静态闭包 = `main-YAPQlNbS.js` + polyfill、动态 19 个，canvas-runtime 静态 2 个、动态 0；27 个生产 JS 中仅 `editor.api-Dhw3z_Am.js` 有 3.5.1 版本标记，其 sourcemap 有来自 `dompurify/dist/purify.es.mjs`（SHA `28fc7771…`）的 6099 个 VLQ 生成段，与 `shared-dompurify-94-modules.json` 声明一致；旧 `monaco-editor/…/dompurify/dompurify.js` 源路径、旧哈希、3.4.15 标记全部零命中。四 Worker JS 与隔离基线逐字节相同、无净化器映射/版本标记，入口映射各 10/13/13/12 段，调用关系与 modules.json 一致。 |
| 5 | 定向 166/166、全量 179 文件 2472/2475、tsc/build 0 | PASS | QA 独立复跑定向（8 文件、`qa-shared-dompurify-95-directed-exit.txt`=0，JSON 166/166/0/0）与 tsc（`qa-shared-dompurify-95-tsc-exit.txt`=0）。全量以 #94 原始 `shared-dompurify-94-full.json` 核对：442 suites/2475 项、2472 pass、0 fail、3 pending、success true，179 个文件基名与 #91 隔离候选全量精确一致（对称差 0），无测试文件增删。build 由第 4 项产物审计独立确认两次构建字节一致、退出 0。 |
| 6 | 两处工具删除保护处置 | PASS（可接受环境限制，非验证绕过） | `shared-dompurify-94-ci.log`：`npm ci` 因 `SAFE_DELETE_BULK_CONFIRM_REQUIRED`（72 个 `.bin` > 阈值 50）exit 1；改用 `npm install`（`shared-dompurify-94-install.log` = added 2 / changed 1）exit 0。定向首次因清理 833 个 Vitest 缓存被同类保护拦截，改用私有 `--fsModuleCachePath` 后通过。两者均只改变安装/缓存路径，不动产品/测试/断言/阈值；QA 未确认批量删除、未用 `dangerouslyDisableSandbox`、未手工清理。QA 独立复跑定向与 tsc 同样用私有缓存路径且 exit 0，证明结果不依赖绕过保护。 |

## 工具保护裁决理由

删除保护是**运行环境的安全机制**，不是产品缺陷，也不是质量门禁。禁止的是"为通过而改松验证"：这里没有删断言、没有 skip/xfail、没有调阈值、没有改测试框架或基线。改用 `npm install` 与私有缓存路径后，本地 ESM SHA、lock 三字段、SRI、实际构建映射（6099 段）与测试计数全部由 QA 独立复现，验证强度未被削弱。`--fsModuleCachePath` 仅指定 Vitest 模块缓存位置；`--maxWorkers=1 --no-file-parallelism`（intended 命令）比默认 4 worker 更严格，不会掩盖并发问题。判定为可接受环境限制。

## Advisory（不阻断本局部验收）

- **命令落盘不完整**：实际执行的 Vitest/install 命令未完整存档，仅 `shared-dompurify-94-intended-commands.txt`（含 `--maxWorkers=1 --no-file-parallelism`）与 RoleVerdict 文字（称"默认池、4 worker"）措辞不一致。不影响正确性（单 worker 更严格），但建议后续把最终命令逐字落盘，避免审计歧义。QA 本轮独立复跑采用 `--maxWorkers=1` 并记录于本报告。
- **全量为存档核对**：全量 179 文件未由 QA 第三次长跑，依据是 #94 原始 JSON + 文件基名与隔离候选精确一致 + 测试文件未变（第 1 项）。若需完全独立全量，可另开窗口复跑。
- **构建文件名差异**：共享构建与隔离候选 `editor.api` 文件名不同（`Dhw3z_Am` vs `DPJdZ7fV`），#94 解释为隔离目录残留构建纳入 Tailwind 扫描导致 CSS 多 25 个基础变量；QA 核对源码/toolchain 逐字节一致、两次重复构建稳定、净化器映射无差异，认定不影响安全语义，不作为失败项。
- **静态产物 ≠ 运行时**：本轮产物归属、Worker 干净性均为静态证据；合入后共享树的真实浏览器 Worker 行为未在 #95 重测（#92 已对冻结候选做过），生产放行仍受 #53 前置、#80 交接、跨租户/P95/兼容矩阵约束。

## 四态覆盖

- **检查过，无额外问题：** 四文件 SHA 一致与范围隔离（影子指纹还原）、lock 三字段、本地 ESM/SRI、audit 独立复跑、产物映射与两入口、四 Worker、定向与 tsc 独立复跑、全量计数与文件集核对、工具保护处置。
- **已修并复检：** #91/#92 的净化器双层修复合入共享树后，在共享构建中重新检出 6099 段新版映射、旧版否证、审计全 0；与隔离验收结论一致。
- **发现未解决：** 无阻断级问题。advisory：命令落盘措辞、全量未第三跑、构建名差异（已判定无害）。
- **未检查：** 合入后共享树真实浏览器 Worker 运行时、dev Worker、性能/可访问性/兼容矩阵、全量项目 P0 门禁重跑、漏洞复现、真实后端/生产；不在 #95 授权内或缺条件，不计通过。

## 证据路径

- QA 裁决：`outputs/qa-shared-dompurify-95-RoleVerdict.md`
- 审计复跑：`outputs/qa-shared-dompurify-95-audit.py`, `-audit.json`, `-audit.stderr`, `-audit-exit.txt`
- 静态产物审计：`outputs/qa-shared-dompurify-95-audit.py`；日志 `outputs/qa-shared-dompurify-95-static.log`（`static_audit_exit=0`）
- 定向/tsc 独立复跑：`outputs/qa-shared-dompurify-95-directed.{json,log,exit.txt}`, `qa-shared-dompurify-95-tsc.{log,exit.txt}`
- #94 存档：`outputs/shared-dompurify-94-*`（RoleVerdict、hashes、exits、modules、worker-hashes、audit/ls/explain、build/build-repeat）
