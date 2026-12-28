# 前端全局代码评审（只读）

- 评审人：贾思敏（mvp-dev-expert-team-frontend）
- 日期：2026-12-19
- 项目根：`D:/Projects/dimlu-ai`
- 评审范围：`src/**`、`packages/**`、`tests/**`（209 个 `*.test.ts(x)`）、`vite.config.ts`、`package.json`；覆盖编辑器/画布/物料/C9 扩展 SDK/C3 图编辑器/C4 冲突弹层/C6 数据后台四页。
- 方法：静态检索 + 现有 `dist/` 构建产物核算 + Node 22 对扩展 policy 的定向探针。未运行 `npm test` / `npm run build`（避免改动产物），未改任何代码或文档，未 git 提交。所有结论标注「代码证据」或「静态推断」。

## 总览

| 级别 | 数量 | 编号 |
|---|---:|---|
| P0 | 0 | — |
| P1 | 4 | F-01、F-02、F-03、F-04 |
| P2 | 8 | F-05、F-06、F-07、F-08、F-09、F-10、F-11、F-12 |
| P3 | 1 | F-13 |
| 合计 | 13 | — |

**前端整体 verdict：`fail`**。理由：存在 1 条可造成用户编辑丢失的双视图保存缺陷（F-01）、1 条使「独立 chunk / 懒加载」在真实构建中失效并导致首屏 JS 约 572.8KB(gz)、为 180KB 预算 3.18 倍的缺陷（F-02）、1 条扩展 SDK AST policy 可被括号访问与非递归扫描绕过的缺陷（F-03），以及 1 条导出失败后数据后台停留在错误态且「重试」无效的路径（F-04）。四项均为 P1，需修完后复评。

### Top 3 优先修项

1. **F-01** 图/JSON 双视图保存旧 payload：在 JSON 源码视图里点「保存到草稿」会用旧 `payload` 覆盖草稿，直接丢用户编辑。
2. **F-02** 构建产物中入口块静态 import `flow-editor` chunk，`dist/index.html` 还 modulepreload 它；懒加载与 180KB 首屏预算同时失守，预算脚本只查 chunk 存在/大小，给出假绿。
3. **F-03** 扩展 policy 对 `globalThis['eval']` / `globalThis['fetch']` / `el['innerHTML']` / `globalThis['localStorage']` 等括号写法不拦截，且 CLI 只扫 `src/` 顶层文件；E-EXT-01..04 未真闭合。

---

## P1 发现

### F-01 [P1] JSON 源码视图保存时写入旧 payload，用户编辑可丢失

- **位置**：`src/flow-editor/FlowEditorDialog.tsx:70`、`:98-120`、`:122-127`、`:261-270`
- **证据**：
  - `FlowSourceView` 的 `onTextChange` 回调只执行 `setSourceText(value)` / `setSourceDirty(true)` / `setSourceProblems(...)`（`FlowEditorDialog.tsx:265-269`），**从不更新 `payload`**。
  - `dirty = serialize(payload) !== savedJson`（`:70`），`save()` 执行 `document.setFlowsDeclaration(payload, ...)`（`:122-125`）。
  - 源码脏时只有切回图视图（`switchView('graph')`，`:98-118`）才会 `apply(parsed)` 把 `sourceText` 写进 `payload`。
  - 因此：若先在图视图做过编辑（`payload` 已脏 → 保存按钮可用），再切到 JSON 源码视图修改一段**合法** JSON，直接点「保存到草稿」，保存的是旧 `payload`，源码编辑被静默丢弃；若没有图编辑，`dirty` 仍为 false，保存按钮禁用，源码视图里无法直接保存。
  - 现有测试 `tests/flow-editor-dual-view.test.tsx:118-145` 只在源码视图保存「图编辑后的 payload」，`:176-195` 验证源码编辑需切回图视图才被接收；**没有覆盖「源码视图内直接保存」**。
- **影响**：用户可见的数据丢失；违反「图/JSON 等价读写、同一份 draft 声明」契约（AC-OR-20）。静态推断的交互路径，代码分支明确。
- **修复建议**：`save()` 前统一归一化——若 `sourceDirty`，先按 `switchView('graph')` 的解析/校验流程把 `sourceText` 全量重解析进 `payload`（有 `sourceProblems` 时禁用保存并就地展示），再用 `payload` 保存；同时把 `sourceDirty` 纳入 `dirty` 计算，让源码视图单独编辑也能保存。补一条「图编辑 + 源码编辑 → 源码视图直接保存」的回归测试。

### F-02 [P1] 独立 chunk 仍被入口静态 import，懒加载失效、首屏预算 3.18×

- **位置**：`vite.config.ts:35-49`、`src/editor/FlowEditorEntry.tsx:9`、`src/App.tsx:95`、`dist/index.html:9-13`、`dist/assets/main-XmSa9DJ1.js:1`、`dist/assets/main-aV_Ii8Ba.js:1`
- **证据**：
  - 配置声称 `flow-editor` / `admin-console` 独立 chunk 且「不进运行时首屏 180KB(gz) 预算」（`vite.config.ts:32-44`）；入口用 `React.lazy`（`FlowEditorEntry.tsx:9`、`App.tsx:95`）。
  - 实测 `dist/index.html:12` 有 `<link rel="modulepreload" href="/assets/flow-editor-BWc3pBYf.js">` 及对应 CSS（`:13`）。
  - 实测启动入口 `dist/assets/main-XmSa9DJ1.js` 直接 `from"./flow-editor-BWc3pBYf.js"`；主块 `dist/assets/main-aV_Ii8Ba.js` 直接 `from"./flow-editor-BWc3pBYf.js"`、`from"./admin-console-Dpktg3Ar.js"`、`from"./rich-text-view-Cs_iGaEK.js"`。
  - gzip 实测（Node `zlib.gzipSync`，当前 `dist/`）：bootstrap 927B + rolldown 512B + polyfill 389B + main 343,486B + flow-editor 179,458B + admin-console 19,067B + rich-text-view 42,745B = **586,584B ≈ 572.8KB(gz)**，相对 180KB(184,320B) 预算为 **3.18×**（即使按 250KB 口径也超）。
  - 预算脚本 `scripts/check-flow-editor-budget.mjs:13-21` 和 `scripts/check-admin-console-budget.mjs:14-22` 只检查「chunk 文件存在 + 自身 gzip ≤250KB」，不检查是否被入口静态引用；本次实测两脚本均 PASS（175.3KB / 18.6KB），是假绿。
- **影响**：首屏下载/解析成本远超预算，LCP/INP 预算无法成立；`React.lazy` 只剩源码形态，运行时并未来延迟加载。证据来自真实构建产物，非推断。
- **修复建议**：把 `advancedChunks` 的 `flow-editor` / `admin-console` 分组改为不捕获入口共享模块的策略（或移除分组，只保留动态 import 自然分包），确保 `dist/index.html` 不出现这两个 chunk 的 modulepreload，且两个入口块的静态 `from` 列表不含它们；预算脚本增加「入口静态依赖图断言」：从 `dist/index.html` 的 module script 递归解析静态 import，若命中受预算 chunk 则 build 失败；首屏预算按同一请求集合核算 ≤180KB(gz)。

### F-03 [P1] 扩展 SDK AST policy 可被括号/计算属性写法绕过，CLI 只扫顶层源码

- **位置**：`packages/extension-sdk/src/policy/source.ts:40-79`、`packages/extension-cli/src/commands.ts:43-49`、`tests/extension-policy.test.ts:74-109`
- **证据**：
  - `source.ts` 的判定只覆盖点调用（`callee.endsWith('.eval')`、`NETWORK_TAIL` 按 `.` 取尾段）、`ts.isIdentifier(node) && STORAGE_NAMES.test(node.text)`、`node.name.getText(sf) === DANGEROUS_HTML_PROP`、以及 `text(node).split('.').pop()` 与 HTML_NAMES 的全等匹配。
  - Node 22 定向探针（`node --experimental-strip-types` 直接调用 `lintExtensionSource`）实测返回 `[]`（零 issue）的输入：
    - `globalThis["fetch"]("https://example.com/data");` → E-EXT-02 未命中
    - `const f = globalThis["fetch"]; f("https://example.com/data");` → 未命中
    - `globalThis["localStorage"].setItem("k","v");` → E-EXT-03 未命中
    - `const x = { ["dangerouslySetInnerHTML"]: { __html: v } };` → E-EXT-04 未命中
    - `el["innerHTML"] = v;` → E-EXT-04 未命中
    - `document["write"]("x");` → E-EXT-04 未命中
    - `globalThis["eval"]("1+1");`、`const e = globalThis["eval"]; e("1+1");` → E-EXT-01 未命中
  - `commands.ts:43-49` 的 `sourceFiles()` 用 `readdirSync(srcDir).filter(/\.(ts|tsx|js|jsx)$/)`，**不递归**；`src/utils/evil.ts` 之类的嵌套源码根本不进入 `checkExtensionPackage`。
  - 测试 `tests/extension-policy.test.ts:101-109` 仅补了 `window.XMLHttpRequest` / `document["cookie"]` / `process.env` 等字面与点前缀样例，未覆盖上述括号绕过。
- **影响**：一旦宿主登记第三方扩展，E-EXT-01..04（动态代码、网络、存储、未消毒 HTML）可被轻易绕过；当前 `src/materials/extension-allowlist.generated.ts` 为空、未装扩展，故未定 P0，但「policy 真闭合」不成立。证据为实测探针输出。
- **修复建议**：在 `source.ts` 增加规范化 callee/属性名解析：对 `ts.isElementAccessExpression` 取字符串字面量参数参与 `NETWORK_TAIL` / `STORAGE_NAMES` / `HTML_NAMES` 匹配；把 `eval`、`Function`、动态 `import()` 与 `document.write` 的element-access 写法纳入 E-EXT-01/04；对解构赋值（`const { fetch: f } = globalThis`）做绑定来源追踪；`sourceFiles()` 改递归遍历并拒绝符号链接逃逸；补上述 7 条样例为回归测试。

### F-04 [P1] 导出失败后数据后台卡在错误态，「重试」只重载列表不清错误

- **位置**：`src/admin-console/data/useModelExport.ts:30-38`、`:44-46`、`src/admin-console/data/RowsPage.tsx:59`、`:98-99`、`:172`、`:240-241`
- **证据**：
  - `runExport` 失败分支 `setExportError(reason)`（`:36`）；hook 只导出 `clearExportNotice()`（`:44`），**没有清空 `exportError` 的方法**。
  - `RowsPage` 用 `shownError = error ?? exportError`（`:172`）决定整页错误态，`<ErrorBlock error={shownError} onRetry={refresh} />`（`:240-241`）。
  - `refresh = () => setReloadKey(k => k + 1)`（`:59`）；列表 effect 只 `setError(null)`（`:66`），不会清 `exportError`。
  - 因此一次导出网络失败/超时后，页面一直显示错误块；点「重试」触发的是列表重载，`exportError` 仍为真，错误块再次出现，除非用户再次点导出按钮（成功时 `setExportError(null)`，`:21`）否则无法回到列表。
  - 现有测试无任何 `exportError` / 导出失败 UI 用例（`grep` 命中 0）。
- **影响**：一次与数据行列表无关的导出失败，使数据管理页不可操作；「重试」按钮语义错误。代码证据充分。
- **修复建议**：导出错误与列表错误分层呈现——导出失败只更新顶部 `exportNotice`（用 `role="alert"` 就地提示「导出失败，请重试」），不要进入 `shownError`；或在 hook 暴露 `clearExportError`，并让 `refresh()` 同时清 `error` 与 `exportError`；补导出失败→列表仍可用、重试可恢复的组件测试。

---

## P2 发现

### F-05 [P2] 导出头缺失时 fail-open 判定成功；导出绕过统一 client 的 401/403 处理

- **位置**：`src/admin-console/data/exportCsv.ts:104-111`、`:117-124`
- **证据**：`verified = declaredTotal === null ? true : declaredTotal === rowCount`（`:124`），即 `X-Dimlu-Export-Total` 缺失/被代理剥离时直接报「导出完成」；专用 `fetch`（`:108`）不走 `defaultApiClient`，因此 401 单飞刷新、403 统一 ForbiddenNotice、统一超时/requestId 契约都不生效，只有本地 60s AbortController。
- **影响**：无法核对流式截断时误报成功；token 过期时只显示通用导出失败，用户需手动刷新页面。
- **修复建议**：`declaredTotal === null` 时 `verified=false` 并提示「无法核对完整性，请重试」；导出请求复用 `ApiClient` 的原始响应能力或在 `exportCsv` 内显式实现 401 刷新/403 通知，至少与 `client.ts` 对齐错误语义。

### F-06 [P2] React 依赖数组不完整，校验上下文/导航闭包可能读到旧文档

- **位置**：`src/flow-editor/FlowEditorDialog.tsx:60-63`、`src/App.tsx:848-882`
- **证据**：`validateContext` 的 `useMemo` 读作 `document.getSnapshot().plan.schema`，但依赖只有 `[document, payload]`（`:60-63`）；文档对象不变而外部声明（数据模型/连接）变化、`payload` 未变时，上下文与 `issues`（`:64-67`）不会重算。另一处 `useEffect` 注册 `dimlu:navigate-panel` 时调用闭包 `navigatePanel`，依赖仅 `[pageId, session]`（`:881`），而 `navigatePanel` 捕获 `document`、`setLayout`、`writeEditorRoute` 等。
- **影响**：共编/外部声明更新后流程校验可能基于旧上下文；跨应用切换后自定义导航事件可能写入旧文档或旧路由。静态推断，未实测复现。
- **修复建议**：让 `validateContext` 订阅文档快照版本（把 `document.getSnapshot()` 作为依赖或提升为 `useSyncExternalStore`）；`navigatePanel` 用 `useCallback` 并补全依赖，或事件 effect 直接依赖 `navigatePanel`。

### F-07 [P2] 无 CSP / Trusted Types 纵深防御

- **位置**：`index.html:1-208`、`canvas-runtime.html:1-13`；证据文件 `evidence/p1/production-readiness-20261202/nonfunctional/tools/lighthouse-static-5189.json:1576`
- **证据**：入口 HTML 无 `<meta http-equiv="Content-Security-Policy">`，仓库内（排除 `node_modules`/`dist`/`outputs`/`evidence`）无 CSP 配置；Lighthouse 审计明确记录 `No Content-Security-Policy header with Trusted Types directive found`。
- **影响**：富文本 allowlist 重建（`src/materials/rich-text-view.tsx:158-166`）与扩展 policy 是主要防线，但缺 CSP 时任何新增 DOM sink 都无第二道闸。
- **修复建议**：由部署层加 `Content-Security-Policy`（含 `default-src 'self'`、`script-src 'self'`、`frame-ancestors 'none'` / `require-trusted-types-for 'script'` 视实际内联脚本与 iframe 需求分期），并与 `canvas-runtime.html` 同源 iframe 白名单一起验收。

### F-08 [P2] 3 处 skip 测试，其中「非法草稿不落盘」不变量无等价覆盖

- **位置**：`tests/project-storage-acceptance.test.tsx:234-260`、`tests/data-definition-authoring.test.tsx:638`、`:668`
- **证据**：三条 `it.skip` 均有注释说明弹窗化后 owner 时序需重映射；其中 `project-storage-acceptance.test.tsx:249-259` 断言 `m.raw()` 不含「未提交草稿」且 remount 后草稿丢失。全仓搜索「未提交草稿」仅命中该 skip 用例与一处无关注释，注释所称的 `data-editor-acceptance` / `data-definition-authoring` 并无等价断言。
- **影响**：跨面板草稿泄漏到持久化的真实回归风险失去门禁；另两条覆盖跨分支 reentry 状态机的测试也处于未执行状态。
- **修复建议**：按弹窗生命周期重映射三条用例并解除 skip；在解禁前把「非法草稿不写入 localStorage、remount 后不复活」补成一条不依赖 App 全渲染时序的最小测试。

### F-09 [P2] 数据行组件测试用假 ETag 解析器且所有 etag 为 null，掩盖 #24→#25 真实 CAS 链

- **位置**：`tests/admin-console-rows.test.tsx:29-41`、`:60-62`、`:109-131`
- **证据**：`vi.mock('../src/admin-console/api')` 把 `rowVersionFromEtag` 替换成 `Number(etag.replace(/\D/g,''))`（`:40`），与真实 `versionFromETag` 的 `^"?v?(\d+)"?$` 解析不同；`okResult()` 恒返回 `etag: null`（`:61`），因此所有编辑用例都走 `?? outcome.data.version` 回退，真正的「详情 ETag → 编辑版本」路径从未执行。
- **影响**：`src/admin-console/api.ts:140-152` 与 `RowsPage.tsx:105-107` 的契约实现若回归（例如误用列表快照版本），现有测试不会失败。
- **修复建议**：组件测试不要 mock `rowVersionFromEtag`，至少新增一条 `getRow` 返回 `ETag: '"v7"'` 与 body `version:4` 不一致的用例，断言 PATCH 的 `If-Match` 为 `v7`；保留 `tests/api-client.test.ts:104-106` 的解析器单测。

### F-10 [P2] 分包测试只断言配置字符串与 chunk 大小，不验证真实延迟加载

- **位置**：`tests/flow-editor-split.test.ts:21-25`、`:48-61`、`tests/admin-console-chunk.test.ts:14-29`
- **证据**：前者断言 `entrySource` 含 `lazy(` / 动态 import，并断言 `dist/assets` 存在 `flow-editor*.js` 且 ≤250KB；后者只检查 `vite.config.ts` 文本和 package.json 脚本文本。两者都不检查 `dist/index.html` 的 modulepreload、也不检查入口块的静态 import 图——正是 F-02 能通过的原因。
- **影响**：「代码分割真生效」这一验收点实际上无门禁。
- **修复建议**：按 F-02 的修复建议增加产物依赖图断言，并把 `dist/index.html` 的预加载列表纳入测试；配置字符串断言可保留但不得单独作为通过依据。

### F-11 [P2] 流程编辑器「放弃修改」确认层未接管焦点

- **位置**：`src/flow-editor/FlowEditorDialog.tsx:273-289`
- **证据**：`confirmDiscard` 时在原 `Dialog.Popup` 内部追加 `<div role="alertdialog">`，没有 `aria-modal`、没有焦点移入逻辑、也没有独立 focus trap；`queueMicrotask` 焦点管理只在冲突弹层（`CoEditConflictDialog.tsx:32-35`、`ConflictDialog.tsx:32-35`）存在。
- **影响**：键盘用户触发 ESC/关闭后，焦点仍可能停留在被遮挡的底层按钮上，读屏用户也可能不知道确认层出现。
- **修复建议**：将确认层改为独立 Base UI `Dialog.Root`（`onOpenChange` 受控），或至少 `useEffect` 把焦点移到「继续编辑」按钮并在关闭时归还焦点。

### F-12 [P2] project-storage barrel 纪律存在类型层绕过

- **位置**：`packages/editor/project-storage.ts:1-22`、`src/editor/DraftConflictDialog.tsx:6`、`src/api/server-draft.ts:1`、`src/api/draft-remote.ts:14`
- **证据**：barrel 注释明确要求「所有调用方必须从本模块导入，不得绕过 barrel 直接引用深层模块」，但上述 src 文件直接从 `packages/editor/draft-remote` 导入 `ConflictChoice` / `DraftConflictState` / `DraftRemoteStore` / `DraftImportInput` 等。
- **影响**：目前均为 `import type`，不影响运行时 `vi.mock` 拦截（`tests/canvas-stage-app.test.tsx:21`、`tests/local-clipboard-app.test.tsx:21` 仍拦 barrel）；但一旦有人把类型改成值导入，拆分后的单一权威会被静默破坏。
- **修复建议**：把 src 侧这些导入统一改为从 `packages/editor/project-storage` barrel 获取，并加一条静态检查禁止 src 直接引用 `project-storage-*` / `draft-remote` 深层路径。

---

## P3 发现

### F-13 [P3] 共编/数据行冲突弹层逐行复制，形态一致但实现未复用

- **位置**：`src/editor/CoEditConflictDialog.tsx:37-107` 与 `src/admin-console/shared/ConflictDialog.tsx:37-110`
- **证据**：两份实现的 `Dialog.Root` 结构、className、文案、二选一动作、yield 二次确认、焦点 effect 几乎逐行相同（后者仅改标题与 aria-label）。`DraftConflictDialog.tsx`（三选一，导入冲突路径）语义不同，属合理独立形态。
- **影响**：当前 UX 形态确实全项目唯一（符合 C4 §8.3 / AC-CN-05），但后续修焦点、ESC、文案时容易只改一份，产生形态漂移。
- **修复建议**：抽一个共享 `TwoChoiceConflictDialog`，两处只传标题/版本/回调；保持三选一导入弹层独立。

---

## 已查无发现的维度（明确登记）

| 维度 | 结论与证据 |
|---|---|
| 产品代码 XSS / `dangerouslySetInnerHTML` | 已查无发现。生产代码零 `dangerouslySetInnerHTML`；唯一 `innerHTML` 写入是 `src/materials/rich-text-view.tsx:162` 的惰性 `<template>` 解析，随后 `renderNode`（`:134-149`）按 allowlist 重建 React 节点并过滤事件属性/协议（`safeUrl` `:64-77`）。 |
| token 落 localStorage | 已查无发现。`src/api/auth-token.ts:39-55` 只存模块内存变量；`localStorage` 用途为 layout、appKey→UUID 映射、回跳地址、草稿离线缓存，均非凭证。 |
| role claim 解析边界 | 已查无发现。`src/api/auth-token.ts:144-162` 校验 3 段 JWT、base64url→UTF-8、三值白名单；Node 22 实测无 padding 的 base64url 可被 `atob` 正常解析；login/refresh 响应 role 为权威且非法值不猜默认值（`:115-121`、`src/api/client.ts:306-307`）。 |
| 前端零翻译纪律 / 无 BPMN 生成 | 已查无发现。`src/flow-editor/**` 与 `packages/flow-model/**` 无 BPMN/Flowable/XML 产出；`packages/runtime/flow/translate.ts` 仅被 `dimlu-compiler/src/compile.ts:8` 的 node sidecar 引用，未被 `src/**` 引用。 |
| draft 读写链单一权威 | 主体已查无发现（F-12 为类型层遗留）。`packages/editor/project-storage.ts:1-22` 统一导出；两层 mock 通过 barrel 拦截（`tests/canvas-stage-app.test.tsx:21`、`tests/local-clipboard-app.test.tsx:21`）。 |
| 共编 409 弹层全项目唯一形态 | 形态已查无发现：C4 与 C6 都是「覆盖/让步 + 让步二次确认」同款；仅实现重复登记为 F-13。 |
| if-match ETag 来源（#24 非列表快照） | 已查无发现。`src/admin-console/data/RowsPage.tsx:105-107` 明确用 `getRow` 的 ETag 版本，注释说明列表快照可能陈旧；`src/admin-console/api.ts:140-152` 发送 `If-Match: vN`，服务端 `ETag.parse` 兼容裸值与 `"vN"`（`dimlu-core/.../common/api/ETag.java`）。 |
| 无本地数据缓存（数据后台） | 已查无发现。`src/admin-console/**` 无 `localStorage`/`sessionStorage`；每次进页由 `useEffect` 重新拉取（`RowsPage.tsx:64-85`）。 |
| 分页/筛选/导出行数核对（RFC4180） | 已查无发现。`src/admin-console/data/exportCsv.ts:26-43` 为引号感知计数器；`tests/admin-console-export.test.ts:19-31`、`:44-52` 覆盖表头、引号内换行、转义引号与 total 不一致。缺头 fail-open 另记 F-05。 |
| 文件下载退役后残留引用 | 已查无发现。`src/**`、`packages/**`、`tests/**` 中无退役下载 API 引用；仅 `exportCsv.ts:131-139` 保留 CSV blob 下载实现。 |
| event handler 泄漏 | 已查无发现。按文件统计 `addEventListener` 与 `removeEventListener` 次数，全部成对；唯一例外 `src/bootstrap.ts:58` 的 retry 监听随页面生命周期存在，符合预期。 |
| 异常路径 UI 卡死（除 F-04） | 已查无发现。抽样核对 `CanvasDocumentHost.tsx:60-65/168-176`、`FlowEditorDialog.tsx:138`、`RowFormDialog.tsx:67`、`ConfirmDialog.tsx:35` 均有受控关闭/清理路径。 |

---

## 复核命令与真实输出摘录

```text
# 预算脚本（当前 dist）
$ node scripts/check-flow-editor-budget.mjs
[flow-editor 预算] flow-editor-BWc3pBYf.js 175.3KB(gz) = 175.3KB(gz) / 上限 250KB(gz)
$ node scripts/check-admin-console-budget.mjs
[admin-console 预算] admin-console-Dpktg3Ar.js 18.6KB(gz) = 18.6KB(gz) / 上限 250KB(gz)

# 入口静态依赖（dist/assets）
main-XmSa9DJ1.js -> flow-editor-BWc3pBYf.js
main-aV_Ii8Ba.js -> rolldown-runtime-BWaJ3C7D.js, flow-editor-BWc3pBYf.js,
                     admin-console-Dpktg3Ar.js, rich-text-view-Cs_iGaEK.js

# 首屏静态导入 JS gzip 合计
927 + 512 + 389 + 343486 + 179458 + 19067 + 42745 = 586584 B = 572.8 KB(gz)  (预算 180KB)

# 扩展 policy 探针（lintExtensionSource 返回 [] = 未拦截）
bracketFetch [] / storage [] / html [] / inner [] / docWrite [] / evalBr [] / evalAlias []

# 测试规模
209 个 *.test.ts(x)，3 处 it.skip，0 处 it.only / describe.only
```

---

**署名**：贾思敏（前端工程师，mvp-dev-expert-team-frontend）
