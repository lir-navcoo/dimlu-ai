# #101 最终评分 SVG 独立复验 · RoleVerdict

- **verdict:** `pass`，仅限 #101 指定的评分组件、最终冻结夹具桌面交互与正式双入口制品。#99 报告的评分功能图标 `★` 三处命中已在最终版消除。
- **blocking:** #101 指定验收项无阻断。**生产仍 NO-GO**：全局 G01/G08 等原始扫描未通过，工程 P0 未完成，按文件覆盖率无结果，评审证据覆盖未达门槛。本裁决不是 Phase 4 全项目放行。
- **advisory:** Enter 未获得可判定证据；保留的 13×30 / 26×30 CSS px 命中区低于通用 44×44 触控线，未认证手机可用性；保留的 3px 焦点圆角仍命中 G07。页面代码提示正文的 VM01 单独跟踪，不属于评分改动。

## 验收对象与风险面

| 对象 | 独立复算 |
|---|---|
| `outputs/rate-100-final-build/` | 63 文件；`.vite/manifest.json` SHA-256 `1d42cc16c30afba3a3a7fbec7d8890519c355a86f085214dc6c1acc3f3a38972` |
| `outputs/rate-100-final-visual/` | 5 文件；`.vite/manifest.json` SHA-256 `abd21014493e749ee88e6abc274d4874cf9aa62ce45a52c18751a4d5b0829e7f` |
| QA 独立重建 `outputs/qa-rate-101-build/` | 63/63 文件名与 SHA-256 逐项相同，不把 manifest 相等当文件内容相等 |

只使用最终夹具，未使用 `rate-100-visual-after`。独立检查 `rate.tsx`、`materials.css`、`extended-components.test.tsx` 三个 blob 与交接一致。改动把绘图从按钮移到装饰层，首要风险是盖住半星命中区、图形和数值不一致、重复值不清零、或破坏焦点及只读/禁用行为。`ui.rate` 的 props、事件、值范围和按钮提交逻辑未变。评分不新增依赖、API、异步流程或持久化行为；不据此对项目其他调用签字。

## Chrome 实测

官方 WorkBuddy Chrome 扩展，两个 QA 新标签 16/17，`http://127.0.0.1:53928/`。先探测空闲，审阅并原样启动冻结夹具 GET/HEAD 脚本；无代理、凭据或注入。下表的结果以真实截图和可见 DOM 为准，不以工具的 `applied` 为准。

| 角色 / 场景 | 实际结果 |
|---|---|
| 新手：从图形与旁边分值辨认状态 | 同屏见 `0/3` 三个空轮廓、`1.5/3` 一整一左半、`2/3` 两个整星。分值和填充范围相符，状态不只靠颜色。 |
| 新手：操作第二颗星 | 根据本标签局部截图定位，在 SVG 画面内点左半 → `1.5/3`；点同颗星右半 → `2/3`；复点右半 → `0/3`，填充消失。 |
| 找茬：复点半星负对照 | Tab 17 全新状态 `0/3`，第二星左半 CSS 坐标 `(44,125)` 点一次 → `1.5/3`，原位复点 → `0/3`，两次截图均确认；不应维持旧值或误切整星。坐标仅为该次样本，不可复用到其他视口。 |
| 找茬：固定行不能改值 | 点只读、禁用行后分别保持 `1.5/3`、`2/3`。两行各六个原生 `type=button` 均为 `disabled=true`；可编辑行六个可用目标，名称顺序为 `0.5 分`、`1 分`、`1.5 分`、`2 分`、`2.5 分`、`3 分`。 |
| 键盘用户：焦点、设置与清除 | 刷新后 `Tab` 到第一个半星，截图见焦点；`Space` → `0.5/3`，再次 `Space` → `0/3`；下一次 `Tab` 到整星有可见焦点，`Space` → `1/3`。另外两次 DOM Enter/一次坐标通道 Enter 未见分值变化；未证明是产品还是通道问题，不将其记为通过。 |

渲染截图为会话内联（初始三行、各选择/清零后、键盘焦点、Tab 17 半星负对照）；工具未返回可归档的 PNG 路径，不伪造文件。裁剪用于定位，不代表真实窄视口。请求证据 `qa-rate-101-requests.log`、`qa-rate-101-negative-requests.log`：三次页面请求及其冻结 JS/CSS `200`，无 `/api/`。这是使用真实组件和生产物料样式的**合成夹具**，不是 Workbench 页面验收。

## 确定性制品核对与测试完整性

- `qa-rate-101-static.cjs` / `.log` 退出 0。源码、夹具 CSS 及两个正式入口 CSS 均验证：`pointer-events:none`、左半填充裁剪 `inset(0 50% 0 0)`、透明命中区域、半星在整星上层、`:focus-visible` 为 2px outline；无评分 `hover`/`active`/before/after/过渡/动画选择器或声明。源码装饰层 `aria-hidden`，SVG `focusable=false`。内存把装饰层改为 `pointer-events:auto`，同一独立断言立刻失败；未改任何文件或冻结夹具。
- `index.html` 的入口通过动态 `src/main.tsx` 使用 `assets/main-Co8dklMx.js` 与 `assets/main-o3gfXBG8.css`。`canvas-runtime.html` 加载 `assets/runtime-ClEX4YKe.css`；`runtime-B1l5gT7R.js` 只标记文档就绪，React 内容由父应用 portal 挂载，不要求在 iframe 入口重复捆绑组件。正式主 chunk 与夹具 `index-BYW3w2vl.js` 都有生成的评分标记，sourcemap 的 `rate.tsx` 源与共享版本匹配且列有 Lucide Star；不把静态证据声称为 Workbench 运行证明。
- 独立 Vitest 私有 cache：定向 1 文件 **49/49**，其中评分组 5/5，失败/跳过/todo 均 0，退出 0（`qa-rate-101-tests.json` / `.log`）。评分 diff 保留旧等级/回调期望并补 SVG、半整 `aria-pressed`、清零及只读/禁用断言；无删除行为断言、新增 skip/only、修改 runner 或放宽阈值。测试文件其余富文本差异不是 #100 的评分改动。仓库 G10 另有三条既有 `it.skip`，两文件相较 HEAD 无 diff，不报全局绿。
- `npm run typecheck` 无此脚本（1），直接 `tsc --noEmit` 通过（0）；`npm run build -- --outDir outputs/qa-rate-101-build --manifest --sourcemap` 通过（0）。生产依赖审计退出 0，`info/low/moderate/high/critical/total` 均 0。按文件覆盖率尝试退出 1，缺 `@vitest/coverage-v8`，未安装或改锁；无全量回归或覆盖率结论。原件 `qa-rate-101-typecheck.log`、`-build.log`、`-audit.json`、`-coverage.log`。

## 全局门禁原始状态（非放行）

| 门禁 | 结果与边界 |
|---|---|
| G01 | 原扫描 426 文件，**FAIL 20 / exit 1**。逐条解析：20 条全在 6 个 `tests/` 文件；产品 `src` 和评分源码/CSS 零命中。#100 改前记录为 23，额外 3 条为旧评分 `★`；改后总线仍红。独立 `src` 目标 Unicode、紫粉渐变及模板占位模式未命中。 |
| G08 | **FAIL 46 / exit 1**，含 `src/materials/rate.tsx:1` 的 Lucide import；原始默认白名单只认 RemixIcon。沿用 `P1-SPEC §0.2 / AC-24`、`evidence/p1/gate-adjudication.md`：项目规定使用 `lucide-react`，这条不是混用的证据。未改规则、未豁免、未加图标库。 |
| G02/G03/G06/G07/G10 | 全局各 **FAIL / exit 1**，584/118/3/72/3。G07 报 `materials.css:119` 原有 `:focus-visible` 的 3px 圆角；与 HEAD 的同一声明一致。日志：`qa-rate-101-ui-gates.log`。 |
| 工程 P0 | 原全仓扫描 10m55s 无最终输出后停止，`qa-rate-101-engineering.json` 0 字节；**未取得判定**，不等于零命中。 |
| 静态视觉 | `qa-rate-101-visual-gates.log`：VM 1607（P0 328）、DR 5（P0 1）、对齐 42734、响应式 10399，均 exit 1；扫描含历史/冻结产物，不将总量归给评分。`src/code/code.css:131` 的 `.page-code-placeholder p` 为 13px，VM01 下限 16px，按另案保留。设计库契约 exit 0；无 `WAIVERS.md`、无 `.design/metrics.json`，各 exit 3，不算通过。 |
| 评审替代覆盖 | `qa-rate-101-review-coverage.log` exit 1，证据覆盖 5/20（25%），认证与权限、数据与迁移两个 P0 域各 25%，低于 50%。此数是项目风险域的证据覆盖，不是代码覆盖率。 |

## 覆盖四态与清理

- **检查过无问题：** 桌面夹具的可编辑/只读/禁用、视觉与数值一致性、鼠标左右命中与半整清零、键盘 Tab/Space；定向测试与双入口制品核对通过。
- **已修并复检：** #99 记录的评分旧字符三处由 #100 替换，QA 复验零命中。QA 无产品改动。
- **发现未解决：** 全局失败及证据缺口如上；3px 圆角和小于通用目标的旧命中尺寸未修。Enter 无可判定证据。不能称全量 UI、无障碍或移动端通过。
- **未检查：** 375/834/1440 实际视口、暗色、触控、读屏、真实业务页集成、性能/Web Vitals、安全 15 项/后端及生产发布。原因：授权为桌面冻结夹具及静态产物，不是线上访问或完整 Phase 4。加载、错误、权限及浮层不属于这个无业务数据的组件夹具；并无从此推断业务页状态。DOM 门禁未测 VM11/10/14/16/18/19/20/23/30/34（对比度、换行、面积、布局、动画和移动侧栏等需真实测量）。
- Tab 16、17 均 finalize 关闭；自有静态进程 `8R2WQ1`、`f75vf1` 已停止，复查 `127.0.0.1:53928` 为 `ECONNREFUSED`（`qa-rate-101-cleanup.log`）。共享 tracked diff 指纹前后均为 `622a8a19fdd0443726506d001ee93397bee0a6ce`，`git diff --check` 退出 0。未改产品、门禁、锁或历史制品，无后端、无部署。
