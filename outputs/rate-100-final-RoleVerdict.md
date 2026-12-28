# #100 评分 SVG 最终复验 — RoleVerdict

- **verdict:** pass（评分替换及范围收敛；不是全局门禁或生产放行）。
- **blocking:** 无本任务范围内的阻断。
- **advisory:** 全局 G01 仍 FAIL 20，全部是 `tests/`；G08 默认 RemixIcon 白名单与项目锁定的 Lucide 冲突（P1-SPEC §0.2/AC-24、`evidence/p1/gate-adjudication.md`），本轮未修改或宣称通过 G08。QA 提到的页面代码提示字号 VM01 是独立事项，`src/code/code.css` 未动。评分保持旧尺寸，不宣称符合通用 44px 触控目标；未做工作台断点/暗色/全量 DOM 度量。

## 最终差异

相对首轮只删除 `src/materials/materials.css` 评分段新增的 `::before`、hover/active 背景、过渡及该过渡的减动规则。保留非交互的 `aria-hidden` SVG 视觉层、同形左半填充裁剪、既有 `:focus-visible`、26×30 / 13×30 点击区域、先半后整的按钮顺序、名称、清零、只读/禁用行为。没有新增依赖、图标库、API 或规则。既有琥珀色不变；轮廓改用现有 `--material-text`，因为原 `--material-border-strong` 作细描边时对白底与琥珀填色分别只有 1.485:1 / 1.447:1，现有文本 token 对应 10.355:1 / 4.821:1（默认色复算）。空、半、整靠填充区域和数值区分，不只靠颜色。

最终 `git hash-object --no-filters`：

| 文件 | Git blob SHA-1 |
|---|---|
| `src/materials/rate.tsx` | `7f77b2796a29cad237274cccbd7f3a82c91de4c9` |
| `src/materials/materials.css` | `b928a20901d6a2b2119b379b58971a32dd11a499` |
| `tests/extended-components.test.tsx` | `e15fab10b2a4632549099b0f4d69b0e06c077ca7` |

`rate.tsx` 与测试和初轮相同；富文本既有改动仍保留。`git diff --check` 返回 0。初轮报告、输出及 #94/#99 不覆盖。

## 验证和证据

| 项目 | 命令与结果 | 文件 |
|---|---|---|
| Vitest | `NO_COLOR=1 node node_modules/vitest/vitest.mjs run tests/extended-components.test.tsx --fsModuleCachePath=outputs/rate-100-final-vitest-cache --reporter=default`；49/49，exit 0 | `outputs/rate-100-final-test.log` |
| 类型 | `node node_modules/typescript/bin/tsc --noEmit`；无诊断，exit 0 | `outputs/rate-100-final-tsc.log` |
| 双入口 | `node node_modules/vite/bin/vite.js build --outDir outputs/rate-100-final-build --manifest --sourcemap`；63 文件，exit 0。两个入口 CSS 均含评分视觉层与焦点规则，无评分 hover/active/伪层 | `outputs/rate-100-final-build.log` |
| 全局 G01 | `PYTHONIOENCODING=utf-8 python3 "$PKG/scripts/gates/gates.py" emoji --root D:/Projects/dimlu-ai`，另以 `--json` 同配置重跑；426 文件，改前 FAIL 23，最终 FAIL 20，文本/JSON 真实 exit 均 1；最终 JSON 与首轮改后相同 | `outputs/rate-100-final-g01.log`、`-g01.json`、`-g01-exits.txt` |
| 真 Chrome | 用同一合成夹具的最终冻结包（真实组件及生产物料样式），第 2 星左半 `1.5/3` → 右半 `2/3` → 再点清零；Tab 有可见焦点，Space 后 `2.5/3`；只读及禁用行点击后仍为 `1.5/3`、`2/3`。初始截图确认空/半/整 | 会话内联截图、`outputs/rate-100-final-serve.log` |

辅助 `gates.py color filesize fontsize radius icons motion --root D:/Projects/dimlu-ai` 原始 exit 1：G02 584、G03 118、G06 3、G07 72、G08 46，G16 PASS（`outputs/rate-100-final-other-gates.log`）。

补充静态视觉门禁均用专家包 2.3.4、`--root D:/Projects/dimlu-ai`：`visual_align_check.py` exit 1（41,770 项）；`layout_variety_check.py` exit 0；`craft_baseline_check.py` exit 1（1,706 项）；`visual_metrics_check.py` exit 1（1,607 项，P0 328，10 条需浏览器的 DOM 度量未跑）；`design_drift_check.py` exit 1（5 项，P0 1）。日志为 `outputs/rate-100-final-*check.log`。这些扫描包含构建/历史产物，新增冻结目录也进入了扫描，数量不能作为评分源码改动独立归因；未改门禁或做豁免。

生产制品：`outputs/rate-100-final-build/`，manifest SHA-256 `1d42cc16c30afba3a3a7fbec7d8890519c355a86f085214dc6c1acc3f3a38972`。合成夹具：`outputs/rate-100-final-visual/`，manifest SHA-256 `abd21014493e749ee88e6abc274d4874cf9aa62ce45a52c18751a4d5b0829e7f`；可用 `node outputs/rate-100-final-serve.mjs` 在空闲端口 `127.0.0.1:53928` 独立复验（仅 GET/HEAD，无 API）。本轮 Chrome Tab 15 已 finalize，端口已停止并确认 `ECONNREFUSED`。未提交、未发布。

参考改前相同口径，首页启动闭包 JS gzip 490,474 → 490,509 B（+35 B，仍超既有预算），canvas-runtime 538 → 537 B；未测 Web Vitals。

失效模式自检：原回归保留并覆盖只读/禁用、清零；真实点击和键盘对照数值与图形，非仅 DOM 模拟；图标沿用已锁依赖，无新契约/权限/网络/跨租户行为；无新 IO，评分数量上限不变；类型与构建未发现导入错误，不新增异步操作。
