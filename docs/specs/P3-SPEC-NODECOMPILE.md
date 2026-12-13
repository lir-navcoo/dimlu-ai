# P3 Spec（批次：Node 编译深度校验）：契约与 ADR（规格即契约）

- 日期：2026-12-13
- 状态：待主理人评审；评审通过后本文件的契约部分不可单方修改
- 作者：首席架构师 高见远
- 前置决策：`docs/specs/P1-SPEC.md` §1.2（深度规则 P1 不做）、§6.1/§6.2（CompileGatePort 接口缝、compile.mode 切换、超时 3s）、`docs/decisions/ADR-0002-java-backend-architecture.md`（决定 2：Java 调 Node 侧 `POST /internal/compile`）、`docs/decisions/ADR-0003-infrastructure-stack.md`（单 JAR 足迹）、`docs/decisions/ADR-0009-node-compiler-sidecar.md`（本批配套新 ADR）
- 契约归属：**`POST /internal/compile` 请求/响应契约、深度规则语义与 issue code 归属、`compile.mode` 双模式开关、`gate_result` 取值扩展、新错误码 `COMPILE_GATE_UNAVAILABLE`、超时与降级语义由本文件签发**。后端可追加「实现注记」小节，不得改契约字段；要改先回本文件
- 范围边界：本批做**深度校验契约与部署形态**——Node 编译 sidecar 服务契约 + 三条深度规则边界表 + 双模式切换 + 降级语义。**不做**：IR 下沉（application-plan@1，§2.3）、capability provider 实现、前端任何改动（§14）
- 工作树纪律：本 Spec 交付只新增 docs（本文件 + ADR-0009）；不改源码、门禁、测试；不 git 提交；实现另行开工
- 主理人确认（2026-12-13）：§12 五项待拍板全部按倾向签定，契约锁定——①部署足迹 5→6 组件（Node sidecar）、②降级 fail-closed 均由用户过目签字；③irFormat 不引入 plan@1、④compiler_version 白名单代码常量、⑤Node 22.x LTS 锚定为架构师可定知会项；「不做清单」（application-plan@1 IR 下沉、capability provider、前端校验逻辑改动，§14）已一并确认

---

## 0. 证据约定与版本锚定

### 0.1 证据约定

沿用 P1-SPEC §0.1 / P2-SPEC §0.1：每条「必做」写成 `- [ ] ...（证据：<可在代码/配置中搜索的标识>）`。搜不到 = 证据不足，必须核实。

### 0.2 本批新增版本锚定（禁止 `latest` / `^` 浮动进部署物）

| 组件 | 版本 / 约束 | 来源 |
|---|---|---|
| Node.js（编译服务运行时） | **22.x LTS（本机实测 22.23.4），镜像 tag 写死具体小版本** | 本文件 §2；本机 `node -v` |
| sucrase | **3.35.1（精确 pin）**——page actionCode / 应用方法编译与浏览器同一版本 | `src/code/compiler.ts`、`package.json` |
| ajv | 安装版本开工首日从 `package-lock.json` 取精确值写死（当前声明 `^8.20.0`，禁止浮动） | `package.json` |
| jsep | 同上（当前声明 `^1.6.0`，禁止浮动） | `package.json` |
| Node 编译服务代码位置 | 仓库根新增 `dimlu-compiler/` 目录，import `packages/schema`、`packages/runtime`、`src/materials/index.ts` 的 `extendedContracts`（契约集，不含 React 渲染器） | 本文件 §5.4 |
| Java 侧 | 零新依赖（HttpClient JDK 内建即可）；新增 `NodeCompileGate` + 双模式装配 | `CompileGatePort` |
| 前端 | **零改动、零新依赖** | §14 |

---

## 1. 现状盘点（只读，来自实际代码）

| 现状事实 | 契约含义 |
|---|---|
| `CompileGatePort.compile(JsonNode): CompileResult` 已存在，`StructuralCompileGate` 是唯一实现；消费者为 `RevisionService:72`（冻结时编译）与 `ReleaseService:117`（发布时编译） | 接口缝已就位，本批**只新增实现与装配，不改 port 签名** |
| `ReleaseService:105` 硬编码守卫 `!"structural-pass".equals(revision.gateResult())` → 422 | node 模式产生 `deep-pass` 会被现有守卫拒绝，**守卫语义必须扩展**（§6.3，契约变更点） |
| `StructuralValidator`：draft-07 shape 子集（`networknt` 1.5.9，`$defs` 已知坑见 P1 实现注记 5），`COMPILER_VERSION="structural-0.1.0"`、`IR_FORMAT="application-schema@0.1"` | structural 行为必须逐字节回归（§13 AC-01） |
| `CanonicalJson` 是 canonical + sha256 的 **Java 唯一实现**（P1 §6.3 能力缝） | node 服务**不得**自己算 hash/digest，否则出现第二套 canonical 实现（§5.2，能力缝红线） |
| 前端深度规则在 `packages/schema/validate.ts` + `validate-page.ts`：依赖 `Registry`（components/actions/transports/computations 契约）+ `compileValue`/`compilePageActions`/`withApplicationMethods`（`packages/runtime`） | 深度规则语义权威 = 这三份 TS 代码；Java 复刻被 ADR-0002/P1 §6.1 明令禁止，node 服务直接 import 同一份代码（§5.4） |
| `src/materials/index.ts:69` 导出 `extendedContracts`（组件/动作/transport/计算函数契约集），与 `extendedMaterials`（含 React 渲染器）分离 | node 服务只 import 契约集，不引入 DOM/React 渲染依赖（§5.4 已知坑 2） |
| `src/code/compiler.ts` 用 sucrase 3.35.1 编译 page actionCode（TS→JS，词法级 module 检查） | node 服务必须用同一 sucrase 版本跑 `compilePageActions`，否则表达式编译结果漂移（§0.2） |
| `docker-compose.yml`（dimlu-core/）现有 postgres/redis/rustfs 三服务 | 部署足迹 5 组件 → 6 组件，挑战 ADR-0003 表述，已出 ADR-0009 显式权衡（§2） |
| `RevisionService` 把 `gate_result` / `compiler_version` 写进 `revision` 行；`release` 表同名字段照抄 CompileResult | 字段宽度与取值集扩展是本批唯一 DB 语义变化，**无 DDL**（text 列，无需迁移） |
| P1 AC-22（`compile.mode=node` 条件句）在 P1 记 N/A 移交 P3 | **本批就是 AC-22 的兑现批次**，兑现即关闭 |

---

## 2. 部署足迹选型（≥3 方案，每项写代价）

> 背景：ADR-0002「部署形态」一节本来就规划了 `dimlu-compiler` Node 容器（决定 2 + 部署形态清单）；ADR-0003 把后端表述为「单 JAR」，P1-SPEC §0.3 成本约束随之写成「单 JAR + PostgreSQL + Redis + RustFS + Nginx」5 组件。P1 实际未部署编译 sidecar（structural 门槛够用），于是「单 JAR 足迹」成了事实。P3 引入 Node 编译 = 新增部署单元，必须显式权衡而不是顺手加容器。

### 2.1 方案对比

| 方案 | 做法 | 代价 | 判定 |
|---|---|---|---|
| **A. Node sidecar 容器（倾向）** | `docker-compose.yml` 加 `dimlu-compiler` 服务（内网端口 9100），Java `NodeCompileGate` HTTP 调用 | +1 容器（内存 ~150MB）、+1 健康检查与启停顺序、私有化交付文档多一段 | 与 ADR-0002 原始部署形态一致；语义权威零漂移；node 挂了可用性边界清晰（§7） |
| B. GraalJS 内嵌 JVM | JAR 内嵌 GraalJS，构建期把 TS 编译成 JS 打进 JAR，运行时 JVM 内求值 | 依赖面 +GraalVM 相关库（镜像 +~200MB）；TS→JS 构建管线要在 Java 构建里复刻 npm 生态（ajv/jsep/sucrase 的 Node API 依赖需 polyfill）；诊断与浏览器行为的一致性验证复杂度不降反升；A方案的全部漂移风险一个不少，还多一层引擎差异 | 收益只有「少一个容器」，付出的是最贵的工具链复杂度。否决 |
| C. JAR 托管 Node 子进程 | Java `ProcessHandle` 启停宿主机 node 进程 | 要求宿主机预装 node（破坏「镜像即部署单元」）；进程生命周期、崩溃重启、stdout 日志接管全要在 Java 手写一遍，等于自己实现一个劣化版容器编排 | 否决 |
| D. Java 重写深度规则 | Java 复刻 validate.ts/validate-page.ts | **被明令禁止**：ADR-0002 关键诊断表 + P1 §6.1「Java 侧禁止出现 @dimlu/compiler 规则的 Java 复刻实现」（证据：P1-SPEC §6.1 证据锚点）。registry 含 `validateProps` 等回调函数，Java 无法复刻 | 否决（合规性） |

**定案（契约 C1）**：选方案 A。ADR-0009 记录本决策与 ADR-0003 的关系：**「单 JAR」指后端控制面是单 JAR（不上注册中心/网关/流程引擎拆分），不排除编译 sidecar**；P1-SPEC §0.3 成本约束修订为 6 组件（单 JAR + Node 编译服务 + PostgreSQL + Redis + RustFS + Nginx）。

### 2.2 足迹变化的运维代价（不藏）

- 私有化交付清单：`docker-compose.yml` +1 服务、`.env.example` +2 变量、健康检查 +1、内存预算 +150MB。
- 启动顺序：compose `depends_on` + Java 启动探测（§8 AC-03），node 先于 Java 就绪或 Java 重试探测 3 次后失败退出。
- node 服务无状态、无盘、无 DB——挂了只影响「冻结/发布」写路径，读路径与 workbench 完全不受影响。

### 2.3 irFormat 定案（契约 C2）

P1-SPEC §6.2 注释里的「P3: application-plan@1」**本批不兑现**：ir 仍为 `canonical(document)`，`irFormat` 仍为 `application-schema@0.1`。

- 理由：workbench 渲染器消费的仍是 `ApplicationSchema`；引入 plan IR 需要新渲染器与双格式共存，而本批范围是「深度校验」。plan IR 无消费者 = 孤儿能力（能力缝纪律，直接删或标注不做）。
- 后果：`revision.compiler_version` 从 `structural-0.1.0` 变为 `node-0.1.0` 时，`irFormat` 不变，P1 既有 bundle 读路径零影响；`irFormat` 字段的「区分格式世代」职责推迟到真正下沉 IR 的批次回本文件补签。

---

## 3. 深度规则定义（三条，精确语义）

> 语义权威：`packages/schema/validate.ts` + `packages/schema/validate-page.ts` + `packages/runtime/*`。以下定义是对既有 TS 语义的**契约化**，不是新发明——node 服务跑的就是这份代码，本节回答「structural 门禁放行的东西里，哪些属于深度门禁管辖」。

### 3.1 引用解析（reference resolution）

**语义**：文档中每个符号引用都必须能解析到注册表或文档内的定义。校验对象与 issue code：

| 校验对象 | issue code（沿用前端码表） | 典型 path |
|---|---|---|
| state/state.set 结果状态/repeat 作用域 | `state.missing`、`scope.missing`、`scope.invalid` | `/pages/*/…` |
| 数据源（页面级 + 共享）与 `ref` 指向 | `source.missing`、`source.ref`、`source.id`、`source.reference` | `/pages/*/dataSources/*`、`/sharedDataSources/*` |
| transport / 组件 / 动作 / 计算函数依赖声明与版本 | `dependency.missing`、`dependency.version`、`dependency.undeclared`、`transport.missing` | `/dependencies/*`、`/pages/*/children/*` |
| 表单 / 字段 / 明细数组绑定 | `form.missing`、`field.missing`、`form.binding`、`array.binding`、`field.id`、`field.path` | `/pages/*/forms/*`、`/pages/*/children/*` |
| 页面 ID / 入口页 / 动作函数 / 应用方法 | `page.missing`、`page.action.missing`、`method.id`、`computed.missing`、`id.duplicate` | `/entryPageId`、`/methods/*` |
| 事件名 / 插槽与插槽参数 | `event.unknown`、`slot.unknown`、`slot.param` | `/pages/*/children/*/on/*` |

### 3.2 表达式编译（expression compilation）

**语义**：所有可执行片段必须能在服务端用与浏览器相同的编译器成功编译。包括：

| 校验对象 | 编译器（TS 唯一实现） | issue code |
|---|---|---|
| 值绑定表达式（props/when/repeat/input/rule.test） | `packages/runtime/expression.ts` `compileValue` | `expression.invalid` |
| page actionCode（TS 源码） | `src/code/compiler.ts`（sucrase 3.35.1）+ `packages/runtime/page-actions.ts` | `page.action.compile` |
| 应用方法 methods | `packages/runtime/application-methods.ts` `withApplicationMethods` | `method.compile` |
| 正则规则 pattern | `new RegExp(value)` 可构造性 | `rule.pattern` |
| styleCss / 页面 css 来源 | `packages/schema/style-source.ts` 等 | `style.source`、`page.style.source` |

### 3.3 类型收窄（type narrowing）

**语义**：凡是能在冻结时刻静态确定类型的绑定，其类型必须与消费方契约一致。`knownType` 能收窄（stateRef/fieldRef/formValues/dataRef 无 path）就检查，收窄不了（表达式、`json` 类型）放行——与前端行为逐条一致，不加强、不放松。

| 校验对象 | issue code |
|---|---|
| 数据源 initial/input 与 transport 契约 | `source.type`、`source.input` |
| 动作参数/返回值与目标状态 | `action.type`、`action.output`、`logic.type` |
| state 初始值 / 字段初始值 / 表单规则类型 | `state.type`、`field.type`、`rule.type`、`rule.range`、`field.format` |
| 组件 props 字面量与样式值 | `prop.type`、`prop.value`、`style.type`、`style.value` |

### 3.4 错误表达（issue 契约）

- 沿用 P1 §4.3：`VALIDATION_FAILED`(422) + `{issues:[{path,code,message}]}`，`path` 用 JSON Pointer，`code` 用上表前端码表**原值**。
- `message` 原样透传 TS 实现产出的文案（node 侧不做二次加工），保证与编辑器内即时校验文案一致。
- `diagnosticsDigest = sha256(canonical(diagnostics))` 仍由 **Java `CanonicalJson`** 计算（§5.2）。

---

## 4. 校验边界表（structural 门禁 vs 深度门禁）

| 校验 | 归属 | 生效模式 | 实现位置 |
|---|---|---|---|
| draft-07 shape 子集（`schemaVersion`、`required`、`additionalProperties:false`、id pattern、`forbiddenObjectKeys`、`dependencies` 版本格式） | **结构门禁** | 两种模式都在，先跑 | Java `StructuralValidator`（逐字节不变） |
| §3.1 引用解析 | **深度门禁** | 仅 `compile.mode=node` | node 服务（import `validate.ts`） |
| §3.2 表达式编译 | **深度门禁** | 仅 `compile.mode=node` | node 服务（同一 sucrase/runtime） |
| §3.3 类型收窄 | **深度门禁** | 仅 `compile.mode=node` | node 服务（registry 契约集） |
| canonical / schemaHash / diagnosticsDigest | 门禁基础设施 | 两种模式 | Java `CanonicalJson`（唯一实现，能力缝不变） |
| 签名 / key_id / bundle 内容寻址 | 发布链路（P0-A） | 两种模式 | Java（本批零改动） |

边界判据一句话：**shape 归 Java，语义归 TS；node 模式 = structural 全集 + 深度全集**，不存在「node 模式跳过结构校验」的路径——这样 structural 回归在两种模式下都成立（§13 AC-01/AC-16）。

---

## 5. Node 编译服务契约

### 5.1 服务形态

- 仓库根 `dimlu-compiler/`：无状态 HTTP 服务，单进程，不连 PG/Redis/RustFS，无持久化。
- 仅容器网络可达（compose 内 9100 端口），**Nginx 不暴露、不发布到宿主机**（对齐 P1 §4.2「内部端点仅容器网络可达」）。
- 编译是纯函数：同输入必同输出，无副作用 → **不需要幂等键**，调用方重试安全（但本批调用方不自动重试，§7.2）。

### 5.2 `POST /internal/compile`（唯一业务端点）

请求（Content-Type: application/json）：

```json
{
  "document": { "...": "ApplicationSchema 原样（P1 draft/revision.document 同构）" }
}
```

成功响应（HTTP 200，**无论门禁是否通过**）：

```json
{
  "ok": true,
  "irFormat": "application-schema@0.1",
  "compilerVersion": "node-0.1.0",
  "diagnostics": [ { "path": "/pages/0/children/3", "code": "state.missing", "message": "未知状态 cart" } ]
}
```

契约要点：

| 要点 | 决定 | 理由 |
|---|---|---|
| `ok` 语义 | `ok == (diagnostics 为空)`；非空诊断不是 HTTP 错误，是正常业务结果 | 门禁判定是查询，不是故障；Java 侧把非空诊断映射为 422（§6.2） |
| hash/digest | **node 不返回 schemaHash/diagnosticsDigest/ir 字节**——Java 拿 `document` 自己 canonical + sha256 | `CanonicalJson` 必须保持 Java 唯一实现（P1 §6.3 能力缝红线）；node 返回这些字段 = 第二套 canonical 实现，禁止 |
| `irFormat`/`compilerVersion` | node 声明，Java 原样写入 CompileResult → revision/release 行 | 版本溯源由语义权威自己声明 |
| 诊断结构 | `{path, code, message}`，path 为 JSON Pointer | 与 P1 §4.3 issue 契约同构，前端/日志零适配 |
| 请求体上限 | 2MB，超限 HTTP 413（P1 §0.3 草稿 <1MB，2 倍余量）。**定案 A（2026-12-14，QA F4）：此上限是 compiler 端点的传输保护，不是产品级文档上限——Java/structural 模式无文档大小检查属如实描述，不是缺陷**；由此产生的双模式接受集不一致（structural 放行的 >2MB 文档切 node 后冻结/发布 503）为**已登记已知差距**（§9 已知坑 7，附重启触发条件） | 显式失败，不截断；MVP 阶段不为假设性场景付契约变更 + 全量回归 + 存量重启的代价（QA/运维/主理人三方一致倾向） |
| 服务错误 | 形状非法 → 400；内部异常 → 500 `{ok:false,error:"internal"}`（不回显堆栈）；请求体超限 → 413 | Java 侧统一映射为 `COMPILE_GATE_UNAVAILABLE`（§7.2 fail-closed 维持原样）。**定案 A：compiler 413 被 fail-closed 吞成 503 的语义错标为已接受的 MVP 已知差距（§9 坑 7），本批不做 413 透传分支**；触发条件命中后回本文件按方案 B（前置检查 + 透传）重签 |

### 5.3 `GET /internal/compile/health`（编排健康检查）

HTTP 200 `{"status":"ok","compilerVersion":"node-0.1.0"}`。Java 启动探测与 compose healthcheck 共用（§8）。

### 5.4 代码复用纪律（防漂移的根基）

- [ ] node 服务深度校验入口**只准 import** `packages/schema/validate.ts`、`packages/runtime/*`、registry 构造代码；禁止复制粘贴任何校验逻辑到 `dimlu-compiler/` 内部。（证据：`dimlu-compiler/` 内无 `.ts` 校验实现文件）
- [ ] node 服务不得在**校验路径上渲染**任何组件：不调用渲染器、不触碰 DOM、不执行组件函数；React 组件仅作为 registry 构造的依赖被加载。（证据：`dimlu-compiler/` 无 render/createRoot 调用）
- [ ] registry 构造允许 import 整个 `src/materials.tsx`（含 React 聚合）：与编辑器同一 registry 对象是「零漂移」的直接来源，React 聚合是该 registry 的构造事实。（证据：`dimlu-compiler/src/compile.ts`）

**§5.4 注记（2026-12-13 活规格修订，签发：高见远）**：本节原稿写「只 import `extendedContracts` 契约集、不得 import `src/materials/*.tsx` 渲染器」，与 P3-B 实际实现（`compile.ts` import 整个 `src/materials.tsx`）存在字面张力——QA P3-E 验收（PASS）指出：原稿的合规替代路径「contract-only 纯代码搬移」会改动 `src/materials/`，违反 §10/§14「前端零 diff」契约，两条契约互斥。**定案：接受「import 整个 `src/materials.tsx`」为 §5.4 的合规实现**。理由：

1. **语义权威复用优先于 import 面最小化**。本纪律的本意（§1 现状盘点）是「深度规则语义权威 = TS 代码，Java 不复刻、node 不复制」；import 整个 materials.tsx 得到的是与编辑器**同一个 registry 对象**，这是 golden 对拍 46/46 全等（`outputs/p3-acceptance/`、QA 独立复核）的直接原因。改判定标准为「语义来源唯一 + 校验路径无渲染」，比「import 路径面最小」更接近纪律本意。
2. **contract-only 搬移违反前端零 diff，且是复制语义权威的开始**。搬移 = 改 `src/materials/` 源码（违反 §14），或 node 侧另立契约模块（= 第二份 registry 定义，漂移风险重临）。两条契约冲突时，**零 diff 与零漂移都是硬约束，import 面是软约束**——牺牲软约束。
3. **代价已登记（§9.2 已知坑 2）**：node 镜像因此多打包 React 等渲染依赖（Dockerfile 体积代价）；node 侧加载 React 组件定义但不执行渲染，无运行时副作用。
4. **contract-only 搬移登记为「不做」**，显式触发条件（满足其一才回本文件补签）：a) `src/materials.tsx` 构造路径出现真正影响 node 启动的副作用（如 import 即触网/触盘）；b) 镜像体积代价超出可接受阈值；c) 未来出现非 Dimlu 编辑器的第二消费方需要 contract-only registry。届时搬移设计：在 `src/materials/` 内新增 contract-only 构造模块、`src/materials.tsx` 聚合改为 re-use 该模块（单一数据源不变）、`compile.ts` 改 import 该模块——三步均为语义保持重构，走独立批次 + 前端 golden 回归。

---

## 6. Java 侧切换契约

### 6.1 模式开关（契约 C4）

- 配置项：`DIMLU_P3_COMPILE_MODE`，取值仅 `structural`（默认）| `node`。
- 缺省 = `structural`：**存量部署升级到本批零动作、行为逐字节不变**（Expand→Migrate→Contract 纪律，对齐 P2 D7 模式）。
- 两个实现都常驻代码：`NodeCompileGate` 用 `@ConditionalOnProperty(name="dimlu.compile.mode", havingValue="node")` 装配，structural 为缺省兜底 Bean；非法取值启动失败（E18）。
- `mode=node` 时启动流程：读 `DIMLU_P3_COMPILER_URL`（必填，缺失启动失败）→ 探测 `GET /internal/compile/health`（连接 1s/读取 3s，重试 3 次）→ 失败启动退出，日志 `COMPILER_PROBE {"ok":false,"expected":"...","actual":"..."}`（对齐 RustFS 探测纪律，§7.2 P1）。

### 6.2 `NodeCompileGate` 编译序列

```
compile(document):
  1. Java structural 校验（与 P1 逐字节同一份 StructuralValidator 调用）→ 不过：422 issues，终止
  2. POST /internal/compile {document}（超时见 §7.1）
     - 200 + ok=true + diagnostics=[] → 走步骤 3
     - 200 + diagnostics 非空 → 422 VALIDATION_FAILED + issues（原样映射）
     - 超时/连接失败/非 200 → 503 COMPILE_GATE_UNAVAILABLE（§7.2，绝不降级）
  3. Java CanonicalJson：canonical(document) → ir 字节、schemaHash；canonical(diagnostics) → diagnosticsDigest
  4. 返回 CompileResult{irFormat, irJson, schemaHash, compilerVersion=node 声明值,
     diagnosticsDigest, capabilities=[], diagnosticsJson}
```

- `RevisionService`（冻结）与 `ReleaseService`（发布）走的都是同一个 `CompileGatePort` Bean → 两个写入口在 node 模式下都受深度门禁约束，降级行为一致。

### 6.3 `gate_result` 取值扩展（契约 C5，实现批次的必改点）

| 项 | 旧契约（P1） | 新契约（本批） |
|---|---|---|
| `revision.gate_result` 取值集 | `structural-pass` | `structural-pass` ∪ `deep-pass` |
| `release` 发布守卫 | `ReleaseService:105` 仅接受 `structural-pass` | 接受 `{structural-pass, deep-pass}`；其余仍 422 `gate_failed` |
| `compiler_version` 白名单 | `structural-0.1.0` | `structural-0.1.0`、`node-0.1.0`（代码常量写死，升级走发版，不开 env 白名单） |
| `irFormat` | `application-schema@0.1` | 不变（§2.3） |

- `deep-pass` 蕴含 structural 已通过（序列步骤 1 在前），故守卫接受 `deep-pass` 不降低任何门槛。
- 本批无 DDL：`gate_result`/`compiler_version` 均为 text 列，取值集扩展不动表结构。

---

## 7. 超时与降级语义

### 7.1 超时预算（外层 > 内层，逐层递减）

| 层 | 预算 | 依据 |
|---|---|---|
| Java → node HTTP 客户端 | 连接 1s / 读取 **3s**（P1 AC-23 已锁 compile ≤3s） | 外层 |
| node 服务内部处理 deadline | **2.5s**，超时自身返回 500 | 内层（必须小于 3s，让 Java 先收到响应而不是读到半截） |
| 请求体上限 | 2MB | §5.2 |

### 7.2 降级语义（契约 C6，倾向已签，待拍板项 §12-2 复核）

**倾向：fail-closed——node 不可用即拒绝冻结/发布（503），绝不静默降级回 structural。**

- 理由：深度门禁存在的意义就是拦住「结构合法但语义损坏」的页面（悬空引用、编译不过的表达式、类型不匹配）进入 workbench。fail-open 会把 P1 已知的弱点在无人察觉的情况下重新打开——发布成功了，页面在浏览器里崩，故障被发现的位置从发布门禁挪到用户屏幕。
- 可用性代价：node 宕机期间无法冻结新 revision、无法发布。**编辑、草稿保存、已发布应用的读取渲染全部不受影响**（发布是低频写路径，内网单节点 node 与 Java 同 compose 栈同生共死，可用性损失窗口 ≈ 0）。
- 错误表达：新错误码 `COMPILE_GATE_UNAVAILABLE`（HTTP 503），`data:{}`，`message` 固定文案不透传 node 堆栈。前端错误码枚举 +1（这是唯一的前端触点，属错误处理分支，不算「前端代码改动」，见 §14 边界说明）。
- **无自动重试**：编译是用户触发的幂等写路径，重试由用户重按发布完成；自动重试只会把 3s 等待放大成 9s 卡顿。
- 若主理人改拍 fail-open：必须同时要求 degraded 发布写 `diagnostics:[{"path":"/","code":"gate.degraded","message":"node 编译服务不可用，本次发布仅通过结构校验"}]` 入 revision 行 + `/internal/health` 暴露 degraded 计数——可观测性是 fail-open 的入场费。本文件按 fail-closed 签发。

---

## 8. 配置契约（env 名属于部署契约）

| 变量 | 必填 | 语义 | 失败语义 |
|---|---|---|---|
| `DIMLU_P3_COMPILE_MODE` | 否（默认 `structural`） | 编译门禁模式 | 取值非 `structural|node` → 启动失败指名字段 |
| `DIMLU_P3_COMPILER_URL` | mode=node 时必填 | node 服务 base URL（如 `http://dimlu-compiler:9100`） | 缺失/URL 非法 → 启动失败；健康探测失败 → 启动失败（§6.1） |

- mode=structural 时 `DIMLU_P3_COMPILER_URL` **不校验**（允许配置了但未启用）。
- node 服务自身无必填 env（无密钥、无凭据）；`.env.example` 登记两个变量。

---

## 9. 已知坑（写进规格，事前规避）

1. **registry 夹带 React**：`src/materials/index.ts` 同时导出渲染物料与契约集，node 服务误 import 渲染器会把 jsdom/React 拉进编译服务。缓解：只 import `extendedContracts`（§5.4），CI 加 import 边界检查。
2. **sucrase 版本漂移**：浏览器与 node 各装一份 sucrase，版本不同 → 同一 actionCode 编译结果不同 → golden 对拍失败。缓解：`dimlu-compiler/package.json` 精确 pin 3.35.1 + 锁文件（§0.2）。
3. **canonical 第二实现**：node「顺手」算 hash 看似方便，实际制造 P1 已知坑 1（canonical 漂移）。缓解：响应契约不含任何 hash 字段（§5.2）。
4. **发布守卫漏改**：`ReleaseService:105` 硬编码 `structural-pass`，node 模式冻结成功但发布必 422——这是实现批次**第一个**要改的点，验收 AC-10 直接覆盖。
5. **`deep-pass` 回切 structural**：node 模式冻结的 revision 若在 structural 模式实例上发布，守卫接受 `deep-pass` 吗？契约：**接受**（`deep-pass` 严格强于 `structural-pass`，且 ir 内容同构）；但 `compiler_version=node-0.1.0` 的 revision 在白名单里也放行——白名单按 compilerVersion 校验而非按本机模式，跨模式不产生孤儿数据。
6. **compose 健康检查误判**：node 编译是 CPU 密集短任务，healthcheck 用 `/internal/compile/health`（不真编译），避免高峰期被误杀重启。
7. **双模式文档大小接受集不一致（定案 A 登记，2026-12-14，QA F4）**：2MB 上限仅存在于 node compiler 请求体（§5.2 传输保护），Java/structural 无文档大小检查。后果：structural 放行的 >2MB 文档切 `compile.mode=node` 后，冻结/发布永远 503 `COMPILE_GATE_UNAVAILABLE`（compiler 413 被 fail-closed 吞掉，客户端错误被错标为服务不可用）。缓解：切 node 是显式运维操作，部署文档如实描述并要求切模式前预清理 >2MB 文档；真实业务文档 KB 级，2.6MB 为测试极端（QA/运维/主理人三方一致倾向 A）。**重启触发条件（满足其一必须回本文件按方案 B 重签：Java 冻结/发布前置检查 + NodeCompileGate 413 透传为 413 结构化信封）**：a) node 模式将成为默认稳态；b) 真实文档规模接近上限（如 P95 序列化体积 > 512KB）；c) 出现多租户/批量模式切换等不可逐租户人工预清理的场景；d) 503 语义错标产生真实客诉或排障混淆。

---

## 10. 双模式切换与兼容

- [ ] `compile.mode=structural` 默认路径行为逐字节回归：P1 全部 fixture（`dimlu-core/src/test/resources/fixtures/`）在 structural 模式下 CompileResult 七字段与 P1 交付时完全一致。（证据：golden fixture 回归测试）
- [ ] `compile.mode=node` 显式开启：改 env + 重启，无 API/前端/DB 变更。（证据：`DIMLU_P3_COMPILE_MODE`）
- [ ] 可随时切回 structural：既有 `deep-pass` revision 仍可发布（§9.5）。（证据：gate_result 白名单）
- [ ] 前端零改动：`src/`、`packages/`、`public/` 本批实现 diff 为空（错误码枚举属 P2 已有 client 错误分支扩展，见 §14）。（证据：git diff --stat 前端路径）
- [ ] P1 AC-22（移交本批）随本批兑现关闭。（证据：`NodeCompileGate`、`POST /internal/compile`）

---

## 11. 验收标准（EARS 格式，每条带编号与证据）

- [ ] **AC-01**（ubiquitous）系统应支持 `compile.mode=structural|node` 双模式；默认 `structural`，且 structural 模式下全部 P1 golden fixture 的 CompileResult 逐字节不变。（证据：`DIMLU_P3_COMPILE_MODE`、golden 回归）
- [ ] **AC-02**（unwanted）若 `DIMLU_P3_COMPILE_MODE` 取值非法，或 `compile.mode=node` 而 `DIMLU_P3_COMPILER_URL` 缺失/非法，则系统应启动失败并指名字段，不生成默认值。（证据：E18、`DIMLU_P3_COMPILER_URL`）
- [ ] **AC-03**（event）当 `compile.mode=node` 启动时，系统应探测 `GET /internal/compile/health`（连接 1s/读取 3s、重试 3 次），失败则启动退出并输出 `COMPILER_PROBE` 指名期望与实际。（证据：`COMPILER_PROBE`、`/internal/compile/health`）
- [ ] **AC-04**（unwanted）若 `compile.mode=node` 且文档存在未解析引用（悬空 state/数据源/依赖/表单字段/入口页），则创建 Revision 应返回 422 `VALIDATION_FAILED` + 引用解析类 issue（`state.missing`/`source.missing`/`dependency.missing`/`page.missing` 等），且不落库。（证据：§3.1 码表）
- [ ] **AC-05**（unwanted）若值绑定表达式、page actionCode 或应用方法无法编译，则系统应返回 422 + `expression.invalid`/`page.action.compile`/`method.compile` issue，message 与编辑器内即时校验文案一致。（证据：§3.2）
- [ ] **AC-06**（unwanted）若绑定的静态可收窄类型与 registry 契约不符，则系统应返回 422 + `source.type`/`logic.type`/`action.output` 类 issue。（证据：§3.3）
- [ ] **AC-07**（event）当 node 诊断为空时，系统应写 `gate_result=deep-pass`、`compiler_version=node-0.1.0` 进 revision 行，`irFormat` 仍为 `application-schema@0.1`。（证据：`deep-pass`、`node-0.1.0`）
- [ ] **AC-08**（unwanted）若 node 服务不可达、超时（>3s）或返回非 200，则 Revision 与 Release 创建应返回 503 `COMPILE_GATE_UNAVAILABLE`，**不得**静默降级为 structural 放行（倾向，§12-2 复核）。（证据：`COMPILE_GATE_UNAVAILABLE`）
- [ ] **AC-09**（event）当 `compile.mode=node` 走通完整发布链（PUT draft → revisions → releases → pointer → bundle）时，bundle 内容与 `schema_hash` 一致、workbench 渲染一致，发布链路无任何前端改动。（证据：`POST /internal/compile`、E2E 脚本）
- [ ] **AC-10**（ubiquitous）发布守卫应接受 `gate_result ∈ {structural-pass, deep-pass}`，其余取值仍 422 `gate_failed`；`compiler_version` 白名单为 `{structural-0.1.0, node-0.1.0}`。（证据：`ReleaseService` 守卫、`deep-pass`）
- [ ] **AC-11**（event）当对 golden 对拍集（≥30 条含正反向用例）分别运行 node 服务与前端 `validateApplication` 时，两者产出的 `{path,code,message}` 列表应完全一致。（证据：golden 对拍测试）
- [ ] **AC-12**（ubiquitous）系统应保证 Java→node 调用连接超时 1s、读取超时 3s、无自动重试；node 内部 deadline 2.5s；请求体 >2MB 返回 413 不截断。（证据：E11、§5.2）
- [ ] **AC-13**（ubiquitous）node 编译服务应仅容器内网可达（compose 网络，Nginx 不暴露），无状态、无 DB 依赖、崩溃不污染任何持久化数据。（证据：`dimlu-compiler`、docker-compose.yml）
- [ ] **AC-14**（ubiquitous）`dimlu-compiler/` 不得包含校验逻辑复制品、校验路径上不得有渲染调用（不执行组件函数、不触 DOM）；深度校验语义只来自 `packages/schema`/`packages/runtime` + registry 构造代码（含 import 整个 `src/materials.tsx`，§5.4 注记 2026-12-13 修订）。（证据：§5.4、`outputs/p3-acceptance/`）
- [ ] **AC-15**（event）当把 `compile.mode` 从 `node` 切回 `structural` 时，系统应能发布既有 `gate_result=deep-pass` 的 revision（§9.5），且新冻结 revision 恢复 `structural-pass`。（证据：gate_result 白名单）
- [ ] **AC-16**（ubiquitous）工程门禁 P0 应零命中（`gates_engineering.py --min-sev P0` 退出码 0），`spec_check` 证据命中率 ≥80%。（证据：`gates_engineering.py`）

**AC-22 兑现说明**：P1-SPEC AC-22 在本批由 AC-01/AC-07/AC-09 共同兑现，P1 例外清单随之关闭。

---

## 12. 待拍板项（每项带倾向；1、2 建议主理人转用户过目）

| # | 待拍板 | 候选与代价 | 倾向 | 主理人裁定（2026-12-13） |
|---|---|---|---|---|
| 1 | **部署足迹 5→6 组件**（新增 Node 编译容器） | A sidecar（+1 容器 ~150MB 内存，交付文档 +1 段）；B GraalJS 内嵌（工具链复杂度最高，否决理由 §2.1）；C 维持 5 组件不做人 P3 深度校验（深度规则继续缺位，坏页面可发布） | **A**。运维代价最小且与 ADR-0002 原始形态一致；已出 ADR-0009。**建议用户过目**（私有化部署清单变化） | **A（用户过目签字）** |
| 2 | **降级语义 fail-closed vs fail-open** | fail-closed（node 挂 = 不能发布，编辑/读取不受影响）；fail-open（node 挂 = 静默只做结构校验，坏页面可上线，需补 degraded 可观测性） | **fail-closed**。深度门禁的价值就在于不放行语义损坏的页面。**建议用户过目**（可用性取舍） | **fail-closed（用户过目签字）** |
| 3 | irFormat 是否本批引入 `application-plan@1` | 引入 = +新渲染器 + 双格式共存；不引入 = ir 仍直通 | **本批不引入**（无消费者即不做，§2.3）。架构师可定，知会即可 | **不引入（架构师可定知会）** |
| 4 | `compiler_version` 白名单形式 | env 白名单（运维灵活）vs 代码常量（版本锚定纪律） | **代码常量** `{structural-0.1.0, node-0.1.0}`，升级走发版。架构师可定 | **代码常量（架构师可定知会）** |
| 5 | Node 版本锚定 | 22.x LTS（本机 22.23.4）vs 20.x | **22.x LTS，镜像 tag 写死小版本**。架构师可定 | **22.x LTS（架构师可定知会）** |

---

## 13. 端到端验证（实现批次的验收脚本骨架，本批只定义不执行）

1. structural 回归：P1 golden fixture 全量跑 structural 模式，CompileResult 与 P1 基线逐字节比对。
2. node 模式正反向：对 §3 三类规则各造 1 正 1 反 fixture（反向 6 条：悬空 state、未声明依赖、非法表达式、不可编译 actionCode、类型不匹配、非法正则），断言 422 + 指定 code。
3. 降级三连：停 node 容器 → 冻结 503 → 发布 503 → 草稿保存仍 200；重启容器 → 全链恢复。
4. 双模式回归：node 模式发布成功 → 切 structural → 同 revision 发布成功（AC-15）。
5. golden 对拍：node 诊断 vs 前端 `validateApplication`，≥30 条 fixture 全等（AC-11）。
6. 前端零改动：`git diff --stat -- src packages public` 为空。

---

## 14. 前端触点边界说明

「前端零改动」的精确含义：**编辑器校验逻辑、校验时机、API 调用、数据流全部不变**。唯一允许的触碰点是错误处理分支新增 `COMPILE_GATE_UNAVAILABLE` 枚举与对应提示文案（P2 `client.ts` 错误码枚举模式的延续）；若实现时连它也可由通用兜底分支覆盖，则连这一处都不改。除此之外任何前端 diff 都违反本契约。

---

## 附录 A 门禁映射（规范怎么说 → 代码里搜什么）

| 规则 | 落地位置 | 门禁 / 命令 |
|---|---|---|
| 校验边界（shape 归 Java，语义归 TS） | §4 边界表 | 本文件 §14 零 diff 检查 |
| Java 不复刻 compiler 规则 | §5.4 import 纪律 | AC-14 / 代码评审 |
| 外部调用超时 | §7.1 预算表 | E11 |
| 配置 fail-fast | §8 env 表 | E07/E18 |
| 无静默降级 | §7.2 fail-closed | AC-08 |
| 能力缝（canonical 唯一实现） | §5.2 响应契约无 hash 字段 | 代码评审 |
| 新错误码 | `COMPILE_GATE_UNAVAILABLE` 503 | `ErrorCode` 枚举 + AC-08 |
| compose 服务边界 | `dimlu-compiler` 内网端口 | AC-13 |

## 附录 B 关键术语（三行制：人话 / 决定 / 代价）

```
[术语] Node 编译 sidecar
[人话] 旁边再站一个懂 JavaScript 的裁判，发布前把页面语义真正验一遍
[决定] dimlu-compiler 容器，只跑仓库里同一份 TS 校验代码，内网可达，无状态
[代价] 中：部署清单 5→6 组件、内存 +150MB；换来的是 Java 永远不用复刻 compiler

[术语] 深度校验（引用解析/表达式编译/类型收窄）
[人话] 不只看表格长得对不对，还看里面每个名字找得到人、每段代码跑得起来、每处类型对得上
[决定] 三条规则语义与 issue 码全部沿用前端同一份实现，node 模式下服务端强制执行
[代价] 低-中：node 挂时发布被拒（fail-closed）；换来坏页面进不了 workbench

[术语] compile.mode
[人话] 一个开关：现在裁判是只看表格（structural），还是连意思也看（node）
[决定] env 开关默认 structural，行为逐字节不变；node 显式开启可随时切回
[代价] 低：多一个 env；存量部署升级零动作

[术语] fail-closed
[人话] 裁判缺席就取消比赛，而不是随便让球员上场
[决定] node 不可用 → 503 COMPILE_GATE_UNAVAILABLE，绝不降级放行
[代价] 可用性：宕机窗口内不能发布（低频写路径）；换来不会有坏页面悄悄上线
```

---

## 15. 实现注记（P3-B 后端批次，贝洛奇，2026-12-13）

> 本节为实现批次登记，不改契约字段。改动范围：`dimlu-core/` 源码 + 测试 + 本文件；前端 diff 为空（§10）。

### 15.1 落地文件

| 文件 | 内容 |
|---|---|
| `release/port/CompileGateContract.java` | 新增：契约常量唯一签发地——`ALLOWED_COMPILER_VERSIONS = {structural-0.1.0, node-0.1.0}`（代码常量，§12-4）、`ACCEPTED_GATE_RESULTS = {structural-pass, deep-pass}`、`gateResultFor(compilerVersion)` 推导、`isAcceptableGateResult` |
| `release/infra/NodeCompileGate.java` | 新增：`@ConditionalOnProperty(name="dimlu.compile.mode", havingValue="node")`；§6.2 四步序列；JDK HttpClient（零新依赖，§0.2）；响应契约违约（缺 diagnostics/irFormat、ok=false 诊断为空、体非 JSON 对象）与白名单外 compilerVersion 一律按 `COMPILE_GATE_UNAVAILABLE` 处理；不读 node 响应中的任何 hash 字段（能力缝红线，有单测钉死） |
| `release/infra/StructuralCompileGate.java` | 改：加 `@ConditionalOnProperty(... havingValue="structural", matchIfMissing=true)`——缺省兜底 Bean，行为零改动 |
| `common/config/CompileModeGuard.java` | 新增：模式守卫（AC-02/E18）——非法取值启动失败指名 `dimlu.compile.mode`；node 模式要求 `DIMLU_P3_COMPILER_URL` 必填且为 http/https 绝对地址；structural 模式不校验 compiler-url（§8） |
| `infra/config/CompilerStartupProbe.java` | 新增：`ApplicationRunner`，仅 node 模式装配；`GET /internal/compile/health` 重试 3 次（连接 1s/读取 3s），三次全败输出 `COMPILER_PROBE {"ok":false,"expected":...,"actual":...}` 后以异常终止启动（对齐 RUSTFS_PROBE）；health 的 compilerVersion 不在白名单亦判失败 |
| `revision/application/RevisionService.java` | 改：白名单扩为双版本常量；`gate_result` 由 `CompileGateContract.gateResultFor(compiled.compilerVersion())` 推导（AC-07），structural 路径产出不变 |
| `release/application/ReleaseService.java` | 改：§9 已知坑 4——原 `!"structural-pass".equals(...)` 硬编码守卫扩为 `CompileGateContract.isAcceptableGateResult`，接受 `{structural-pass, deep-pass}`，其余仍 422 `gate_failed`（AC-10/AC-15） |
| `common/api/ErrorCode.java` + `BusinessException.java` | 改：新增 `COMPILE_GATE_UNAVAILABLE(503)` 与 `compileGateUnavailable()` 工厂——`data` 恒为空对象、message 固定文案，不透传 node 堆栈（§7.2） |
| `application.yml` | 改：见 §15.2 |

### 15.2 配置落地（§8）

```yaml
dimlu:
  compile:
    mode: ${DIMLU_P3_COMPILE_MODE:structural}
    compiler-url: ${DIMLU_P3_COMPILER_URL:}
    connect-timeout-ms: 1000
    read-timeout-ms: 3000
```

- **env 更名登记**：P1 遗留占位符 `DIMLU_COMPILE_MODE` 改为契约 §8 的 `DIMLU_P3_COMPILE_MODE`（env 名属部署契约）。存量部署若从未显式设值则零影响（默认 structural 不变）；显式设过 node 的部署需改 env 名。
- **超时不设 env 口**：任务单曾按「占位符 + 默认值」预超时 env，实现按 §8 的 env 表（仅两个变量）与 AC-12「系统应保证 1s/3s」收窄——超时为契约固定值写死 yml（写法对齐 storage 节的 2000/3000），不开部署侧可调口，防止放宽破坏 AC-12。测试可经 `DimluProperties` 直接覆写。

### 15.3 gate_result 推导语义

`gate_result` 不再硬编码：由冻结时 `CompileResult.compilerVersion` 推导——`node-0.1.0 -> deep-pass`、`structural-0.1.0 -> structural-pass`。白名单按 compilerVersion 校验而非本机模式（§9.5），跨模式切换不产生孤儿数据。发布时 release 行 compilerVersion 取发布时编译的门禁声明值（structural 模式发布 deep-pass revision -> release 行记 `structural-0.1.0`，irFormat 不变 §2.3）。

### 15.4 测试证据（mvn -o test：146/146，P1 基线 113 零回归）

| 测试类 | 覆盖 |
|---|---|
| `NodeCompileGateTest`（10） | happy path 七字段、node 多给 hash 字段被无视（红线）、诊断非空->422 原样透传、structural 先行零 HTTP、fail-closed 四连（不可达/读超时+无重试仅 1 次请求/500/400）、白名单外版本、契约违约四型 |
| `CompileGateWiringTest`（4） | structural 缺省兜底装配、node 切换 + 探测 Runner 装配、非法取值/缺 URL 启动失败（AC-02） |
| `CompileModeGuardTest`（6） | 守卫矩阵全向（AC-02/E18） |
| `CompilerStartupProbeTest`（4） | 探测成败两向、重试 3 次、COMPILER_PROBE 消息语义（AC-03） |
| `GateResultExtensionTest`（6） | deep-pass 落库、白名单拒绝、契约语义、发布守卫接受/拒绝、切回 structural 后 deep-pass 可发布且新冻结恢复 structural-pass（AC-07/10/15） |
| `StructuralGoldenRegressionTest`（3） | P1 golden fixture 逐字节回归：page-one/page-two 七字段字面量封存（P1 基线 b1ba824 实测），失败必须修实现而非改期望值（AC-01） |
| `MockCompilerServer` | 一次性 127.0.0.1 随机端口 mock（JDK 内建 HttpServer），dimlu-compiler 未就绪前的联调用 |

### 15.5 交接边界

- 不做：compose 编排/`.env.example` 登记（运维卜宕机，env 名已对齐）、dimlu-compiler TS 实现（前端）、QA 真 sidecar 联调（§13 验证 2-5）。
- 错误信封：`COMPILE_GATE_UNAVAILABLE` 503 走 `GlobalExceptionHandler` 公共边界，`data:{}`；前端唯一触点是错误处理分支枚举（§14，本批前端 diff 为空）。
- `StructuralCompileGate.assertStructuralPass` 无调用方（P1 遗留），本批未删除亦未使用，避免无关改动。

---

## 16. QA 验收注记（预留，QA P3-E 批次登记处）

> 留给 QA 验收轮登记（PASS 结论、证据清单 `outputs/p3-acceptance/`）；本文件先占位编号，QA 未登记前本节为空。

## 17. 变更记录

| 日期 | 变更 | 签发 | 性质 |
|---|---|---|---|
| 2026-12-13 | 初版契约签发；主理人确认（§12 五项按倾向签定，契约锁定） | 高见远 / 主理人 | 契约 |
| 2026-12-13 | §5.4 注记 + AC-14 判定标准修订：接受「import 整个 `src/materials.tsx`」为合规实现（语义权威复用优先于 import 面最小化）；contract-only 搬移登记为「不做」，触发条件与搬移设计留痕（§5.4 注记第 4 条）。缘由：QA P3-E 验收 P1 级发现——原稿「只 import extendedContracts」与 P3-B 实际实现（`dimlu-compiler/src/compile.ts:4` import 整个 materials.tsx）字面不符，且原稿合规替代路径（搬移）与 §10/§14 前端零 diff 契约互斥；两条硬约束（零 diff / 零漂移）冲突时牺牲软约束（import 面）。功能性无变更：46/46 golden 对拍全等（`outputs/p3-acceptance/`），QA 独立复核通过 | 高见远 | 活规格修订（判定标准澄清，不改字段） |
| 2026-12-14 | 双模式文档大小语义定案（QA F4，三方意见 QA/运维/主理人均倾向 A，架构师签发）：**2MB 上限定性为 node compiler 端点传输保护，不是产品级文档上限——Java/structural 无检查属如实描述；不做 Java 前置检查、不做 413 透传（方案 B 的优雅性不值得 MVP 回归成本）**。已知差距登记 §9 已知坑 7 并附四个重启触发条件（node 变默认 / P95>512KB / 多租户批量切换 / 503 错标产生客诉）。§5.2 两行澄清 + §9 坑 7，不改任何契约字段，零代码变更；AC-08/AC-12 原文继续成立（compiler >2MB → 413、非 200 → 503 均为实现真值）。部署文档 deployment.md §6/§10.1 由运维按定案同步（切 node 前预清理 >2MB 文档写入操作步骤） | 高见远（定案） | 活规格修订（定性澄清，不改字段） |
