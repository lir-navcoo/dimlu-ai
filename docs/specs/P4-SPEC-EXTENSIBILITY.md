# P4 Spec（批次 3）：C9 开发者体验——物料扩展契约（规格即契约）

- 日期：2026-12-15
- 状态：**已锁定（主理人 2026-12-15 签字；§16 七项全按倾向签定，六项用户过目 + 一项架构师可定）**；锁定后本文件契约部分不可单方修改。后端/前端可追加「实现注记」小节，不得改契约字段；要改先回本文件，由主理人同步
- 作者：首席架构师 高见远
- 前置决策：`docs/specs/P1-SPEC.md` §4/§5.4/§6（发布状态机、禁止转换表、bundle 签名九字段）、`docs/specs/P3-SPEC-NODECOMPILE.md`（TS 语义权威、node sidecar、`gate_result`）、`docs/specs/P4-SPEC-OPENAPI.md`（C7 开放面/凭据/TenantContext）、`docs/specs/P4-SPEC-DATA.md`（C2 `data.mode` 双模式）、`docs/decisions/ADR-0009-node-compiler-sidecar.md`、`ADR-0010-open-api-credential-model.md`、`ADR-0011-dual-data-source.md`
- 上游依据：`outputs/gap-analysis/dimlu-capability-inventory.md` §9（域 9 开发者体验：bundle/API 契约强，**物料扩展仅源码级，无插件/SDK**）；`outputs/gap-analysis/competitor-matrix.md` §4/C9（共性缺口在「自定义组件/插件扩展」，明道云 8 类插件、amis Renderer 注册、微搭自定义组件为参照）；`outputs/gap-analysis/gap-synthesis.md`（C9 代码逃生舱已成熟，缺口是第三方可扩展机制）
- 契约归属：**扩展 descriptor schema `extension.v0.1.json`、命名空间 `dimlu:extensions`、可插拔 registry 契约、SDK/CLI 命令与类型契约、编译期 extension policy 规则集、allowlist 配置契约、bundle 内扩展声明与 codeHash 引用、版本兼容矩阵、扩展权限边界由本文件签发**。SDK/CLI 实现方可追加实现注记，不得改契约字段
- 范围边界：本批做**物料（renderer）一类扩展的「构建期可插拔 + 编译期门禁 + 签名引用」机制**（含 descriptor 契约、registry 演进、SDK/CLI 契约、安全四道闸门、兼容矩阵）。**不做**：运行时动态加载（CDN/远程 descriptor）、iframe/Worker 沙箱执行、插件市场/计费/远程签名服务、主题扩展、逻辑节点/数据源 Connector 等其它扩展类型、插件直连数据/开放 API（§14 全表）
- 工作树纪律：本 Spec 交付只新增 docs（本文件 + `ADR-0012` / `ADR-0013` / `ADR-0014`）；不改源码、门禁脚本、测试。§16 已由主理人裁定、契约锁定，三份 ADR 状态已转「已接受」，实现另行开工
- 许可证门禁（PM 已核实入库）：Budibase（AGPL/GPL/MPL）、ToolJet（AGPL）**只能读设计、禁止搬代码**；amis（Apache-2.0）可合法参照 Renderer 注册机制。扩展包许可证须为 SPDX 且 GPL 家族禁入（§5 E-EXT-06）
- P0 团队规则：不使用 emoji 作功能图标（图标统一锁定 `lucide-react@1.70.0`，禁止扩展自带第二套图标库）；不采用紫→粉渐变方案；不写 AI 模板味占位文案（§5 policy + §12 G01/G08）

---

## 0. 证据约定与版本锚定

### 0.1 证据约定

沿用 P1-SPEC §0.1 / P4-SPEC-DATA §0.1：`- [ ] ...（证据：<可在代码/schema/JSON 中搜索的标识>）`。搜不到=证据不足，必须核实；没有证据的条目是愿望，不是需求。

### 0.2 版本锚定

| 组件 | 变更 / 约束 | 来源 |
|---|---|---|
| `extension.v0.1.json` | **新专用 JSON Schema（draft-07）**，架构师签发，校验 `extensions["dimlu:extensions"]` 载荷 | 本文件 §3 |
| ApplicationSchema | **不新增顶层字段**，`schemaVersion` 仍 `0.1.0`——走既有 `extensions` 位（`propertyNames` pattern `^[a-zA-Z][a-zA-Z0-9-]*:[a-zA-Z][a-zA-Z0-9_.-]*$`，值 `$defs/json`） | P1 §4.3；`packages/schema/schema.ts:64` |
| `ReactMaterials` | 类型不变：`Record<string, ComponentType<any>>`（`packages/react-runtime/Renderer.tsx:84`）；registry 从静态聚合演进为可插拔聚合，产物类型不变 | §4 |
| Node 编译服务 | 复用既有 `POST /internal/compile` 门禁链；新增 extension policy 规则集（编译期 AST 审查），`gate_result` 取值集不变（`structural-pass`/`deep-pass`） | P3；§5 |
| bundle | 九字段结构不变；扩展**声明**进 `ir` 的 `extensions["dimlu:extensions"]`（进签名），代码以 `codeHash` 引用、不进 JSON | P1 §6.4；§6 |
| 前端 | builtin 物料逐字节不变；新增 `collectExtensions()` 构建期聚合，demo/platform 双模式下插件物料行为一致 | §4/§8 |
| 图标库 | 锁定 `lucide-react@1.70.0`（`package.json` 既有），扩展禁带第二套图标库 | §5 E-EXT-09；G08 |

---

## 1. 现状盘点（只读，来自契约与代码）

| 现状事实 | 契约含义 |
|---|---|
| `src/materials/index.ts` 硬编码 29 个 `import` + `extendedMaterials: ReactMaterials`（`ui.container`…`ui.loading`）+ `extendedContracts`；新增物料 = 加文件并在该文件登记 | 物料扩展**是源码级**：改仓库→重新构建。契约要把「改 registry 源码」演进为「加 allowlist 依赖」，但不破坏产物类型与 bundle 语义（§4） |
| `ReactMaterials = Record<string, ComponentType<any>>`、`SlotRenderers`、`MaterialPresentation` 均为构建期类型 | 扩展物料以 React 组件形态接入，与 builtin 同构 → 可复用渲染链，无需运行时适配层（§4） |
| 代码逃生舱已成熟：`monaco-editor@0.57.0` + `dompurify@3.5.1`（overrides 锁定）+ `sucrase@3.35.1` 编译 `actionCode` | C9「JS 逻辑逃生舱」已到位；本批补的是「物料/组件扩展」，不是重做代码模式；插件代码复用 sucrase/tsc 编译链，不引入第二套编译器（§5） |
| P1 bundle：`CompiledBundle`（bundleVersion/irFormat/ir/schemaHash/compilerVersion/diagnostics/key_id/signature），CanonicalJson 签名 + 内容寻址，发布后不可变、禁止转换表 | 任何「发布后可变」的运行时加载会摧毁签名语义 → 扩展代码不能是运行时任意 fetch；声明进签名、代码哈希锁定（§6） |
| `extensions` 已是签发扩展位（命名空间 pattern，`$defs/json` 值）；C2 用 `dimlu:dataModels`/`dimlu:connections` 走该位且零兼容负担 | 扩展声明复用同一扩展位 `dimlu:extensions`，不动 schemaVersion、存量 draft/release/bundle 零兼容负担（§3.1） |
| P3 深度门禁：TS 语义权威在 `packages/schema`/`packages/runtime`，node sidecar 执行，`CompileGateContract` 唯一签发 `gate_result` 取值集与 compiler 白名单；Java 不复刻 | 扩展静态审查必须走同一 node sidecar + TS 权威，Java 只校验结构；新增 policy 规则是 TS 侧的扩展，不是第二套门禁（§5/§12） |
| `TenantContext` 三态 + C7 API Key 开放面 14 端点 + 限流/审计；C2 `data.mode`（demo/platform）双模式 | 扩展物料是纯渲染，数据由宿主按 binding 注入；插件不得直连 API，否则绕过租户/限流/审计（§8） |
| 6 组件足迹、无消息队列；部署为单 JAR 控制面 + node sidecar | 本批不引入 MQ、不引入运行时插件服务、不引入远程签名服务；扩展全部收敛在构建期与静态资源（§6/§14） |

---

## 2. 扩展形态：信任分层与三方案对比（契约 C1）

### 2.1 三种扩展形态（≥3 方案 + 明写代价）

| 方案 | 形态 | 安全边界 | 与 bundle/门禁关系 | 离线 | 代价是什么 |
|---|---|---|---|---|---|
| **A 构建期可插拔（推荐）** | 独立 npm 包实现物料；宿主在 allowlist 声明依赖，`collectExtensions()` 构建期聚合成 `ReactMaterials` | 编译期 tsc + node sidecar 门禁 + extension policy；运行时是宿主同源构建产物，等价 builtin 信任 | 声明进 bundle 签名，codeHash 锁定代码；完整复用 P1/P3 | 是（随构建产物分发） | **加/升级物料需重新构建宿主**，不是「不重编译的热扩展」；供应链风险落在 npm install（靠 lockfile+审计+许可证门禁封） |
| **B 运行时沙箱动态加载** | 远程 descriptor + JS，iframe/Worker 沙箱执行，postMessage 通信 | 沙箱隔离 + CSP，信任最低 | 运行时代码不在发布时签名内 → 破坏 bundle 不可变语义；门禁需在运行时重做 | 否（依赖网络） | 与 P1 签名/不可变体系**根本冲突**；拖拽画布/属性面板/字段绑定与沙箱物料集成极难；C9 现有渲染链无法复用 |
| **C 双轨（A 打底 + B 预留）** | MVP 实现 A，同时定义 B 的信任分级契约槽位但标注「未实现」 | A 安全；B 仅契约占位 | A 完整；B 待新 ADR 重签 bundle/门禁 | A 是 | 契约面变大，需严格标注 B「无消费者不建实现」，否则被误当成已交付 |

**决定（契约 C1）**：选 **A 为主、C 的契约槽位为辅**。Tier 2（运行时沙箱）只写信任分级与失败语义，**本批不实现、不建消费者**（能力缝纪律，§9.1）。

### 2.2 信任分层（三档，边界写死）

| 档位 | 名称 | 加载时机 | 信任来源 | 本批状态 |
|---|---|---|---|---|
| T0 | `builtin` | 构建期，源码内 | 宿主仓库代码审查 | 已存在（29 物料），逐字节不变 |
| T1 | `bundled` | 构建期，allowlist npm 包 | 编译期门禁 + allowlist + codeHash + 签名 | **本批实现** |
| T2 | `sandboxed` | 运行时远程加载 | iframe 沙箱 + CSP + 运行时验签 | **本批不实现**：契约留 `trust: "sandboxed"` 枚举位与失败语义，无消费者、无实现（§9.1） |

- [ ] `trust` 取值仅 `builtin | bundled | sandboxed`；`sandboxed` 在本批出现于 descriptor 时编译期**拒绝并指名字段**（不是静默接受后运行时失败）。（证据：`extension.v0.1.json` 的 `trust` enum + node policy `E-EXT-10`）

---

## 3. 扩展包格式与 descriptor 契约（契约 C2）

### 3.1 声明位置：复用 `extensions` 扩展位

- **不新增 ApplicationSchema 顶层字段**，不动 `schemaVersion=0.1.0`。扩展声明写在 `extensions["dimlu:extensions"]`，载荷形如 `{ "extensions": [ <Descriptor> ] }`。
- `extension.v0.1.json`（draft-07，架构师签发）约束 Descriptor；与 `data-model.v0.1.json` 同款双校验纪律：**服务端 structural 校验加载唯一签发文件**，语义/兼容/policy 规则走 TS→node sidecar；Java 不复刻规则（P3 纪律）。
- 理由：①存量 draft/revision/release/bundle 零兼容负担；②扩展声明随 bundle 冻结→「哪个应用用了哪些扩展版本」被签名覆盖、不可事后抵赖；③不碰 schemaVersion 常量，避免全链回归。

### 3.2 Descriptor 结构（契约字段，签发）

```
extension.v0.1.json 顶层（extensions["dimlu:extensions"] 的载荷）：
{
  "schemaVersion": "0.1.0",
  "extensions": [{
    "id": "@acme/dimlu-chart",           // ^@[a-z0-9-]+/[a-z0-9-]+$，npm 包名，app 内唯一
    "name": "@acme/dimlu-chart",          // 可选别名，须等于 id；缺省时回退 id（allowlist 匹配键）
    "version": "1.2.0",                   // strict semver
    "type": "material",                   // 固定 material，落实 §14「本批仅物料一类」，policy 拒绝其它
    "displayName": "图表物料包",
    "trust": "bundled",                   // builtin|bundled|sandboxed；sandboxed 本批编译期拒绝
    "codeHash": "sha256:<64hex>",         // 包级指纹（物料 codeHash 的确定性聚合），验签边界整体比对
    "hostRange": ">=0.1.0 <0.2.0",        // semver range，宿主版本兼容窗口
    "sdkVersion": "^0.1.0",               // SDK 主版本范围，编译期校验
    "license": "MIT",                     // SPDX 标识；GPL 家族编译期拒绝
    "materials": [{
      "type": "ui.acmeChart",             // ^ui\.[a-zA-Z][a-zA-Z0-9]*$，与 builtin type 命名空间隔离
      "entry": "./dist/index.js",          // 相对包根，指向构建产物
      "codeHash": "sha256:<64hex>",       // 物料级指纹，构建产物内容哈希，运行时加载前比对
      "contract": { /* 物料 props JSON Schema，对齐 extendedContracts 形态 */ }
    }],
    "capabilities": ["render"]            // 本批仅允许 "render"
  }]
}
```

- [ ] `id` 为 npm 包坐标 pattern、app 内唯一；重复 id / 重复 `type` 由编译期 issue 拒绝（证据：`extension.id.duplicate`、`extension.type.duplicate` 码）
- [ ] `name`（可选）须等于 `id`，缺省时 allowlist 匹配回退 `id`；不等则编译期拒绝（证据：policy `descriptor.ts` name===id 校验、`collect.ts` `descriptor.name ?? descriptor.id`）
- [ ] 顶层 `type` 固定 `material`，落实 §14「本批仅物料一类」；非 `material` 编译期拒绝（证据：policy `descriptor.ts` `type==='material'`、`extension.v0.1.json` `type.const`）
- [ ] `type` 强制 `ui.` 前缀且不得覆盖 builtin 29 个 type；碰撞时编译期**报错并指名冲突 type**，不静默覆盖（证据：node policy `E-EXT-08`；§4）
- [ ] **两级 codeHash**：包级顶层 `codeHash` = 物料 `codeHash` 的确定性聚合，供验签边界整体比对；物料级 `codeHash` = 单物料产物哈希，供运行时加载前比对。两者均为 `sha256:<64hex>`，构建期由 CLI 计算并与实际产物比对，不一致则构建失败（证据：`dimlu-ext build`、`E-EXT-07`、`descriptor.ts` expectedCodeHash 比对、`materials[].codeHash`）
- [ ] `license` 为合法 SPDX；`GPL-*`/`AGPL-*`/`LGPL-*`/`GPL` 家族编译期拒绝（证据：`E-EXT-06`；许可证门禁）
- [ ] `capabilities` 本批仅 `{render}`；出现 `data`/`api`/`storage` 等编译期拒绝（证据：`E-EXT-05`；§8）
- [ ] `contract` 沿用 `extendedContracts` 的形态（props JSON Schema），供编辑器属性面板与字段绑定复用（证据：`extendedContracts`、`contract` 字段）
- **消费者确认（能力缝纪律）**：Descriptor 有真实消费者——§4 registry 聚合 + §6 bundle 声明 + §5 门禁，无孤儿字段；`name`（allowlist 匹配）、顶层 `type`（落实范围）、包级 `codeHash`（验签整体比对）三者均有消费者，见「实现注记 §17」；`sandboxed`/`capabilities=data` 明确无消费者、标注未实现

---

## 4. registry 演进：源码级到可插拔（契约 C3）

### 4.1 演进路径（不破坏产物类型）

```
现状（T0）                          演进后（T0 + T1）
-------------------------------     -----------------------------------------------
src/materials/index.ts               src/materials/index.ts
  import M1..M29                       import builtin*（29，不变）
  extendedMaterials = {...}            extendedMaterials = collectExtensions({
  extendedContracts = {...}             builtin: { materials: builtinMaterials, contracts: builtinContracts },
                                         allowlist: appConfig.extensions   // 构建期注入
                                       })
                                       // 产物仍是 ReactMaterials + contracts，类型不变
```

- [ ] `collectExtensions()` 在**构建期**执行：读 allowlist → 解析各包 Descriptor → 校验 policy → 合并 `materials`/`contracts` → 产出与现状同构的两个对象；运行时**无** collect、无 fetch（证据：`collectExtensions`、`extendedMaterials` 类型不变）
- [ ] allowlist 存于宿主构建配置（形如 `dimlu.extensions.allowlist`，含包名+固定版本），与 `package.json`/lockfile 版本一致；缺失引用**加载时立即失败**、指名字段（配置错误大声失败纪律，§9.3）
- [ ] 合并顺序确定：builtin 先、allowlist 按声明顺序后；`type` 碰撞编译期拒绝（不静默覆盖）（证据：`E-EXT-08`）
- [ ] 产物为同源静态资源（`/assets/extensions/<codeHash>.js`），随宿主构建产物分发，无 CDN、无远程 descriptor（§6）

### 4.2 与 `src/materials.tsx` 的关系

- `src/materials.tsx` 是入口级装配文件（渲染链消费 `extendedMaterials`）；本批**不改其消费方式**——它继续从 `src/materials/index.ts` 拿聚合后的 `ReactMaterials`，对渲染链透明。
- 契约只改「`index.ts` 里 29 个物料从何而来」：builtin 静态 import 保留 + allowlist 构建期注入。渲染器、`SlotRenderers`、`MaterialPresentation` 全部复用，零新适配层。

---

## 5. 安全边界：四道闸门（契约 C4）

第三方扩展代码进宿主 = XSS / 供应链 / 越权风险。 defenses in depth，四道闸门缺一不可。

### 5.1 闸门一：编译期静态审查（TS 语义权威，复用 node sidecar）

新增 **extension policy 规则集**（TS 侧，走 `POST /internal/compile` 同一链路，`gate_result` 取值集不变；Java 只做 structural 校验、不复刻规则）：

| 规则 | 检查 | 失败语义 |
|---|---|---|
| `E-EXT-01` | 禁 `eval` / `new Function` / 动态 `import()` | 编译期 issue 指名位置 |
| `E-EXT-02` | 禁 `fetch` / `XMLHttpRequest` / `WebSocket` / API client import | 同上（§8 数据边界） |
| `E-EXT-03` | 禁 `localStorage` / `sessionStorage` / `document.cookie` | 同上 |
| `E-EXT-04` | 禁未消毒 `dangerouslySetInnerHTML` / `innerHTML`（复用 E30 语义） | 同上 |
| `E-EXT-05` | `capabilities` 仅 `{render}`；出现 data/api/storage 拒绝 | 同上 |
| `E-EXT-06` | `license` SPDX 合法且非 GPL 家族 | 同上 |
| `E-EXT-07` | `codeHash` 与实际构建产物 sha256 一致 | 构建失败，指名字段 |
| `E-EXT-08` | `type` 不碰撞 builtin / 其它扩展 | 编译期 issue 指名 type |
| `E-EXT-09` | 图标仅用 `lucide-react`，禁第二套图标库/emoji 作图标 | 编译期 issue（G01/G08） |
| `E-EXT-10` | `trust=sandboxed` 本批拒绝 | 编译期 issue 指名字段 |

- [ ] policy 规则由 TS 权威签发、node sidecar 执行；新增 issue code 进 `packages/schema`/`packages/runtime`，Java 不复制规则（证据：`E-EXT-01..10`、P3 §5）
- [ ] 静态审查只放在编译期**九个边界**之一（配置文件/构建产物），不在渲染运行时做内部校验（runtime-defensive：跨信任域才校验，同进程内部信类型）（§9.4）

### 5.2 闸门二：allowlist + 版本锁定

- 宿主显式声明信任的扩展包与固定版本；lockfile 锁定传递依赖。allowlist 缺失/版本漂移 → 加载时大声失败（不静默兜底、不自动换版本）。
- [ ] allowlist 版本与 lockfile 一致；不一致构建失败并指名包名与两个版本（证据：`dimlu.extensions.allowlist`）

### 5.3 闸门三：签名 + codeHash

- Descriptor 进 bundle `extensions["dimlu:extensions"]` → 被 `schemaHash` + `key_id` + `signature` 覆盖，发布后不可变；`codeHash` 把运行时代码锁定到发布时审查过的产物。
- 运行时加载前比对 `codeHash`（复用 P1 验签边界的哈希校验能力，不新建验签体系）；不符则拒绝加载并报错，不降级为 builtin 兜底。

### 5.4 闸门四：供应链与许可证

- 扩展包须有合法 SPDX 许可证，GPL 家族禁入；依赖审计（lockfile + 漏洞扫描）在构建期执行；`codeHash` 保证产物未被替换。
- 许可证门禁以底稿核实结果为准：Budibase/ToolJet 只读设计禁搬代码；amis Apache-2.0 可复用其 Renderer 注册思路但不得整体搬运。

### 5.5 沙箱策略的诚实边界

- T1 扩展**不做 iframe/Worker 沙箱**：因其代码经编译期审查 + 同源构建产物，信任等同 builtin。这是明确的取舍，不是遗漏。
- T2（真正不可信第三方）才需要沙箱，本批**诚实声明未实现**（§14）；不得把 T1 描述成「已沙箱化」。

---

## 6. bundle、签名与加载路径（契约 C5）

### 6.1 声明 vs 代码：引用而非内嵌

| 对象 | 进 bundle JSON？ | 位置 | 理由 |
|---|---|---|---|
| 扩展**声明**（Descriptor 全字段） | 是（内嵌） | `ir` 的 `extensions["dimlu:extensions"]`，受签名覆盖 | 发布后「用了哪些扩展/版本」不可变、可审计 |
| 扩展**代码**（JS 产物） | 否（引用） | 宿主同源静态资源 `/assets/extensions/<codeHash>.js` | 体积大、可变；进 JSON 会撑大签名载荷且每次改动触发重签；用 `codeHash` 引用锁定 |

- [ ] bundle 只含扩展声明与 `codeHash`，**不含**扩展 JS 源码、`node_modules`、任何凭据（证据：§3 Descriptor 字段集）
- [ ] 声明变更走 P1 Expand→Migrate→Contract 纪律（改扩展版本=新增字段值/新 bundle，禁止「发布后改声明」）（证据：P1 §5.4 禁止转换表）

### 6.2 加载路径与离线可用性

- 路径：宿主构建产物同源静态资源，**无 CDN、无远程 descriptor、无运行时 fetch**。扩展代码随宿主一起分发、一起部署。
- 离线：本地/内网部署下完整可用（与 builtin 物料同构）；不依赖外网可达性。
- 运行时校验：加载前比对 `codeHash`，不符拒绝加载并结构化报错（归一化失败语义，§9.2），不静默降级。
- [ ] demo/platform（`data.mode`）两模式下扩展物料加载路径一致、无分支差异（证据：`collectExtensions` 与 `data.mode` 无耦合）

### 6.3 与既有 bundle 九字段的关系

- `CompiledBundle` 九字段不变；扩展声明位于 `ir` 内部（`extensions` 位），因此 `schemaHash`/`signature` 自然覆盖，**无需新增 bundle 顶层字段**、无需改验签边界（P1 §6.4.2 逐字节不变）。

---

## 7. 开发者体验：SDK / CLI / 模板 / 预览 / 兼容矩阵（契约 C6）

### 7.1 SDK 契约（`@dimlu/extension-sdk`）

- 只提供**类型与契约构造**，不提供网络/数据 API 能力：`defineMaterial(type, render, contract)`、`defineExtension(descriptor)`、`useBinding()`（宿主注入的字段绑定 context hook）、类型 `MaterialContract` / `ExtensionDescriptor`。
- [ ] SDK 不导出 `fetch`/API client/tenant/token 访问入口（能力最小化；证据：`E-EXT-02`/`E-EXT-05`）
- [ ] SDK 主版本与宿主兼容矩阵绑定（§7.5），`sdkVersion` 编译期校验

### 7.2 CLI 契约（`dimlu-ext`）

| 命令 | 职责 | 失败语义 |
|---|---|---|
| `dimlu-ext init` | 生成物料包模板（descriptor + 最小物料 + tsconfig） | 目录已存在则拒绝覆盖，指名路径 |
| `dimlu-ext validate` | 离线跑 `extension.v0.1.json` schema + extension policy lint | 逐条列 `文件:行:规则`，非零退出 |
| `dimlu-ext build` | 编译产物 + 计算 `codeHash` + 产出可登记 Descriptor | hash 不符/许可证非法 → 失败指名字段 |
| `dimlu-ext preview` | 以 workspace/npm link 挂载到宿主 dev server（127.0.0.1）调试 | 宿主不可达则报错退出，不静默降级 |

- [ ] CLI 全部命令失败时输出结构化原因（哪个字段/哪条规则），不用空 catch、不静默兜底（§9.2/§9.3）

### 7.3 模板与文档

- 模板 `material-starter`：最小可运行物料 + Descriptor + README。文档站本批只出**一份** `docs/extension-guide.md`（面向开发者：如何从零加一个物料、如何本地预览、如何登记进宿主），不建完整站点（现实范围，§14）。

### 7.4 本地预览调试路径

- 扩展包用 workspace/npm link 挂到宿主 → 宿主 `npm run dev`（127.0.0.1）→ allowlist 指向本地包 → 改包热更新 → `validate` + 发布前 `build` 生成 codeHash。全程不碰生产路径、不依赖 CDN。

### 7.5 版本语义与兼容矩阵（契约字段）

| 宿主版本 | SDK `0.1.x` | SDK `0.2.x` | 说明 |
|---|---|---|---|
| `0.1.x`（当前） | 兼容 | 拒绝 | `hostRange`+`sdkVersion` 编译期校验，不匹配指名字段 |
| `0.2.x`（未来） | 待回签 | 待回签 | 宿主升主版本时重签矩阵，禁止 latest 浮动 |

- 版本策略：`schemaVersion`/SDK 主版本绑定宿主主版本；破坏性变更走新 ADR + 新主版本，不做隐式兼容（禁止 latest，P1 §0.2 版本锚定纪律）。
- [ ] `hostRange`/`sdkVersion` 不在范围内时编译期拒绝并指名两个版本（证据：`E-EXT-11` 兼容校验）

---

## 8. data.mode / C7 开放面边界（契约 C7）

### 8.1 扩展是纯渲染，不直连 API

- 扩展物料通过 `useBinding()` / props 从宿主拿数据（复用现有字段绑定链），**不自行发起网络请求**。`data.mode`（demo/platform）由宿主 transport 决定，扩展物料两模式下行为一致（§6.2）。
- [ ] policy 禁止插件代码出现 `fetch`/`XHR`/`WebSocket`/API client import / tenant/token 访问（证据：`E-EXT-02`/`E-EXT-05`）

### 8.2 与 C7 开放面 / 凭据 / RBAC 的关系

- 扩展**不纳入** C7 开放面（14 端点不变）、不接触 API Key、不绕过 `TenantContext`/限流/审计。插件代码里出现开放面端点字符串或凭据读取 → policy 拒绝。
- [ ] 扩展不新增任何 `/api/v1/*` 端点、不消费 `X-Api-Key`、不读环境变量中的密钥（证据：`E-EXT-02`/`E-EXT-03`；E07/E27）
- **未来联动触发条件**：若产品要「扩展可读写业务数据」，须先做 C4 RBAC（角色→应用/页面/数据行级），再开新 ADR 定义 `capabilities=data` 的授权模型与审计链；本批明确不做，禁止「先开后补」（§14）。

---

## 9. 运行时防御与失败语义（架构落地四纪律）

### 9.1 能力缝三角闭合（定义 / 实现 / 消费者）

| 能力 | 定义（契约） | 实现（本批） | 消费者 | 结论 |
|---|---|---|---|---|
| bundled 物料扩展 | Descriptor + registry 聚合 | `collectExtensions()` + CLI | 渲染链 `extendedMaterials` | 闭合 |
| bundle 扩展声明 | `dimlu:extensions` 位 | Descriptor 内嵌 + codeHash | 验签边界 + §6 加载 | 闭合 |
| `trust=sandboxed` | enum 位 + 失败语义 | **无** | **无** | 孤儿 → 标注「本批不实现」，编译期拒绝，不建实现 |
| `capabilities=data/api` | 未定义 | 无 | 无 | 孤儿 → 编译期拒绝，待 C4 新 ADR |

> 判定：任何「预留接口/未来扩展」若无消费者 → 删掉或明确标注「本批不实现」。上表两项已标注，不算交付能力。

### 9.2 归一化失败语义

扩展相关失败统一归一化为结构化 issue：`{ ok:false, reason:'invalid_descriptor'|'policy_violation'|'hash_mismatch'|'incompatible'|'license_denied', detail:'文件:行:字段' }`；调用方只判断一种结果，不猜 throw 来源（runtime-defensive 第二条）。外部不可信输入（Descriptor、扩展代码、构建产物）在边界校验；同进程内部可信调用不校验（§9.4）。

### 9.3 配置错误大声失败

allowlist 缺引用、版本漂移、`hostRange` 不匹配、`codeHash` 不符 → **加载/构建时立即失败**并指名字段（期望什么、实际什么），禁止静默跳过缺失引用、禁止自动换端口/换版本的兜底。

### 9.4 校验只放在九个边界

本批校验点：①配置文件加载（allowlist）②构建产物读取（codeHash）③扩展包 Descriptor（外部不可信）④编译期 AST policy（跨信任域）。渲染链内部（同进程、类型系统已保证）**不加**运行时校验与兜底默认值——那是噪音，会掩盖真实缺陷。

### 9.5 重试与幂等

扩展机制无网络写操作、无资金/消息语义：构建期 `validate`/`build` 失败**零自动重试**（交开发者修），运行时加载失败**不重试**（结构化报错）。本批不涉及幂等键。

---

## 10. 非功能：安全 / 性能 / 可靠性 / RPO-RTO

### 10.1 SLO 草案与预算（数字）

| 属性 | 目标 | 约束来源 |
|---|---|---|
| 首屏 JS | 仍 ≤180KB(gz)；扩展物料**代码分割、不进首屏** | 既有性能预算 |
| 扩展加载 RTT | 同源静态资源随宿主加载，**零额外运行时网络往返**（无 CDN/远程 descriptor） | §6.2 |
| 编译期门禁 | 单扩展 policy lint p95 < 3s；全量编译沿用 P3 预算 | P3 |
| 单扩展包体积 | ≤200KB(gz)，超限构建失败 | 本契约 |
| 单应用扩展数 | ≤20；物料 type 总数 ≤200，超限编译期拒绝 | 本契约 |
| LCP/INP/CLS | 不因扩展引入回归（扩展物料按需加载） | 既有预算 |

### 10.2 容量估算

MVP 假设：10 个内部/可信扩展包、单应用 ≤20 扩展、单扩展 ≤200KB(gz) → 扩展静态资源总量 ≤4MB，随构建产物分发，无运行时带宽。编译期门禁按每次发布对变更扩展做 lint（增量），不每次全量重扫。

### 10.3 安全决策（闭口）

- 认证/授权：扩展不改变既有认证（JWT 15min + refresh httpOnly / C7 API Key）；扩展无独立身份，不引入新主体形态（沿用 TenantContext）。
- 敏感数据清单：扩展不可读 token/API Key/凭据/环境变量密钥（policy 封禁）；扩展声明与代码不含任何凭据。
- 上传策略：本批无扩展上传入口（allowlist 由宿主构建配置控制，非终端用户上传）。
- 供应链：lockfile + 版本固定 + 许可证门禁 + codeHash；漏洞扫描在构建期。

### 10.4 可靠性与降级

- 故障降级清单：扩展加载失败（hash 不符/缺资源）→ **结构化报错并禁用该物料**，不静默用 builtin 兜底（会掩盖缺陷）；编辑器可显示「扩展不可用」占位（设计层，非本契约）。
- 扩展不影响 builtin 物料与宿主核心链路：聚合失败发生在构建期（发布即拦截），不在用户运行期。

### 10.5 RPO / RTO（本批不引入新持久化）

- 本批**不新增数据库表、不新增备份对象**：扩展声明随 bundle 已纳入既有 release/bundle 备份范围。RPO/RTO 与备份六类（数据库/对象存储/配置/密钥/定时任务/第三方）**沿用 P1/P4-SPEC-DATA 既有值，业务方已确认，无需重新确认**。
- 恢复路径：扩展声明随 bundle 从既有备份恢复即可；扩展代码随宿主构建产物重建（可复现构建 + lockfile）。无新增恢复步骤。

### 10.6 数据演进

- `extension.v0.1.json` 变更向后兼容（只加可选字段）；破坏性变更（删字段/改类型/`trust` 语义变更）单独发布 + 新主版本 + 新 ADR；迁移窗口与 v1 并存 ≥6 个月（沿用 P1 版本策略）。

---

## 11. 术语契约（术语 / 人话 / 决定 / 代价）

```
[术语] 物料扩展（bundled extension）
[人话] 别人写的一个新组件，不用改我们的仓库，加个依赖就能出现在拖拽面板里
[决定] 独立 npm 包 + allowlist + 构建期聚合（§2/§4）
[代价] 中：加/升级要重新构建宿主；换来不破坏签名与安全体系

[术语] 沙箱（sandboxed）
[人话] 把不可信代码关进小黑屋，只能通过传纸条跟主程序说话
[决定] 本批不实现，只留契约位并编译期拒绝（§2.2/§5.5）
[代价] 高：现在不支持真正不可信第三方；做了要重签 bundle/门禁/渲染链（新 ADR）

[术语] 内容寻址（codeHash）
[人话] 给扩展代码盖一个"指纹"，发布时记下，运行时对不上就不让跑
[决定] sha256 引用、不把源码塞进签名 JSON（§6.1）
[代价] 低：代码一改要重算 hash 重发布；换来不可变与可验证

[术语] allowlist
[人话] 一张白名单，只认名单上的扩展，名单外的不加载
[决定] 宿主构建配置 + lockfile 版本锁定（§4.1/§5.2）
[代价] 低：加扩展要多一步登记；换来供应链可控

[术语] TS 语义权威
[人话] 规则只在一个地方定（TS），Java 那边照抄会漂移，所以不抄
[决定] policy 规则走 node sidecar，Java 只做结构校验（§5.1）
[代价] 低：多一次 sidecar 调用；换来单一规则源

[术语] 信任分级（T0/T1/T2）
[人话] 分三等：自家人、审过的外人、没审过的外人
[决定] T0/T1 本批支持，T2 只留名（§2.2）
[代价] 中：等级要用门禁强制，否则形同虚设
```

### 11.1 技术决定的「人话 + 代价」表（给用户看的风险地图）

| 决定 | 我选了什么 | 一句话人话 | 改的代价 |
|---|---|---|---|
| 扩展形态 | 构建期可插拔 npm 包 | 加组件不用改我们源码，但要点一次"重新构建" | 中：改运行时加载=重签 bundle+门禁+渲染链（高代价，需新 ADR） |
| 安全 | 编译期四道闸门，不做运行时沙箱 | 组件上线前先审一遍，审过的才是自己人 | 高：要支持不可信第三方得补沙箱（大工程） |
| bundle | 声明进签名、代码哈希引用 | 发布时把"用了哪些组件"锁死，代码盖指纹 | 低：标准做法，哈希随构建自动算 |
| 数据访问 | 扩展只渲染、不碰 API | 组件只管显示，数据由我们喂给它 | 中：以后要开放数据访问得先做权限（C4） |
| 分发 | npm + allowlist，不做市场 | 开发者发 npm 包，你在配置里登记 | 低：以后做市场是新增层，不推翻现有 |

---

## 12. 门禁落地（本批规则 + 复用既有）

> 无执行器的规则只是建议。本批契约对应的门禁（实现批次落地执行器，本批只定义规则）：

| 门禁 | 检查 | 级别 | 执行器 | 与现有关系 |
|---|---|---|---|---|
| `E-EXT-01..10` | extension policy AST 审查 | P0 | node sidecar（TS policy 规则集） | 复用 P3 `POST /internal/compile` 链，`gate_result` 不变 |
| `E-EXT-11` | `hostRange`/`sdkVersion` 兼容校验 | P0 | `dimlu-ext validate` + node policy | 新增 |
| `G01`/`G08` | emoji / 图标混用（锁 `lucide-react`） | P1 | `scripts/gates/gates.py` | 复用既有门禁，扩展到扩展包源码 |
| `E07`/`E27` | 密钥泄露 / 客户端密钥 | P0 | 既有工程门禁 + policy | 复用 |
| `E30` | 危险 HTML 注入 | P0 | 既有门禁 + policy | 复用（对应 `E-EXT-04`） |

- 首次基线：实现批次开工前，把 policy 规则接入 node sidecar 并跑出基线（无基线无法判定「改坏了」）。
- 契约自检命令（本批交付时运行）：`python3 scripts/gates/spec_check.py`（S01–S10，验证本 Spec 每条必做带证据标识）。

---

## 13. 证据清单（AC）

- [ ] AC-EX-01 扩展物料可通过 allowlist 构建期注册并出现在渲染链，产物类型仍为 `ReactMaterials`（证据：`collectExtensions`、`extendedMaterials`）
- [ ] AC-EX-02 `extension.v0.1.json` 签发并校验 Descriptor，走 `dimlu:extensions` 位、不动 schemaVersion（证据：`extension.v0.1.json`、`dimlu:extensions`）
- [ ] AC-EX-03 声明进 bundle 且被签名覆盖，JS 源码不进 bundle，`codeHash` 引用（证据：`dimlu:extensions`、`codeHash`、bundle 断言）
- [ ] AC-EX-04 扩展物料同源静态加载、离线可用、加载前校验 codeHash，不符报错不降级（证据：`/assets/extensions/<codeHash>.js`、`hash_mismatch`）
- [ ] AC-EX-05 编译期 extension policy E-EXT-01..11 生效，违规指名文件/行/字段（证据：`E-EXT-01`…`E-EXT-11`）
- [ ] AC-EX-06 图标统一 `lucide-react`，扩展无第二套图标库/emoji 图标（证据：`E-EXT-09`、`lucide-react`）
- [ ] AC-EX-07 扩展不直连数据/开放 API、不读凭据，`data.mode` 两模式行为一致（证据：`E-EXT-02`/`E-EXT-05`、§8）
- [ ] AC-EX-08 SDK 仅类型/契约、CLI 四命令齐备、模板与 `docs/extension-guide.md` 交付（证据：`defineMaterial`、`dimlu-ext`、`material-starter`、`extension-guide.md`）
- [ ] AC-EX-09 版本兼容矩阵编译期校验，`hostRange`/`sdkVersion` 不匹配拒绝（证据：`E-EXT-11`）
- [ ] AC-EX-10 `trust=sandboxed` 与 `capabilities=data/api` 编译期拒绝，文档明确标注本批不实现（证据：`E-EXT-10`/`E-EXT-05`、§14）
- [ ] AC-EX-11 builtin 29 物料逐字节不变；存量 draft/release/bundle 零兼容回归（证据：`src/materials/index.ts` builtin 段、P1 回归）

---

## 14. 现实范围：做 / 不做

| 项 | 本批 | 说明 |
|---|---|---|
| 物料（renderer）扩展，构建期可插拔 | 做 | 核心交付（§2–§7） |
| Descriptor schema + bundle 声明 + codeHash | 做 | §3/§6 |
| SDK（类型/契约）+ CLI（4 命令）+ 1 模板 + 1 份开发者文档 | 做 | §7 |
| 编译期 policy 门禁 + allowlist + 兼容矩阵 | 做 | §5/§7.5 |
| **运行时动态加载（CDN/远程 descriptor）** | **不做** | 破坏 bundle 不可变；需新 ADR |
| **iframe/Worker 沙箱执行（T2）** | **不做** | 契约留位、编译期拒绝、无实现 |
| **主题扩展 / 设计 token 包** | **不做** | 走既有 token 体系，另批另议 |
| **逻辑节点 / 数据源 Connector / 工作流节点等其它扩展类型** | **不做** | 明道云 8 类型路线，本批只做物料一类 |
| **插件市场 / 计费 / 远程签名服务 / usage 计量** | **不做** | 范围蔓延，先做本地可插拔 |
| **插件直连数据 API / 开放 API / RBAC 联动** | **不做** | 待 C4 RBAC + 新 ADR（§8.2） |
| **插件上传入口（终端用户上传）** | **不做** | allowlist 由构建配置控制 |

---

## 15. 变更记录

| 日期 | 变更 | 签发 | 性质 |
|---|---|---|---|
| 2026-12-15 | 初版契约签发（扩展形态三方案对比、信任分层、Descriptor 契约、registry 演进、安全四闸门、bundle 引用、SDK/CLI/兼容矩阵、权限边界、§16 待拍板 7 项 + ADR-0012/0013/0014 提议） | 高见远 | 契约草案（待裁定） |
| 2026-12-15 | **契约锁定**：主理人签字——§16 七项全按倾向签定（六项用户过目 + 架构师可定 #5 均取 A）；头部状态改「已锁定」、§16 裁定列补齐 7 项并补锁定登记、三份 ADR 状态由「提议」转「已接受（主理人 2026-12-15 签字，全按倾向）」 | 主理人 2026-12-15 签字 | 契约锁定 |
| 2026-12-15 | **实现澄清（不改契约字段、不动 §16 裁定）**：核实前端实现后，将已进 `extension.v0.1.json` 的三个字段（`name` 可选别名 / 顶层 `type=material` / 包级 `codeHash`）补写进 §3.2 契约文字，明确两级 codeHash 语义；追加 §17 实现注记（policy 单一权威接入点、allowlist 注入点、验证证据） | 高见远（契约签发权） | 活规格澄清 |
| 2026-12-15 | **QA 返工回签（F-1/F-2/F-5，不改契约字段）**：N-3 措辞更新为指向真实消费者 `assembly.ts`（assembleApplication + 端到端测试）；新增 N-5（builtin type 防漂移）、N-6（license fail-closed 白名单裁决：保持从严不扩，新增 SPDX 走契约修订） | 高见远（契约签发权） | 实现注记更新 |

---

## 16. 待拍板项 §X（每项带倾向，标出建议用户过目的骨架项）

> 高代价/业务取舍项**不由架构师代拍**。带「用户过目」的项经提问弹窗由用户裁定；架构师可定项落 Spec。主理人 2026-12-15 已裁定七项全按倾向，裁定列如下，契约据此锁定。

| # | 事项 | 选项 | 倾向 | 建议过目层级 | 主理人裁定（2026-12-15） |
|---|---|---|---|---|---|
| 1 | 扩展信任模型（产品定位） | A. 构建期可插拔（本契约） B. 运行时沙箱动态加载 C. 双轨 | **A**：保住签名/门禁/不可变；代价是加物料要重构建 | **用户过目**（是否接受「非热扩展」是业务取舍） | **A 签**（构建期可插拔，不做运行时沙箱） |
| 2 | 代码进 bundle 方式 | A. 声明内嵌+代码哈希引用+同域静态（本契约） B. 全内嵌 C. CDN 远程 | **A**：离线可用、签名完整；代价是代码随宿主构建产物分发 | **用户过目**（离线/内网承诺是业务面） | **A 签**（同域静态+codeHash 引用，不去 CDN） |
| 3 | 本批扩展类型范围 | A. 仅物料（本契约） B. 物料+主题 C. 物料+主题+逻辑节点 | **A**：控制范围与风险；代价是主题/逻辑节点要等后续批次 | **用户过目**（范围骨架项） | **A 签**（本批仅物料一类） |
| 4 | 扩展数据访问 | A. 纯渲染禁直连 API（本契约） B. 受控开放数据/开放 API | **A**：不绕过租户/限流/审计；代价是扩展只能显示宿主喂的数据 | **用户过目**（与 C4 RBAC 联动，能力边界） | **A 签**（纯渲染禁直连，待 C4 新 ADR） |
| 5 | 分发与许可治理 | A. npm + allowlist + lockfile（本契约） B. 私有扩展 registry | **A**：零新基础设施；代价是依赖公共 npm 治理 | 架构师可定知会（技术选型，代价差异小） | **A 签**（架构师可定，npm+allowlist+lockfile） |
| 6 | 主题扩展是否纳入 | A. 本批不做（本契约） B. 纳入 | **A**：主题走既有 token 体系，纳入会牵动设计系统 | **用户过目**（骨架项，影响范围） | **A 签**（本批不做主题扩展） |
| 7 | 沙箱预留程度 | A. 只留契约位+编译期拒绝（本契约） B. 本批实现 iframe 沙箱 | **A**：无消费者不建实现；代价是现在不支持不可信第三方 | **用户过目**（是否要立刻支持外部第三方） | **A 签**（只留契约位，编译期拒绝） |

**锁定登记（2026-12-15）**：主理人裁定七项全按倾向签定——①构建期可插拔、②同域静态+codeHash、③仅物料、④纯渲染禁直连、⑤npm+allowlist、⑥不做主题、⑦沙箱只留契约位。契约锁定；§6 关联 ADR-0012/0013/0014 状态已由「提议」转「已接受」。范围变更（如纳入主题/沙箱）须回本文件重签新 ADR，不得直接改契约字段。

---

## 17. 实现注记（前端 贾思敏，2026-12-15；只注记实现事实，不改契约字段）

> 以下为前端实现落法，经架构师核实代码证据后收录；§3.2 三字段的契约文字已由架构师同步补全（属契约文字与已签发 schema 对齐的澄清，不改变 §16 任何裁定）。

### N-1 Descriptor 三字段的落法（对应 §3.2 补签）

- `name`（可选别名，须等于 id）：由 `collect.ts` 以 `descriptor.name ?? descriptor.id` 作 allowlist 匹配键，缺省回退 id；policy `descriptor.ts` 强制 name===id。无描述符冗余——有真实消费者。
- 顶层 `type`（const `material`）：policy `descriptor.ts` 强制 `type==='material'`，`extension.v0.1.json` 以 `const` 约束，落实 §14「本批仅物料一类」。
- 两级 `codeHash`：顶层包级指纹（物料 codeHash 的确定性聚合，验签边界整体比对，`descriptor.ts` 以 `expectedCodeHash` 比对）+ `materials[].codeHash` 物料级指纹（运行时加载前比对）。二者对应 §6「声明内嵌+代码哈希引用」的具体化。
- **聚合边界（实现留档，能力缝纪律）**：CLI `build` 当前按单入口包处理（`material-starter` 生成 1 物料、1 个 `dist/index.js`），包级 `codeHash` 与物料级 `codeHash` 同为该文件 sha256——对单元素集合即恒等聚合，满足「物料 codeHash 的确定性聚合」。**多物料包的聚合公式本批无消费者、未实现**；若后续放开多物料，须按本注记补确定性聚合函数并同步 `spec_check` 断言与 E2E，不得静默放宽验签比对。
- `extension.v0.1.json` 位于 `packages/extension-sdk/schema/`，为架构师签发的唯一 schema 文件；`required` 含 id/version/type/trust/codeHash/license/displayName/hostRange/sdkVersion/materials/capabilities。

### N-2 policy 单一权威接入点（对应 §5.1）

- E-EXT-05/06/07/08/10/11（descriptor/版本/许可/碰撞/信任）实现于 `packages/extension-sdk/src/policy/descriptor.ts`。`packages/schema/validate.ts` 导入 `checkDescriptor`（:12）并在 `validateExtensionDeclarations`（:22）中于 `dimlu:extensions` 出现时逐 descriptor 校验（:39–41）；`packages/runtime/engine.ts` 调 `validateApplication`，node sidecar 的 compile 链直接复用——Java 不复刻规则。
- E-EXT-01..04/09（源码 AST：eval/动态 import/网络/存储/未消毒 HTML/第二套图标库）实现于 `policy/source.ts`（TS Compiler AST）。由 CLI `validate`/`build` 在构建期扫描：sidecar 的 compile 请求只含 document、不含扩展源码，故源码审查落在 CLI 侧；两者同属 `packages/extension-sdk/src/policy/` 一套规则，无第二套实现。

### N-3 allowlist 构建期注入点与宿主装配器（对应 §4.1/§6，QA F-1 回签更新）

- `src/materials/extension-allowlist.generated.ts` 默认导出空 `allowlist`/`resolved` 数组；宿主安装扩展时由构建流程重写此文件（包名+固定版本+已装配模块）。
- **宿主侧真实消费者（QA F-1 方案①落地）**：`packages/extension-sdk/src/assembly.ts` 的 `assembleApplication(schema, input)` 一步装配——collect → policy 校验 → 声明经 `withExtensionDeclaration` 写入 `extensions` 位；失败大声抛 `ExtensionCollectError`（携带逐条 issue，§9.3）。端到端测试 `tests/extension-assembly.test.ts` 断言：声明经 `validateApplication` 零 issue → `compileApplication` 产物 ir 含声明、被冻结、不含 JS 源码（引用而非内嵌，AC-EX-03）。
- `collect.ts` 在未装扩展时走 fast path 直接返回 builtin 原对象引用（:83–85），29 行 builtin 段逐字节未动并有测试锁定（AC-EX-11）。运行时不读取网络与远程 descriptor。

### N-4 验证证据

- 45 个新测试覆盖 AC-EX-01..11；全套 2573 passed（C9 前基线 2528）；build/sidecar 测试均 exit 0。

### N-5 builtin type 防漂移（QA F-2 落地，对应 §5.1 E-EXT-08）

- `packages/extension-sdk/src/builtin-types.ts` 的 `BUILTIN_MATERIAL_TYPES` 列出 T0 29 项；CLI/collect 传入 `knownTypes` 后，type 碰撞在聚合/CLI 阶段即报 `E-EXT-08`（不等到渲染期）。防漂移由 `tests/extension-contract.test.ts` 从 `src/materials/index.ts` 文本提取 29 键逐一比对锁定。

### N-6 license 白名单裁决（QA F-5，架构师 2026-12-15 裁定：保持 fail-closed）

- **裁决**：保持 fail-closed SPDX 白名单（MIT/MIT-0/Apache-2.0/BSD-2-Clause/BSD-3-Clause/0BSD/ISC/MPL-2.0/Unlicense/CC0-1.0），**不扩**（EPL-2.0/CDDL 等不入列）。理由：①扩展代码进宿主构建产物并被签名，供应链默认应 fail-closed，新增 SPDX 须显式决策；②EPL-2.0 等当前无需求方（无消费者不扩面）；③白名单比 §3.2「合法 SPDX 非 GPL」文字**从严**属实现从严、不违契约。
- **固化流程**：新增 SPDX 必须走本文件契约修订（§3.2 补列 + 变更记录），禁止在 policy 代码里直接加白名单项绕过签发人。GPL 家族禁入（`E-EXT-06`）不受本裁决影响。
