# #94 共享工作树合入 RoleVerdict

**verdict: pass（实现与本地自检；生产仍 NO-GO）**。精确合入 #91/#92 已验收的 DOMPurify 双层修复，保留所有既有混合改动；未提交、未部署、未启动服务、未触碰 #80/#65、后端、`evidence/qa-*` 或 `outputs` 下既有证据。新证据只写 `outputs/shared-dompurify-94-*`。

## 合入范围

四文件从 `outputs/monaco-dompurify-91/candidate/` 白名单复制：`package.json`、`package-lock.json`、`vite.config.ts`，新增 `scripts/monaco-purify.ts`。隔离基线三个已存在文件的 SHA-1（git blob）与合入前共享文件逐字节一致：`2c7ec3d…`、`47095faa…`、`b74bdd6c…`（团队领队提供并核对）。

| 文件 | 改前 SHA-1 | 改后 SHA-1 |
|---|---|---|
| `package.json` | `900453a1bf2aed095d500bb64668e9b3f1a5c3d8` | `1a7635032ab123cb83e0c5a9dc303965b22e0cf0` |
| `package-lock.json` | `55e2209d4d1a19fd5f92791e8d96acff76b0b5d3` | `5cf890f6cc1a288007a9e1be8564e7f8bb04ebb8` |
| `vite.config.ts` | `137e467b8e5e6ef6b48b05f6da36e78a9db570ea` | `494c54a2695b721f32d7bc349fdae3c38755ec70` |
| `scripts/monaco-purify.ts` | 不存在 | `caf6679ba189812f39704850f09f84d31edc7064` |

`git diff --check -- package.json package-lock.json vite.config.ts` 通过；四个改后哈希均等于隔离候选。Node v22.22.2，npm 10.9.7。

## 命令与真实退出码

| 命令 | 退出码 | 输出 |
|---|---|---|
| `npm.cmd ci --global=false --ignore-scripts --no-audit --no-fund --userconfig=NUL --prefer-offline --cache $PWD/outputs/monaco-dompurify-91/npm-cache` | 1 | 安全删除保护阻止整棵 `node_modules/.bin` 清理：`SAFE_DELETE_BULK_CONFIRM_REQUIRED`，72 > 50。未绕过拦截。 |
| `npm.cmd install --global=false --ignore-scripts --no-audit --no-fund --userconfig=NUL --prefer-offline --cache $PWD/outputs/monaco-dompurify-91/npm-cache` | 0 | `added 2 packages, and changed 1 package`；共享安装目录 DOMPurify 3.5.1，`purify.es.mjs` SHA-256 `28fc777156fb3fcd565e6cd6521743b8928191517ea795c8a86913bfd1c8b8d7`。 |
| `npm.cmd ls monaco-editor dompurify --all --json` / `npm.cmd explain dompurify --json` | 0 / 0 | `outputs/shared-dompurify-94-ls.json`、`-explain.json`。 |
| `npm.cmd audit --omit=dev --audit-level=high --json --userconfig=NUL --registry=https://registry.npmjs.org --cache $PWD/outputs/monaco-dompurify-91/npm-cache` | 0 | `outputs/shared-dompurify-94-audit.json` 原始 JSON；漏洞计数 info/low/moderate/high/critical/total = 0/0/0/0/0/0。 |
| `node node_modules/typescript/bin/tsc --noEmit` | 0 | `outputs/shared-dompurify-94-tsc.log`。 |
| `node node_modules/vite/bin/vite.js build --manifest --sourcemap --outDir outputs/shared-dompurify-94-build` | 0 | 63 文件、manifest SHA-256 `4de46c3ecdfc7127024848ff56e5b332da77e99caeb13d6ea8246c7f47b06967`。 |
| 同一构建到 `-build-repeat` | 0 | 63/63 文件逐字节一致；第二次构建无首次目录扫描污染。 |
| 定向 Vitest 首次（默认模块缓存） | 1 | Vitest 启动前再次触发 `SAFE_DELETE_BULK_CONFIRM_REQUIRED`（833 个缓存文件），不是业务断言失败；未绕过保护。 |
| 同一定向 Vitest，加 `--fsModuleCachePath=outputs/shared-dompurify-94-vitest-cache` | 0 | 8 文件、166/166、0 失败、0 pending。 |
| 同配置全量 Vitest，同私有缓存 | 0 | 179 文件、2,475 项、2,472 通过、0 失败、3 pending。与 `#91` 隔离基线和候选计数一致。 |

测试统一设置 `NO_COLOR=1 DIMLU_DEV_API_PROXY=0`；定向和全量均保留项目配置中的默认池、4 worker、15 秒阈值，未改测试。定向文件为 `code-editor`、`page-code-panel`、`page-css`、`style-panel`、`data-panel`、`table-columns-editor`、`project-storage-app`、`editor-page-management-ui`。执行记录见 `outputs/shared-dompurify-94-exits.txt`。两次删除拦截均如实留档，没有使用 `dangerouslyDisableSandbox`、确认批量删除或手工清理。

## 产物归属

`outputs/shared-dompurify-94-modules.json` 核对两个 HTML 入口、动态/静态关系、27 个输出 JS 和四个 Worker：

- `assets/editor.api-Dhw3z_Am.js` 的 sourcemap 有来自已核实 `dompurify/dist/purify.es.mjs` 的 **6099 个生成映射段**，源内容 SHA-256 等于 `28fc777156fb3fcd565e6cd6521743b8928191517ea795c8a86913bfd1c8b8d7`；生成码含 3.5.1 版本赋值。
- 未发现旧 `monaco-editor/esm/vs/base/browser/dompurify/dompurify.js` 源路径、旧源哈希或 3.4.15 生成版本标识。新版位于首页动态可达关系，不在任何 HTML 的静态闭包。
- `editor/json/css/ts.worker` 四份 JS 与隔离基线逐字节一致，且生成映射中无 DOMPurify；Worker 哈希见 `outputs/shared-dompurify-94-worker-hashes.json`。这仍是静态产物证据，不替代真实 Worker 行为。

共享构建与隔离候选的 `editor.api` 文件名不同，隔离目录中还残留一个同名构建，可影响 Tailwind 自动扫描，导致共享构建的 CSS 多出 25 个 Tailwind 基础变量；源码、`tailwindcss`、`@tailwindcss/vite`、`vite` 和工具链安装内容均逐字节一致。重复构建结果稳定，CSS 差异不是本次净化器修复引起。

## 六类失效模式自检

| 类别 | 结论 |
|---|---|
| Happy-path 偏差 | npm 删除保护两次触发均有原始日志，随后用非删除式安装和私有缓存完成验证；无测试或门禁放宽。 |
| 沉默逻辑错误 | 新版映射、旧版否证、Worker 哈希、全量测试差集均为实际结果。浏览器真实验收仍属 #92 缺口。 |
| 幻觉依赖/接口 | 锁、SRI、本地安装 ESM 摘要、npm ls/explain、实际构建映射均已核对。 |
| 系统边界 | 无凭据/网络配置/后端/#80/#65 变更；只改四个白名单文件。 |
| 性能盲区 | 新版仍在动态块，不进入静态首屏；构建重复一致。未新增真实性能测量。 |
| 静默缺失 | TypeScript、构建、定向及全量测试实际退出码均为 0；启动器缓存拦截未吞错。 |

**放行边界**：本次是共享树实现自检，不是生产安全或浏览器验收。生产 NO-GO 不因本合入自动解除。
