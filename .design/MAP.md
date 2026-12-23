# 仓库地图  D:\Projects\dimlu-ai

代码文件 6244 · 总行数 7607728 · 页面 1505 · 测试 1130
清单文件：package.json

## 先读这 8 个
- `src/App.tsx` —— 入口：从这里能看清启动顺序与全局装配
- `src/bootstrap.ts` —— 入口：从这里能看清启动顺序与全局装配
- `src/main.tsx` —— 入口：从这里能看清启动顺序与全局装配
- `canvas-runtime.html` —— 页面：从这里能看清呈现层约定
- `index.html` —— 页面：从这里能看清呈现层约定
- `.build-application-chain-audit/canvas-runtime.html` —— 页面：从这里能看清呈现层约定
- `outputs/monaco-dompurify-91/dev-cache/deps/format-DKAKPAXL.js` —— 最长的文件（110379 行）：通常是最需要拆的
- `outputs/c6-acceptance/.vite-cache/deps/format-DUczMwXX.js` —— 最长的文件（110379 行）：通常是最需要拆的

## 目录角色
- `outputs/`  3010 文件 / 2884076 行
- `.cache-quarantine-outside/`  1228 文件 / 3422234 行
- `.workbuddy/`  719 文件 / 165354 行
- `dimlu-core/`  284 文件 / 26553 行
- `tests/`  239 文件 / 62789 行
- `src/`  213 文件 / 48942 行
- `dist-ui-check/`  114 文件 / 276793 行
- `packages/`  74 文件 / 12636 行
- `evidence/`  63 文件 / 138791 行
- `scripts/`  49 文件 / 13829 行
- `.build-application-chain-audit/`  31 文件 / 69322 行
- `.build-page-css-verification/`  31 文件 / 69322 行
- `.build-sidebar-scroll-verification/`  31 文件 / 69322 行
- `dist-p1-verify-203533/`  31 文件 / 69322 行
- `.build-verify-20261124/`  29 文件 / 69220 行

## 最长的文件（改动风险高）
- `outputs/monaco-dompurify-91/dev-cache/deps/format-DKAKPAXL.js`  110379 行
- `outputs/c6-acceptance/.vite-cache/deps/format-DUczMwXX.js`  110379 行
- `.cache-quarantine-outside/.cache-quarantine/.vite-ux-acceptance-stage-5187/deps/format-BGwWyUa6.js`  110131 行
- `.cache-quarantine-outside/.cache-quarantine/.vite-ux-acceptance-5188/deps/format-BGwWyUa6.js`  110131 行
- `.cache-quarantine-outside/.cache-quarantine/.vite/deps/format-BGwWyUa6.js`  110131 行
- `.cache-quarantine-outside/.cache-quarantine/.vite/deps_temp_35784a7a/format-BGwWyUa6.js`  110131 行

## 可执行脚本
- `dev` → vite --host 127.0.0.1
- `build` → node scripts/sync-flow-schema.mjs && tsc --noEmit && vite build && node scripts/check-flow-editor-budget.mjs && node scripts/check-admin-console-budget.mjs && node scripts/check-first-load-budget.mjs
- `gate:first-load` → node scripts/check-first-load-budget.mjs --strict
- `test` → vitest run
- `schema:export` → node --experimental-strip-types scripts/export-artifacts.ts
- `format` → prettier --write .
- `format:check` → prettier --check .
- `preview` → vite preview --host 127.0.0.1
