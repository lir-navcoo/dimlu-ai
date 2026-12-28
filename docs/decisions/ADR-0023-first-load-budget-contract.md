# ADR-0023: 首屏性能预算契约重签（2026-12-27）

- 状态：已接受（主理人裁决方案 C；按「新建裁决留痕、不直接改历史 ADR/spec」纪律落地）
- 日期：2026-12-27
- 决策者：主理人（2026-12-27 授权按推荐方案 C 执行）
- 依据：[FIRST-LOAD-FEASIBILITY-20261221.md](../../outputs/global-review/FIRST-LOAD-FEASIBILITY-20261221.md) §0/§4/§5、[GLOBAL-REVIEW.md](../../outputs/global-review/GLOBAL-REVIEW.md) F-02、[REMEDIATION-20261220.md](../../outputs/global-review/REMEDIATION-20261220.md)

## 背景

原契约「首屏 JS ≤180KB(gz)」签发于 P4 之前（尚无 C2 数据面、C3 流程、C4 后台、C5 加密、C6 导出、C9 扩展）。实测当前架构：

- `main` 组 342.2KB(gz)：React 19 + ReactDOM + 编辑器 shell（全部首屏面板）+ 物料系统 + @base-ui，VLQ sourcemap 归因约 63% 为首屏渲染必需，硬下限 ≈340KB。
- 入口静态依赖图 494.1KB(gz)：除 main 外，还有 `CodeEditor` 67.4KB + `rich-text-view` 41.8KB + `flow-types` 35.2KB 三条源码级静态链（触及 C2/C3/C9 已验收功能）。
- 方案 A（`includeDependenciesRecursively: false`）已落地：572.9→494.1KB(gz)，flow-editor 175.3→46.6KB，admin-console 18.7→13.5KB，入口 modulepreload 不再含重 chunk，懒加载真实生效。

结论：180KB 在当前架构下不可达；方案 B（拆静态链）回归风险中高。主理人裁决采用方案 C，正式重签预算口径。

## 决策：三层预算契约（替代旧 180KB 单一口径）

| 层 | 口径 | 上限 | 当前实测 | 门禁 |
|---|---|---:|---:|---|
| ① main 组 | `dist/assets/main*.js` gzip 合计（含 bootstrap） | **≤350KB(gz)** | 342.2KB | `scripts/check-first-load-budget.mjs` |
| ② 入口静态依赖图 | `<script type=module>` + `modulepreload` + 静态 import/export-from + bootstrap `__vite__mapDeps` 的 gzip 总计 | **≤500KB(gz)** | 494.1KB | 同上 |
| ③ lazy chunk 独立预算 | `flow-editor-*.js` / `admin-console-*.js` 各自 gzip | **≤250KB(gz)**（不变） | 46.6KB / 13.5KB | `scripts/check-flow-editor-budget.mjs`、`scripts/check-admin-console-budget.mjs` |

- ② 的作用是**守住 F-02 修复成果**：禁止把 lazy chunk 通过静态 import 拉回首屏，不因重签口径而放开回流检测。
- `npm run build` 全链执行三层；`npm run gate:first-load`（`--strict`）在 CI 阻断超预算。
- 历史 spec/ADR 中「180KB(gz)」文本不逐篇改写，以本 ADR 为准；后续新 spec 引用本契约。

## 不变量与禁止项

- 禁止静默调高任一上限；变更须新 ADR 裁决并更新 `check-first-load-budget.mjs` 与回归测试。
- 方案 A 的 `vite.config.ts` 配置不得回退（`includeDependenciesRecursively: false`）。
- 动态 `import()` 目标及其深层 `mapDeps` 不计首屏（懒加载语义保持）。

## 验收

- `tests/first-load-budget.test.ts` 4/4：假绿静态回流必报红、main 组独立超限必报红、动态 import 不误算、bootstrap mapDeps 计入。
- `npm run build` 与 `npm run gate:first-load` 对真实 `dist` 通过（342.2 / 494.1KB）。

## 关联决策

- 取代全局评审 F-02 的旧 180KB 单一口径；与 `ADR-0019`（C6 控制台呈现层）和 `scripts/check-first-load-budget.mjs` 三层门禁联动；历史实测见 `outputs/global-review/FIRST-LOAD-FEASIBILITY-20261221.md`。
