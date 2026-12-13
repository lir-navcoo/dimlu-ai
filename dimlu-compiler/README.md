# dimlu-compiler

P3 Node 编译 sidecar：无状态深度校验服务（`docs/specs/P3-SPEC-NODECOMPILE.md`，主理人已签）。
单进程、零 env、零持久化、不连 PG/Redis/RustFS；仅 compose 内网可达（9100，Nginx 不暴露）。

## 端点契约（P3-SPEC §5，实现以此为准）

| 端点 | 行为 |
|---|---|
| `POST /internal/compile` | 请求 `{"document": <ApplicationSchema>}`；HTTP 200 返回 `{ok, irFormat, compilerVersion, diagnostics:[{path,code,message}]}`（`ok == (diagnostics 为空)`；非空诊断不是 HTTP 错误）。**响应不含任何 hash/digest/ir 字段**——canonical/sha256 仍是 Java `CanonicalJson` 唯一实现（§5.2 能力缝红线） |
| `GET /internal/compile/health` | 200 `{"status":"ok","compilerVersion":"node-0.1.0"}`（§5.3，编排健康检查，不真编译） |

错误语义：请求形状非法 → 400 `{ok:false,error:"bad_request"}`；请求体 >2MB → 413（显式失败不截断，§5.2）；编译超出内部 deadline 2.5s → 500 `{ok:false,error:"timeout"}`（§7.1）；内部异常 → 500 `{ok:false,error:"internal"}`（不回显堆栈）。诊断 `path` 为 JSON Pointer，`code` 沿用前端码表原值，`message` 原样透传 TS 实现文案（§3.4）。

## 复用方式（AC-14 / §5.4 防漂移根基）

**不复制、不重写任何校验逻辑**。`dimlu-compiler/` 内没有 `.ts` 校验实现文件：

- `src/compile.ts` 只 import `packages/schema/validate.ts`（引用解析/表达式编译/类型收窄三条深度规则的语义权威）与 `src/materials.tsx` 的 `registry`（生产契约集构造，含 `extendedContracts`）。
- 编译路径上被间接复用的 TS 模块：`packages/runtime/expression.ts`（jsep）、`packages/runtime/page-actions.ts` + `packages/runtime/page-action-code.ts` + `src/code/compiler.ts`（sucrase 3.35.1）、`packages/runtime/application-methods.ts`、`packages/schema/validate-page.ts` 等——与浏览器侧同一份代码、同一把版本。
- 不 import `packages/react-runtime` 渲染器 / `packages/editor` / 任何 DOM API。`src/materials` 契约模块传递加载 React 组件定义是 §9 已知坑 1 的既定代价：**只加载不渲染**（Node 中无副作用，golden 46 条全等证明行为一致）。

### 与 §5.4 文字的两处实现注记

1. **registry 来源**：Spec §5.4 写「import `src/materials/index.ts` 的 `extendedContracts`」。实现时发现深度校验入口需要的是完整 `Registry`（基础组件契约 + `extendedContracts` + actions/transports/computations），其唯一构造点在 `src/materials.tsx` 的 `registry` 导出（`createRegistry(... extendedContracts ...)`）。因此 import 的是 `src/materials.tsx` 的 `registry`——它**包含** `extendedContracts`，是同一契约集的完整装配，语义零分叉。若按字面只 import `extendedContracts` 自行拼 registry，反而制造第二套装配（漂移风险）。前端 `tests/schema.test.ts` 等对拍基准用的也是这个 `registry`。
2. **CSS stub**：`src/materials/*.tsx` 带 `import './x.css'`（Vite 端合法）。`src/register.mjs` 用 `module.registerHooks` 把 `.css` 导入 stub 成空模块——纯加载层放行，不触碰任何语义模块。

### 版本锚定（§0.2，禁止 ^ 浮动进部署物）

`package.json` 全精确 pin：sucrase `3.35.1`、ajv `8.20.0`、jsep `1.6.0`、postcss `8.5.32`、postcss-selector-parser `7.2.1`、tsx `4.23.16`；`engines: >=22.23.4 <23`（本机实测 22.23.4）。独立 `package-lock.json`。

注意依赖解析层级：`packages/`、`src/` 的 import 从**仓库根 node_modules** 解析（与浏览器构建同一把 lock，这正是 ADR-0002「跑同一个 npm 包」的原意）；`dimlu-compiler/node_modules` 提供本目录精确 pin 与 tsx 运行时。镜像内两层 `npm ci`（见 Dockerfile）。

## 运行

```bash
# 开发/冒烟
npm start                 # 监听 0.0.0.0:9100
# 测试（服务单测 + golden 对拍）
npm test
# 类型检查
npm run typecheck         # tsc -p tsconfig.json --noEmit
# 镜像（构建上下文 = 仓库根）
docker build -f dimlu-compiler/Dockerfile -t dimlu-compiler:0.1.0 .
```

## 测试

- `test/server.test.ts`：端点契约形状（响应四键、无 hash 字段）、诊断结构、ok 语义、400/404/405、2MB→413、deadline 超时→500 timeout、内部异常→500 internal、健康检查。
- `test/golden.test.ts` + `fixtures/golden.ts`：**golden 对拍 46 条**（9 正 + 37 反，转写自前端既有测试用例：schema/form/data-source/node-logic/application-methods/shared-data-sources），逐条断言 **node 服务（HTTP 全链路）诊断 == 前端 `validateApplication` 直接调用输出**（AC-11），并覆盖 30 个 issue code。前端测试为隔离自建的 test registry（test.box/api.people）已映射到生产契约集（ui.text/ui.container/demo.peopleQuery）——服务只认生产 registry，golden 必须在生产 registry 上对拍。

## Java 侧对接提示（给贝洛奇）

- 健康探测：`GET /internal/compile/health`，连接 1s / 读取 3s，重试 3 次（§6.1）。
- 编译调用：`POST /internal/compile`，连接 1s / 读取 3s，无自动重试；200 + 非空诊断 → 422 VALIDATION_FAILED 原样映射 issues；超时/连接失败/非 200 → 503 `COMPILE_GATE_UNAVAILABLE`（fail-closed，§7.2）。
- `compilerVersion` 取白名单代码常量 `node-0.1.0`；`irFormat` 恒为 `application-schema@0.1`（§2.3）。
