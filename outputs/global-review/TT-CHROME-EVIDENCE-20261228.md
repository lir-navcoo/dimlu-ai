# F-07 Trusted Types 二期真实 Chrome 实测证据（2026-12-28）

- 方法：真实 Chrome（`C:/Program Files/Google/Chrome/Application/chrome.exe`，headless + `puppeteer-core`）加载 `dist/` 真实构建产物，本地 HTTP 服务下发一期 CSP + `require-trusted-types-for 'script'; trusted-types dimlu-inert-html`；采集 console error / pageerror / 页面正文。
- 同时曾为 `src/materials/rich-text-view.tsx` 的 inert `template.innerHTML` 包装命名 policy `dimlu-inert-html`（`createHTML` 仅透传字符串给 inert 模板，安全边界仍是 `renderNode` 白名单重建）；因实测确认存在更前置阻断，已回滚该包装以免留下孤儿代码。

## 实测结果

| 路由 | TT 违规 / 页面结果 |
|---|---|
| `/` | `This document requires 'TrustedScript' assignment. The action has been blocked.` + `EvalError: Evaluating a string as JavaScript violates the following Content Security Policy directive`；正文显示「应用启动失败：界面未能正常启动」；console 含 `Error compiling schema, function code: const schema2 = scope.schema[2]; ...`（Ajv `new Function` 动态编译） |
| `/canvas-runtime.html` | 无 TT 违规（纯文档壳） |
| `/__tt-probe.html` | 探针自身因内联 script 被一期 `script-src 'self'` 拦截（探针设计问题，非 TT 违规） |

## 判定

- **不能在现架构下直接启用 `require-trusted-types-for 'script'`**：第一位阻断是 Ajv 动态代码生成（`new Function`），在 TT 下必须为其提供 TrustedScript policy（等于对动态代码开白，失去 TT 意义）或整体换成解释型 JSON Schema 校验器（触及 C1/C2/C3/C9 校验链与性能预算）。
- 源码唯一 DOM sink `template.innerHTML` 不是本轮阻断主因；包装 policy 可解但单独启用 TT 仍会使首屏崩溃。
- 结论：**维持 CSP 一期**（`default-src 'self'; script-src 'self'; ...` + 条件 HSTS + nosniff + Referrer-Policy），二期保持未启用并登记真实证据，不写「已闭合」。
- 复现脚本：`outputs/tt-chrome-verify.mjs`（本地验证产物，未入库）；文档登记 `docs/deployment.md` §14。
