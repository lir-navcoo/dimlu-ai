# 物料扩展开发者指南（C9 / P4-SPEC-EXTENSIBILITY）

面向扩展作者：如何从零加一个物料、本地预览、登记进宿主。契约见
`docs/specs/P4-SPEC-EXTENSIBILITY.md`，信任与安全取舍见 `docs/decisions/ADR-0012/0013/0014.md`。

## 1. 机制一句话

扩展是**独立 npm 包**（物料 React 组件 + Descriptor）。宿主在构建配置
`dimlu.extensions.allowlist` 声明**固定版本**，`collectExtensions()` 在**构建期**聚合成与
builtin 同构的 `ReactMaterials`；运行时加载的是宿主同源静态产物，无 CDN、无远程 descriptor。
加/升级物料要重新构建宿主——这是刻意的取舍，用来保住 bundle 签名、不可变与四道闸门。

## 2. 从零加一个物料

```bash
node --experimental-strip-types packages/extension-cli/src/main.ts init ./my-material
cd my-material
# 编辑 extension.descriptor.json 与 src/index.tsx
node --experimental-strip-types packages/extension-cli/src/main.ts validate .
node --experimental-strip-types packages/extension-cli/src/main.ts build .
```

`init` 从 `templates/material-starter/` 复制骨架（目录已存在则拒绝覆盖）。
`build` 计算 `dist/index.js` 的 sha256 并回填 Descriptor 的 `codeHash`，产出
`dist/extension.descriptor.json`。

物料组件用 SDK 的 `defineMaterial(type, render, contract)` 声明；数据只能来自 props 或
`useBinding()`（宿主注入）。SDK 不导出 `fetch` / API client / tenant / token 任何入口。

## 3. 登记进宿主

在宿主构建配置写入 allowlist（包名 + 固定版本，须与 lockfile 一致）：

```json
{ "dimlu": { "extensions": { "allowlist": [{ "name": "@acme/chart", "version": "1.0.0" }] } } }
```

构建期 `collectExtensions()` 读 allowlist → 解析包 Descriptor → 跑 policy → 合并
`materials`/`contracts`。**缺失引用、版本漂移、type 碰撞一律构建失败并指名字段**，
不静默跳过、不自动换版本。产物仍是 `ReactMaterials`（`Record<string, ComponentType<any>>`），
渲染链（`src/materials.tsx`）零改造。

宿主发布流程用装配器把声明落进应用 schema（AC-EX-03 的宿主侧消费者）：

```ts
import { assembleApplication } from '@dimlu/extension-sdk';
const { schema } = assembleApplication(appSchema, { builtin, allowlist, resolved });
// schema.extensions["dimlu:extensions"] 即签名声明，随编译 ir 进 bundle 被签名覆盖
```

CLI 的 `validate` 已内置 builtin 29 type 清单（`BUILTIN_MATERIAL_TYPES`，与
`src/materials/index.ts` 逐项比对防漂移），type 碰撞在 CLI 阶段即报 `E-EXT-08`。

## 4. 本地预览

```bash
cd my-material && npm link
cd <宿主仓库> && npm link @acme/chart
# allowlist 指向本地包名 + 版本
npm run dev    # 127.0.0.1:5173
node --experimental-strip-types packages/extension-cli/src/main.ts preview ./my-material
```

`preview` 只探测本地宿主可达；宿主不可达则报错退出，不静默降级。发布前再跑 `build`
生成 codeHash。全程不碰生产路径、不依赖 CDN。

## 5. Descriptor 字段（契约 §3.2）

| 字段 | 约束 |
|---|---|
| `id` / `name` | `@scope/name` npm 坐标，app 内唯一；`name` 须等于 `id` |
| `version` | 严格 semver（三段数字） |
| `type` | 固定 `material`；其它扩展类型本批不做 |
| `trust` | `bundled`（`builtin` 保留宿主内部）；`sandboxed` 编译期拒绝 |
| `codeHash` | `sha256:<64hex>`；包级指纹 + 每个 material 一份，构建期由 CLI 回填 |
| `license` | SPDX 白名单（MIT/Apache-2.0/BSD/ISC/MPL-2.0/CC0 等）；GPL 家族禁入 |
| `hostRange` / `sdkVersion` | semver range，编译期与宿主/SDK 版本校验，禁止 `latest`/`*` |
| `materials[]` | `type`（`ui.<Name>`，不得碰撞 builtin 29 个）、`entry`、codeHash、`contract`（props JSON Schema） |
| `capabilities` | 仅 `["render"]`；`data`/`api`/`storage` 编译期拒绝 |

Descriptor 全字段内嵌进 bundle 的 `ir.extensions["dimlu:extensions"]`，被 `schemaHash` +
`key_id` + `signature` 覆盖；扩展 JS 源码**不进 bundle**，只以 codeHash 引用
`/assets/extensions/<hash>.js`。bundle 九字段与验签边界零改动。

## 6. 四道闸门（编译期为主）

1. **编译期 policy**：`E-EXT-01..11` —— 禁 eval / 动态 import / fetch / XHR / WebSocket /
   localStorage / cookie / 未消毒 HTML；capabilities 仅 render、许可证非 GPL、codeHash 一致、
   type 不碰撞、图标仅 `lucide-react`、`sandboxed` 与版本不兼容拒绝。规则由 TS 权威签发，
   CLI 与 node sidecar 复用同一套函数；Java 只做结构校验。
2. **allowlist + lockfile**：固定版本、缺失/漂移大声失败。
3. **签名 + codeHash**：声明进签名、代码哈希引用；加载前比对，不符结构化报错且不降级为 builtin。
4. **供应链许可证**：SPDX 白名单 + 版本固定 + codeHash；Budibase/ToolJet 只可读设计禁搬代码，
   amis（Apache-2.0）可参照 Renderer 注册思路。

诊断形如 `src/index.tsx:12:E-EXT-02 禁网络调用：fetch`，非零退出。

## 7. 版本兼容矩阵（契约 §7.5）

| 宿主 | SDK 0.1.x | SDK 0.2.x |
|---|---|---|
| `0.1.x`（当前） | 兼容 | 拒绝：`E-EXT-11` 指名两个版本 |
| `0.2.x`（未来） | 待回签 | 待回签 |

禁止 `latest` 浮动；破坏性变更走新 ADR + 新主版本。

## 8. 诚实边界（本批不做）

- 运行时动态加载（CDN / 远程 descriptor）、iframe / Worker 沙箱（T2）：**未实现**，
  `trust=sandboxed` 编译期拒绝；不得把 bundled 扩展描述成「已沙箱化」。
- 主题扩展、逻辑节点 / 数据源 Connector 等其它扩展类型：**不做**。
- 扩展直连数据 / 开放 API / RBAC 联动 / 插件市场 / 计费 / 终端用户上传：**不做**。
  扩展只显示宿主喂给它的数据，`data.mode`（demo/platform）两模式路径一致。
- 失败语义：加载失败（hash 不符 / 缺资源）禁用该物料并结构化报错，不静默用 builtin 兜底。
