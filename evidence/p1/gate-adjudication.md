# 门禁命中裁决（按 waiver-protocol：判误报要写清为何安全，不删规则、不加全局 ignore）

评审人：QA 严过关 | 日期：2026-11-30

## 1) 后端工程门禁 E01–E38（权威范围 = dimlu-core，77 文件）
- 命令：`python3 scripts/gates/gates_engineering.py --root <dimlu-core 副本> --min-sev P0`
- 结果：退出码 0，38/38 PASS，P0 零命中 → `gates-engineering-backend-p0.log`
- 判定：**通过**。AC-26 满足。

## 2) 全 monorepo 工程门禁（root=项目根，会把 src/ 误判为后端）

命中 3 类，逐条裁决：

### E29 敏感端点无限流（13 处）— 误报
- 规则 `SENSITIVE_ROUTE` 匹配字符串字面量 `login`/`payment`/`code` 等；`is_backend()` 把路径含 `api`/`route`/`worker` 的**前端 TS 文件**判为后端（gates_engineering.py:134-145）。
- 命中项全是 `src/router/routes.ts:35` 的保留字 `'login'`、路由定义、`src/api/*` 客户端文件、`packages/runtime/method-*` 前端 worker。
- 这些文件不含任何 HTTP 服务端端点；P1 契约 §1.2 明确无登录/支付端点。
- 为何安全：无对外敏感端点可被调用，rate limiter 不适用。与源码里 SECURITY-WAIVER E29 注释一致。

### E30 危险 HTML 注入（11 处）— 误报（已实现消毒，规则未识别）
- `src/materials/rich-text-view.tsx:161` 用 `template.innerHTML = html` 解析，但随后 `renderNode()` 逐节点白名单重建：
  - `allowedTags` 白名单（23 个安全标签）、`droppedTags`（script/style/svg/iframe 等直接丢弃）；
  - `safeAttributes()` 过滤 style（仅安全属性）、href/src（`safeUrl` 拒绝 javascript:/data:)；
  - 最终用 React `createElement` 输出，**从不把原始字符串注入 DOM**。
- 规则 `SANITIZER` 只认 DOMPurify/sanitize/escapeHtml 字样，未识别自研白名单消毒器 → 误报。
- 其余 10 处都在 `tests/*.test.ts(x)`，是测试 fixture 里的 HTML 字符串，非渲染路径。

### E33 幂等键无冲突处理（1 处，`src/api/release.ts:1`）— 误报
- 规则因文件含 `Idempotency-Key` 字样且路径含 `api` 判为后端，又无 409/conflict 字样而命中。
- 实际：前端是**客户端**，409 冲突由 `src/api/client.ts:182-190` 统一抛 `ApiClientError(code='REVISION_CONFLICT')`，`src/api/draft.ts:33-52 conflictDetail()` + `resolveImportConflict()` 处理三选一；后端侧 `ReleaseService:70-71,110-112` 与 `DraftImportService:63-68` 明确返回 409。E2E 已实测异体重放 409、导入冲突 409 附双方 hash。
- 为何安全：冲突处理存在于客户端错误层与后端服务层，规则的文件级启发式不适用。

## 3) G 系列界面门禁（全仓库 419 文件）— 非本次 P1 新增范围

UI_EXIT=1，5/20 通过。逐条看与 P1 交付面的关系：

- G01 emoji 23 处：命中 `src/materials/rate.tsx`、`src/materials/materials.css` 的 `★` 与多处测试 fixture 的 `😀`；**P1 新增源码（src/api/*、src/router/*、DraftConflictDialog.tsx、packages/editor/draft-remote.ts）零 emoji**（已专项 grep 验证）。`★` 是评分星标 aria-hidden 装饰，非 UI 功能图标。→ 存量问题，非 P1 缺陷。
- G02/G03/G05/G06/G07/G09/G13/G17/G18/G19：均为 2026-11-21~28 存量代码（App.tsx 1854 行、Renderer.tsx 684 行等），P1 新增文件 ≤300 行（client.ts 232 / release.ts 138 / DraftConflictDialog.tsx 160 / project-storage.ts 535*）。*project-storage.ts 是本次改造的既有文件（535 行），属 AC-24「≤300 行」例外，需主理人裁决是否拆分或登记豁免。
- G08 图标库：规则白名单写 RemixIcon，但 P1-SPEC §0.2 锁定 lucide-react；P1 新文件确实用 lucide-react 单一库。→ 规则配置与 Spec 冲突，判误报（不构成混用）。
- G10 测试反作弊：3 处 `it.skip` 全在 `tests/data-definition-authoring.test.tsx`（11-27）、`tests/project-storage-acceptance.test.tsx`（11-25）等**存量文件**；5 个 P1 新增测试文件 skip 数均为 0。→ 非本次引入，记 advisory。
- G12 孤儿文件 sucrase-internals.d.ts：存量类型声明，非 P1。
- G15 改动范围 513 行 > 400：P1 跨前后端多文件闭环，属预期规模，非「顺手重构」。

## 裁决汇总
- 后端 P0（AC-26）：**通过**
- 全仓 E29/E30/E33：误报，理由如上，未删规则、未加 ignore
- G 系列：存量技术债为主，唯一需主理人裁决项 = project-storage.ts 超 300 行（AC-24）
