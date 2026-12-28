# 首屏预算达标可行性评估（F-02 后续）

> 评估日期：2026-12-21 · 触发：全局评审整改全部闭环后，继续处理"首屏达标性能批"（唯一未启动的代码项）
> 结论：**首屏 180KB(gz) 预算在当前应用架构下不可达**；F-02 的"懒加载失效"缺陷已按方案 A 修复（572.9→494KB，独立 chunk 175→46.6KB，入口 modulepreload 无重 chunk），达标需架构级重构 + 重新定义预算口径，属需主理人裁决的批次。

## 0. 本轮已实施：方案 A（F-02 回流修复）

`vite.config.ts` advancedChunks 加 `includeDependenciesRecursively: false`（不加这个选项时，分组递归吸纳共享模块导致回流）。这是评审 F-02 修复建议"改为不捕获入口共享模块的策略"的直接实现，不调预算、守独立门禁、无功能回归。

**效果**：首屏 572.9→494KB；flow-editor 独立 chunk 175.3→46.6KB；admin-console 18.7→13.7KB；`dist/index.html` 的 modulepreload 不再含重 chunk（仅剩 polyfill）——懒加载真实生效。

**验证**：前端 tsc 0 / 211 文件 2724 通过、后端 315/315、门禁 P0 0/38 + E 双基线 38/38、真库 E2E 19/19。

**仍未达标**：494KB > 180KB。剩余 494KB 中 main 340.5KB（React + 编辑器核心，首屏必需）+ CodeEditor 67.4KB + rich-text-view 41.8KB + flow-types 35.2KB，三条静态链涉及 C2/C3/C9 已验收功能，需专项契约批裁决（见 §5 方案 B/C）。

## 1. 现状（真实构建产物）

首屏静态依赖图 7 个 JS，gzip 合计 **572.9KB(gz)** / 预算 180KB(gz)：

| chunk | gzip | 归因 |
|---|---:|---|
| main | 335.4KB | 编辑器核心 UI + React-DOM + sucrase(parser) + @base-ui + materials |
| flow-editor | 175.3KB | @base-ui(25%) + ajv(18%) + @xyflow(20%) + tailwind-merge + **src/ui 共享模块** |
| rich-text-view | 41.7KB | postcss + postcss-selector-parser(82%) + src/materials |
| admin-console | 18.7KB | src/admin-console(75%) + src/api + src/router |
| bootstrap/runtime/polyfill | 1.8KB | — |

## 2. VLQ sourcemap 精确归因（main 内部占比）

- `src/editor` 28.8%（DataPanel/FormPanel/Canvas 等首屏面板）
- `react-dom` 19.5%
- `sucrase/parser` 13.4%（**泄漏进 main**：compiler.ts 是动态 import，但 parser internals 被 rolldown 提升共享）
- `@base-ui/react` 9.1%
- `src/materials` 4.9%
- `src/App.tsx` 2.5%

**关键事实**：main 自身 335KB 中，src/editor + react-dom + @base-ui + materials 合计 ≈63% 是工作台首屏渲染必需，无法 lazy。即使把所有 lazy chunk 全部切走，main 仍 ≈340KB > 180KB。

## 3. 三个实验（均已回滚，工作区干净）

| 实验 | 配置 | 首屏 | 独立 chunk 预算 | 结论 |
|---|---|---:|---|---|
| 基线 | 原 advancedChunks | 572.9KB | flow 175KB / admin 19KB | 现状 |
| 实验1 | 移除 advancedChunks 分组 | 494.0KB | 无独立 chunk | 首屏降 79KB，但 CodeEditor 67KB/flow-types 35KB 回流，且丢失独立预算门禁 |
| 实验2 | `includeDependenciesRecursively: false` | 494.0KB | flow **46.6KB** / admin 13.7KB | **真正消除回流**：flow-editor chunk 从 175→46.6KB |
| 实验3 | 实验2 + `minShareCount: 2` | 494.0KB | 同上 | 无额外收益 |

**实验2 是有价值的发现**：`includeDependenciesRecursively: false` 让 advancedChunks 不再把共享模块（@base-ui/ajv/src/ui）吸进 flow-editor chunk，独立 chunk 从 175KB 瘦身到 46.6KB。这正是评审 F-02 修复建议里"改为不捕获入口共享模块的策略"的技术实现。

## 4. 为什么 180KB 不可达（根因）

1. **main 自身 340KB 是硬下限**：React 19 + ReactDOM + 编辑器 shell（所有面板）+ 物料系统 + @base-ui 组件库，全部是首屏工作台渲染必需。180KB 是 P4 之前（无 C2-C9 数据面/流程/后台/富文本/monaco 能力）时代的预算，从未随功能增长重估。
2. **三条静态链把 lazy chunk 拉回首屏**：
   - `rich-text-view`（42KB postcss）：`materials/index.ts → rich-text-material → rich-text-view` 静态引用
   - `CodeEditor`（67KB）+ `flow-types`（35KB）：`App.tsx → CodePage → compiler` 链 + flow 类型包静态引用
   - 这些不是 chunking 问题，是源码级静态依赖，需改材料/代码面板的装配方式。

## 5. 可选方案（需主理人裁决）

| 方案 | 收益 | 代价/风险 |
|---|---|---|
| **A. 仅修 F-02 回流**（实验2：`includeDependenciesRecursively: false`） | 首屏 572.9→494KB，flow-editor 独立 chunk 175→46.6KB，懒加载真实生效 | 首屏仍超预算（494KB）；但消除"懒加载只剩源码形态"缺陷，守住独立预算门禁 |
| **B. A + 拆静态链** | 首屏→~340KB（main 下限） | 需改 App.tsx/materials 装配，把 rich-text-view/CodeEditor/flow-types 转 lazy；触及 C2/C3/C9 已验收链，回归风险中高 |
| **C. 重新定义预算** | 把 180KB 口径改为"main ≤350KB + lazy chunk 独立预算" | 需契约裁决（评审纪律禁止调高预算），但诚实反映当前架构 |
| **D. 维持现状** | 零风险 | F-02 的 lazy 失效继续存在 |

**推荐**：方案 A（低风险、纯收益、符合 F-02 修复建议、守门禁未动）——先把回流消除，让懒加载真实生效、独立 chunk 瘦身；首屏预算口径（180KB）作为独立契约议题另行裁决（方案 C）。

## 6. 本轮动作

- 三次实验配置均已回滚，`vite.config.ts` 与 `dist/` 恢复基线，`git status` 工作区干净。
- 未改任何已验收代码，未提交。等待主理人对方案 A/B/C/D 裁决后再实施。

## 7. 裁决落地（2026-12-27，主理人授权方案 C）

- 裁决：**方案 A 已实施 + 方案 C 重签契约**，详见 `docs/decisions/ADR-0023-first-load-budget-contract.md`。
- 旧 180KB(gz) 单一口径正式退役；新三层契约：main 组 ≤350KB(gz)（实测 342.2）+ 入口静态图 ≤500KB(gz)（实测 494.1，守住 F-02 回流检测）+ lazy 独立预算 ≤250KB(gz)（不变）。
- `scripts/check-first-load-budget.mjs` 与 `tests/first-load-budget.test.ts` 已同步，4/4 通过，`npm run gate:first-load` 对真实 `dist` EXIT=0。
