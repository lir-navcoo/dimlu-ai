# #92 — 冻结 Monaco 候选独立验收

**verdict: pass（局部验收：冻结候选隔离试点的依赖归属、产物、四类 Worker 与真实 Chrome 编辑行为均通过）**。经 #93 补交原始线程/RPC 产物，通用 Editor Worker 的唯一阻断已解除，详见 `qa-monaco-93-qa-review.md` 的「补交原始产物后的复核更新」。**本 pass 仅限隔离试点，不等于合入、部署或生产放行；生产维持 NO-GO**，不推断共享树 audit 已修、#80 已交接或 #53 前置已满足。

## Blocking

无。原「通用 Editor Worker 线程响应未验证」已由 #93 补交的原始产物消项：`title.txt`（`tab_title` 原始返回）与 SHA 复算一致的截图共同证实 `created=1 #2 /assets/editor.worker-CRz__AKW.js`、`COMPUTE_LINKS_REQUEST=59`、`REPLY_MATCH=59`、`FALLBACK_WARNINGS=0`。`verdict()` 逻辑（`qa-monaco-93-thread/diagnostic/worker-trace-observer.js:48–62`）使 `REPLY_MATCH` 只能来自 `from-worker` 的同 seq 事件；主线程回退 `EditorWorker(null)` 不发 postMessage 且必然打印 "Could not create web worker" 警告，与实测三者不相容。剩余 advisory 见下，均不阻断局部验收。

## Evidence

| 验收项 | 判定 | 独立证据 |
|---|---|---|
| 冻结文件与输入 | PASS | `qa-monaco-92-static-final.log:1–5`：`release/` 63/63、manifest SHA-256 `fd4fff2c1e9a1fd4a4e7c091cd7e776ada25aaaf54fd64cc7b3e09687f8216f2`；`release-rebuild/` 63/63 对照一致（未另构建、未拿它跑浏览器）；基线/候选 `src` 168、`packages` 51、`tests` 210 个文件逐字节相同。候选锁 SHA-256 `4c10cb2c0c822b2bb64fb9164ce185eeea7bff7247071a9bdaab3ab29a99cf9a`，仅 DOMPurify 一条记录的 `version/resolved/integrity` 改变，Monaco 仍 0.57.0。 |
| 生产依赖审计与窄解析规则 | PASS（存档及实际产物） | `qa-monaco-92-static-final.log:5–7`；`monaco-dompurify-91/evidence/{candidate,baseline}-audit.json`：候选总 0、存档 `candidate-dependency-exits.txt:3` audit 0；基线 1 low + 1 high，`baseline-exits.txt:4` audit 1。核对原始 JSON 和退出存档，本轮未重新请求 registry。`candidate/scripts/monaco-purify.ts:27–82` 校验实际 wrapper、版本、路径、来源/SRI、ESM SHA，重定向唯一相对导入并拒绝旧文件加载；`candidate/vite.config.ts` 注册于主、预打包及 Worker 图。 |
| 双 HTML 入口、发布 JS 正/负对照 | PASS | `qa-monaco-92-static-final.log:8–15`：`index.html` 的 HTML 与静态闭包同为 `main-VXluMg8a.js` + `modulepreload-polyfill-P2Xu9kJm.js`，另 19 个 manifest 动态可达；`canvas-runtime.html` 静态为 `runtime-CkjADSPY.js` + 同一 polyfill，动态 0。发布 27 JS，只有 `editor.api-DPJdZ7fV.js` 含 3.5.1 版本赋值和官方 ESM SHA `28fc777156fb3fcd565e6cd6521743b8928191517ea795c8a86913bfd1c8b8d7` 对应的 6099 个 VLQ 生成段；候选未见旧路径/哈希/生成标记。基线独立检出旧副本 4970 段和 3.4.15 版本赋值，证明扫描有正对照；旧副本仍可存在于未发布的 Monaco 安装包。两个无映射的 Vite/Rolldown 运行时小文件单独扫生成字节。 |
| 四 Worker 生成归属 | PASS（静态） | `qa-monaco-92-static-final.log:31–34`：editor/JSON/CSS/TS 入口映射分别 10/13/13/12 段，各自 JS 与基线逐字节相同，无任一版本净化器映射或版本赋值；`monaco-Cst4kxeM.js` 引用四种，语言 mode chunk 各自引用 JSON/CSS/TS。它们是实际 Worker 产物，不是应用另一个 `method-worker`。 |
| 开发离线冷暖 | PASS（离线证据） | `qa-monaco-92-static-final.log:16–30`：实际扫描 141 个 JS，`format-DKAKPAXL.js` 唯一有新版赋值、相同官方 ESM 的 7531 段，未见旧副本。重新读取 `_metadata.json` 为 `hash=3cd08c4a`、`browserHash=9bddba2e`、52 optimized + 89 chunks；冷暖归属报告逐字节相同。上游原始 `candidate-dev-optimize.log:2–5` 记录生成，独立进程的 `candidate-dev-cache-reuse.log:2–3` 记录 `Hash is consistent. Skipping.`；QA 复核已存数据，未再次执行预打包或启动 dev HTTP。 |
| 真实 Chrome JS / TSX + TS Worker | PASS | Browser 3（Google Chrome extension）、Tab 4。普通 JS `const qaSample = "hello";` 下一行 `qaSample.` 显示 `String.at(index: number)`、`charAt`、`concat`、`length`。TSX 视图普通类型样本 `qaItem.` 显示 `count (property) count: number` 与 `label`，并实际输入带 `<section>QA sample</section>` 的 TSX，见工具内联截图及下方 DOM。调用由 `typescript/languageFeatures.js:315` 进入 `getCompletionsAtPosition`，不是普通词典补全；同源 `ts.worker-DvEKW8Yk.js` 两阶段各有请求。仅启用了本地合成应用的产品内置 TSX 模板，未保存/执行测例代码。 |
| 真实 Chrome CSS + CSS Worker | PASS | 普通页面 CSS 的 `.qa-sample { col` 显示 `color`、`column-gap`、`color-scheme` 等样式属性及编辑器行号。是 `common/lspLanguageFeatures.js:115` → CSS `doComplete` 的语言服务行为，不是把 CSS 验证按钮的结果当 Worker；同次有 CSS mode 与 `css.worker-DwfUZ3fB.js` 请求。测试输入为暂存草稿，未点击保存。 |
| 真实 Chrome JSON + JSON Worker | PASS | `Schema` → 展开「应用定义 · JSON」，等待行号及代理输入出现。未点击「校验并应用」；同一输入先造普通 JSON 语法错误，出现红色语法标记，修正为仅含 `"qaSample": true` 的有效 JSON 后消失。`common/lspLanguageFeatures.js:65` → JSON `doValidation` 对应此类标记；同次有 JSON mode 和 `json.worker-CV9fqkUp.js` 请求，非应用 Schema 校验。 |
| 真实 Chrome 普通 Markdown | PASS（Monaco 文档渲染） | TSX 输入普通参数文档 `/** **QA bold** and \`QA code\` */`，在调用处键入 `qaHello(`：真实签名提示 `qaHello(label: string): string`，截图显示 `QA bold` 为粗体、`QA code` 为内联代码样式，未把 Markdown 源标记作为普通文本显示。`typescript/languageFeatures.js:451–481` 提供签名文档，`parameterHintsWidget.js:175–193,225–233` 调 Markdown renderer，`base/browser/markdownRenderer.js:169–179` 经 `safeSetInnerHtml`；冻结映射独立确认该净化器为 3.5.1。这里验的是 Monaco 参数文档，不宣称产品有 Markdown 文件编辑器，也未做攻击载荷回归。 |
| 真实 Chrome 通用 Editor Worker | PASS（功能 + 线程，经 #93 原始产物） | #92 TSX 注释 `http://127.0.0.1:53910/` 呈下划线链接，同源请求日志 `qa-monaco-92-browser-requests.log:23,33`。线程归属由 #93 补交的原始产物闭合：`qa-monaco-93-thread-raw/title.txt` 与截图（SHA `6a09a4ca…` 复算一致，QA 放大读取面板首行与 `TO #2` 消息）证实 `created=1 #2`、同 seq Request/Reply（59）、`FALLBACK_WARNINGS=0`；判读与回退排除见 `qa-monaco-93-qa-review.md`「补交原始产物后的复核更新」。 |

三类语言 Worker 的归属不是仅依据请求：TypeScript、JSON、CSS 的 manager 建立真实 Worker，`internal/common/workers.js:101–139` 用相应 label 选择并传入实例；`editor/standalone/browser/standaloneWebWorker.js:14–32` 把语言方法转成 `$fmr`。通用同步回退只创建 `EditorWorker(null)`，`editor/common/services/editorWebWorker.js:282–287` 没有 foreign module 便拒绝 `$fmr`，不能提供观察到的诊断或语言补全。故在默认候选构建、同一 Chrome 会话中，语义输出 + 无对应主线程退路 + 同源代码归属足以签这三类语言服务；没有抓包式 RPC 记录。

### 浏览器原始记录与收尾

- 仅 `release/` 的 63 份 SHA 通过后放入 `JyZCp2` 的内存静态服务，绑定 `127.0.0.1:53910`，无 API 代理。合成应用 `application-1`、「新建应用」、`home`；未触碰现有页面、共享数据、后端或 #80。`qa-monaco-92-browser-requests.log` 是 TaskOutput 的原始 stdout 快照，只有静态脚本/样式/资源（独立 favicon 404）。
- 下方为浏览器 `mcp__browser__dom_cua_get_visible_dom` 输出摘行；完整交互和截图由 WorkBuddy 返回为会话内联原始证据，没有本地图片文件。浏览器截图中包括：JS String 成员；CSS 属性；JSON 症状及恢复前后；TSX 类型成员；TSX 链接下划线；普通 Markdown 签名和实际 TSX 编辑。DOM 快照未暴露部分补全/格式化菜单，故这些项以截图及静态调用链结合佐证。

```text
<textarea node_id=18 aria-label="页面动作源码" role="textbox" value="const qaSample = &quot;hello&quot;;&#10;qaSample." disabled="false" readonly="false" required="false" />
<textarea node_id=53 aria-label="普通页面 CSS 源码" role="textbox" value=":root {.qa-sample { col}&#10;;  margin: 16px;&#10;}" disabled="false" readonly="false" required="false" />
<textarea node_id=3 aria-label="应用定义 · JSON" role="textbox" value="{&#10;    &quot;qaSample&quot;: true&#10;    }&#10;" disabled="false" readonly="false" required="false" />
<span node_id=5>qaHello(</span>
<span node_id=6>label: string</span>
<span node_id=7>): string</span>
<textarea node_id=3 aria-label="页面 React 代码" role="textbox" value="export default function QaPage() { return &lt;section&gt;QA sample&lt;/section&gt;; }" disabled="false" readonly="false" required="false" />
```

- `candidate/src/ui/CodeEditor.tsx:108–139,225–253` 区分临时纯文本输入与 ready Monaco：后者自身也用原生 textarea 作输入代理，所以不会以 DOM 出现 textarea 判降级。实际证据为行号、着色、应用草稿同步、语言服务和 Markdown 签名。老手路径：打开各代码编辑区并调用补全，不需保存；找错路径：JSON 标记由错误→修正恢复，内联与展开共用草稿。未做完整视觉、键盘/读屏或多端验收。
- `tabs_finalize` 只关闭 Browser 3 / Tab 4；`TaskStop` 只停自有 `JyZCp2`（killed，无自然退出码）。PowerShell 查询 `Get-NetTCPConnection` 显示专用端口 53910 监听数 0。`git diff --binary HEAD | git hash-object --stdin` 前后均 `306503f9b02a66956f68a744e8ccca571544d085`，最终 exit 0。QA 只写 `outputs/qa-monaco-92-*`，未改候选、共享实现或测试。

### 命令和误差边界

- 正式静态复核：`python3 -u outputs/qa-monaco-92-audit.py`，配 `set -o pipefail` 与 `tee` 记录，`qa-monaco-92-static-final.log:35–36` 为真实 `audit_exit=0`。前次检查器将两个运行时小文件误认为一定带 `.map`；初次 `qa-monaco-92-static.log` 和再查 `qa-monaco-92-static-recheck.log` 均未通过。正式版对无映射文件检查生成字节，保留映射检出、旧版正对照和 Worker 比对，不改制品或应用。早期工具任务 `uj2APB` 的延后通知确认 exit 1；TaskOutput 句柄已失效，未取得其 stdout/stderr，该次不计通过。
- #91 的 npm ci、tsc、构建、6 条良性夹具、166/166 定向、两侧 179 文件 / 2472 pass / 3 pending 的全量结果仍为实现者执行；本轮不重跑仓库全门禁/覆盖率/构建，不把其计入独立浏览器结果。历史 G01 命中仍未豁免。

## Advisory

- #93 观察器 README 版本/SHA 自述不一致（称成功运行为 v5、后续加 JSON 镜像，却把当前 7990 字节版本 SHA `2fa7e7c7…` 标为成功运行版本）。`verdict()` 在旧版与当前版逐字相同，title 含义不受影响；建议修正标注，避免审计混淆。
- 未注入入口对照未完成：对照页 `qa-monaco-93-thread/control/` 只加载到编辑器入口，未进入页面代码编辑状态，README 已诚实标注、不算完整对照通过。`FALLBACK_WARNINGS=0` + `created=1` + 同 seq 往返已逻辑排除主线程回退，对照属加固项，建议后续补。
- 线程证据为单一样本、诊断页含观察脚本，非原样发布入口；是 Worker 可用性的存在性证明，不是统计指标。无 `trace.events` 机器可读 JSON 镜像（重复运行未触发，未伪造），`title.txt` 已是机器可读原始输出。
- 启动 HTML 闭包和 Monaco 按需请求已检查，不是 Lighthouse/LCP/INP 证据。制品自检的体积数字不代替性能门限或 #80 的实测。本 pass 不解除 #53 生产 NO-GO：共享树 audit high、跨租户、性能 P95、兼容矩阵与 #80 交接仍未完成。
- #93 后续报告 `outputs/qa-monaco-93-worker-thread-evidence.md` 声称补录到同 seq 的 `$computeLinks` 请求/回复（`seq=59`），但原始标题/面板未持久化为可核验产物；独立复核见 `outputs/qa-monaco-93-qa-review.md`。当前环境尝试只读复现返回 GUI `LLM: timeout`，诊断端口 53911 已关闭；观察器源码通过静态审阅，原始运行结果未通过，阻断不变（该条为补交前的历史记录，最终以「补交原始产物后的复核更新」解除阻断结论为准）。

## 四态覆盖

- **检查过，无额外问题：** 冻结文件、锁和审计存档、两个入口、四 Worker 生成归属、开发冷热存档、Chrome 普通 Markdown 与 JS/TSX/JSON/CSS，三类语言 Worker 输出；通用 Editor Worker 线程/RPC（#93 原始产物，本轮复核）。
- **已修并复检：** 依赖及发布/开发净化器修复在候选隔离范围独立复检；共享树未改。QA 检查器缺失映射假设已修并成功重跑。#93 观察器包装与源钩子经静态复核通过；补交原始产物后通用 Worker 阻断消项，详见 `outputs/qa-monaco-93-qa-review.md`。
- **发现未解决：** 无阻断级问题。advisory：对照页未完成、README 版本 SHA 标注不一致、线程证据单一样本，均见上。
- **未检查：** 真实 dev Worker 运行时、独立端到端性能/可访问性/设备矩阵、全量项目门禁、漏洞复现、真实后端及生产操作；不在冻结专项授权内或缺工具，不计通过。
