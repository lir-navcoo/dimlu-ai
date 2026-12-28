# QA-REPORT — project-storage.ts 拆分 · 独立回归验证

- 验证人：严过关（mvp-dev-expert-team-qa，第二层新鲜视角验证，未采信实现者自检报告）
- 日期：2026-12-13
- 对象：`packages/editor/project-storage.ts` 拆分（660 行 → 5 文件 barrel 结构）
- 验收线：**行为零变化**（纯结构重构）
- 基线：HEAD（工作树 diff 仅 `project-storage.ts` −653/+15 + 4 新文件 + 校验脚本，无其他源码被碰，`git status` 实证）

## Verdict：**PASS（九项全绿，无 blocking）**

## 逐项结果（全部独立复跑）

| # | 验证项 | 结果 | 证据 |
|---|--------|------|------|
| 1 | 全量测试 | **PASS** | `npx vitest run` exit 0：184 文件 2528 passed \| 3 skipped；3 个 skip 经 grep + `git grep HEAD` 双向对照，与 HEAD 逐字一致（data-definition-authoring ×2 L638/L668、project-storage-acceptance ×1 L234，均为既有 `it.skip`），**零新增 skip/only/todo**；tests/ 目录零 diff |
| 2 | 类型闭包 | **PASS** | `npm run build`（tsc --noEmit + vite）exit 0，20.53s；`"use no memo"` 为构建器既有 warning，非错误 |
| 3 | 工程门禁 P0 | **PASS** | `gates_engineering.py --root . --min-sev P0`：38 条门禁 0 命中（E01–E38 全 PASS） |
| 3a | G03 独立复算 | **PASS** | 自写 `g03_independent_diff.py` 复刻门禁扫描口径，HEAD vs 工作树集合 diff：超线 120→119，**新增超线 0，移出唯一项即 project-storage.ts（660→22）**。5 文件行数实测 22/48/91/254/292，全部 ≤300 |
| 4 | P2 定向 | **PASS** | 5 文件（draft-conflict / draft-conflict-dialog / project-storage / project-storage-app / project-storage-acceptance）exit 0，断言零修改（tests/ 无 diff） |
| 5 | vi.mock 旁证 | **PASS** | 2 文件 exit 0（与 #4 合跑 7 文件 71 passed \| 1 skipped）；`tests/canvas-stage-app.test.tsx:21`、`tests/local-clipboard-app.test.tsx:21` 仍按 barrel specifier `vi.mock('../packages/editor/project-storage', importOriginal)` + `class extends actual.ProjectStorage` 拦截生效；42 个调用方文件全部仍从 barrel 导入，深层模块 import 仅存在于 4 个 sibling 模块与 barrel 自身（零绕行） |
| 6 | 导出面 diff | **PASS** | 自写 `export_surface_diff.py` 机械比对：HEAD 14 名 = barrel 14 名，双向差集为空（含 draft-remote 五项 re-export 原样保留） |
| 7 | localStorage key 审计 | **PASS** | `grep dimlu.workbench.` 工作树 vs `git grep HEAD` 逐行对照：全部 12 处键定义/使用完全一致；PROJECT_STORAGE_KEY（project-storage.ts:19 → project-storage-types.ts:5）与 tombstone 键 `dimlu.workbench.imported.v1:`（:519 → project-storage-remote.ts:151）仅文件位置迁移，键值零变化 |
| 8 | 分层纪律 | **PASS** | 4 新模块 import 闭包全部指向 packages/editor 内部（./document、../schema/types、../runtime/registry、./draft-remote、互引），**零 packages→src**；`@internal` 三工具（message/object/schemaBytes）仅被 legacy/remote 两个 sibling 引用，src/ 与 tests/ **零引用**，且不经 barrel 暴露（导出面 diff 已证） |
| 9 | verbatim 校验器 | **PASS + 校验器本身审计通过** | 见下节 |

## 校验器审计（verify-pstorage-verbatim.py，实现者所写，独立核查）

**实质有效性：证实，非空转。**
- 它真实执行 `git show HEAD:packages/editor/project-storage.ts`，归一化（剥 import/export-from 块、`private`/`protected declare`/`protected`/`export` 修饰符、类名重命名）后按**行多重集**双向 diff：`missing = old - new` 非空即 FAIL，`extra` 中不在豁免前缀集内的一律 FAIL。
- 实跑 PASS：原文件归一化 623 行 vs 新模块 631 行，差额恰为声明的豁免集（3 条 @internal 注释 + 1 条 declare 注释 + 2 处 `protected declare` 成员 + 1 条类声明行 + 1 条右括号），无 missing、无 unexpected extras。
- **变异测试（杀 1 个）**：将校验器与 4 模块复制到 /tmp 隔离环境，注入单行改动（`entryPageId: 'home'` → `'home-mutated'`），校验器立即 FAIL 并准确报出 missing 行——证明比对链路真实工作，不是恒 PASS 空转。

**弱点登记（不影响本次结论，P2）**：
1. L48–50 为死代码循环（无害残留）。
2. 豁免前缀含裸 `"}"`：多出的右括号不设上限，结构损伤依赖 tsc + 测试兜底。
3. 多重集比对**不校验行序**：语句重排理论上可过校验器；本次由 2528 用例全绿 + 逐字抽查覆盖此风险。

## 覆盖四态

| 检查域 | 状态 |
|--------|------|
| 全量回归 + skip 实证 | 已查，无问题 |
| 工程门禁 P0 / G03 复算 | 已查并复算，无问题 |
| 导出面 / localStorage key / 分层 / @internal | 已查，无问题 |
| vi.mock 旁证 / barrel 零绕行 | 已查，无问题 |
| 校验器实质性与变异测试 | 已查，通过（弱点已登记） |
| UI 视觉验收（多断点/暗色/浮层） | **未检查**——纯结构重构，无任何 UI/样式改动（diff 仅逻辑文件拆分） |
| 性能专项（Lighthouse/P95） | **未检查**——同上，无运行时路径变化，超出本批验收线（§5 清单八项） |

## 缺陷清单

无 blocking。登记 2 条 P2（校验器死代码 + 裸 `}` 豁免），建议随实现者后续 PR 顺手清理，不阻断交付。

## 上线建议

**通过** — 九项验证全绿，行为零变化验收线达成。可进入 Phase 5。
