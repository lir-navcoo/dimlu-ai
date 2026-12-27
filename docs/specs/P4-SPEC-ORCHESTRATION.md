# P4 Spec（批次 4）：C3 逻辑编排——Flowable 流程引擎批次（规格即契约）

- 日期：2026-12-15
- 状态：**已锁定（主理人 2026-12-15 签字；§15 八项全落定确认——A/C 按倾向、B 图编辑器按裁定值补签 §3.5、D–H 架构师可定知会）**；锁定后本文件的契约部分不可单方修改。后端/前端可追加「实现注记」小节，不得改契约字段；要改先回本文件，由主理人同步
- 作者：首席架构师 高见远
- 重签说明：初版草案（2026-12-15，轻量引擎倾向）经主理人裁定**未被采纳**——§15 原四项用户过目项拍板为：#1 引擎形态 = **Flowable BPMN**（推翻轻量方案 A）、#2 触发器 = **含 Webhook**、#3 历史保留 = 30 天（按倾向）、#4 动作范围 = **含循环 forEach**（推翻「构造性无环」设计）。本文件按裁定值全文重签；初版的取舍论证保留在 §2.1（代价如实登记，不藏）
- 前置决策：`docs/specs/P1-SPEC.md` §4/§5（发布状态机与 bundle 签名）、`docs/specs/P3-SPEC-NODECOMPILE.md` §4/§5.4（TS 语义权威、node sidecar、双模式）、`docs/specs/P4-SPEC-DATA.md`（C2 数据面：分面原则、`data_rows`/`#27` 执行器、越权与超时纪律）、`docs/specs/P4-SPEC-OPENAPI.md`（C7 开放面/凭据/限流/审计先例）、`docs/specs/P4-SPEC-EXTENSIBILITY.md`（C9 扩展位先例）、`docs/decisions/ADR-0002-java-backend-architecture.md`（§8 Flowable 选型与 §9 部署映射**恢复生效**，见 ADR-0016）、`ADR-0003-infrastructure-stack.md`（足迹纪律）、`ADR-0010-open-api-credential-model.md`（Webhook secret 治理先例）、`ADR-0015`（被 ADR-0016 取代）
- 上游依据：`outputs/gap-analysis/gap-synthesis.md` §三（C3 = 触发器+动作链+条件分支+流程版本，PM 判定「平台 vs 框架」分水岭）；`outputs/gap-analysis/competitor-matrix.md` §3 C3（简道云 BPMN 式引擎/宜搭流程审批为对标水位）；`outputs/gap-analysis/dimlu-capability-inventory.md` §12-b（`capability/` 占位与 ADR-0002 §8 既有选型）
- 契约归属：**流程定义契约 `flow-model.v0.1.json`（JSON 声明 → TS 翻译 BPMN）、命名空间 `dimlu:flows`、触发器/动作类型白名单、`flow_webhooks`/`flow_deployments` 两表、Webhook 入站安全域、引擎部署与激活语义、执行历史（Flowable 原生）与 30 天清理、编译期 flow issue code 集、运行端点 #28–34、与 C7/C2 的边界由本文件签发**。后端可追加「实现注记」小节，不得改契约字段；要改先回本文件，由主理人同步前端
- 范围边界：本批做**Flowable 驱动的声明式自动化流程**：4 类触发器（数据变更/定时/手动/Webhook）+ 6 类动作（查询/建行/改行/删行/条件门/forEach 循环）+ 图校验与环检测 + Webhook 入站安全域 + Flowable 历史与清理 + **最小流程图编辑器**（§3.5，2026-12-15 裁定 B：可视化编辑 JSON 声明，不改翻译链）。**不做**：人工任务/审批/会签、原始 BPMN 直接编辑（图编辑器产出的仍是 JSON 声明，BPMN 仍是 TS 派生物）、并行网关、子流程调用、流程间触发（§12 全表）
- 工作树纪律：本 Spec 交付只新增 docs（本文件 + `ADR-0016` + `ADR-0015` 状态行修订）；不改源码、门禁、测试；实现另行开工
- 许可证门禁：Flowable engine 7.x = **Apache-2.0**（实现批次以 pom 传递依赖树复核为 AC 前置）；本批新增依赖仅 Flowable starter 一项（含其传递依赖），许可证树复核（GPL 家族禁入）为实现批次门禁项；GPL 家族底稿约束不变（Budibase/ToolJet 只读设计禁搬代码）
- P0 团队规则：架构文档不使用 emoji；图标纪律沿用 C9 锁定（`lucide-react@1.70.0`），流程 UI 为 C6 批次事项

---

## 0. 证据约定与版本锚定

### 0.1 证据约定

沿用 P1-SPEC §0.1 / P4-SPEC-DATA §0.1：`- [ ] ...（证据：<可在代码/SQL/文档中搜索的标识>）`。搜不到=证据不足，必须核实；没有证据的条目是愿望，不是需求。

### 0.2 版本锚定

| 组件 | 变更 / 约束 | 来源 |
|---|---|---|
| **Flowable 7.1.0**（Apache-2.0） | 新增依赖 `flowable-spring-boot-starter`（7.1.0，Jakarta 系，与 Spring Boot **3.5.14**/Java 21 兼容——pom 已核实）；**不引入 MQ**：内嵌 async executor 用引擎自有 `ACT_RU_JOB` 表 + 进程内线程池 | ADR-0016；`dimlu-core/pom.xml:16-28` |
| PostgreSQL 16.x | 引擎自有表 `ACT_*`（约 17 张，引擎自建自管，**不在 TENANT_TABLES**，隔离由访问层单点注入 tenantId，§5.4）；新表 `flow_webhooks`、`flow_deployments`；**无 `flow_runs`**（执行历史= Flowable `ACT_HI_*` 原生，§5.5） | 本文件 §5/§7 |
| `flow-model.v0.1.json` | **专用 JSON Schema（draft-07）**，架构师签发，唯一签发位置 = `dimlu-core` 资源侧（对齐 `data-model.v0.1.json` 先例），校验 `extensions["dimlu:flows"]` 载荷；**初版草案从未锁定**，本文件即 v0.1 首个签发版（§16 变更记录） | 本文件 §3 |
| ApplicationSchema | **不新增顶层字段、`schemaVersion` 仍 `0.1.0`**——走既有 `extensions` 扩展位（C2/C9 同款先例） | §3.1 |
| TypeScript 语义权威 | 流程合法性 + **JSON→BPMN 2.0 翻译**均走 TS（`packages/schema`/`packages/runtime`，node sidecar 执行）；Java/Flowable 不复刻平台校验规则 | §6（分面原则核心论证） |
| Node 编译服务 | 复用既有 `POST /internal/compile`，新增 flow issue code 集；`gate_result` 取值集不变 | §6 |
| 前端 | 流程编辑器 shell 新增：`@xyflow/react@12.x`（MIT，许可证门禁白名单内）图渲染库，**代码分割、仅编辑器 shell 加载、不在运行时首屏**；workbench 渲染链零改动 | §3.5/§10.1 |
| 开放面 | C7 14 端点不变；#28–33 不纳入开放面（key 态 404）；#34 是**独立的 Webhook 入站面**（自有 secret 认证，非 C7 凭据体系） | §8.1/§8.2 |

---

## 1. 现状盘点（只读，来自契约与代码）

| 现状事实 | 契约含义 |
|---|---|
| ADR-0002 §8 选型 Flowable（嵌入式 starter、与业务数据同 DataSource 同事务管理器）、§9 规定「流程定义独立版本化资产、不进 Release bundle、releaseKey→deploymentId 绑定、Outbox `release.activated` 激活部署」 | 主理人裁定**恢复该路线**。但 §9 的「不进 bundle」与 C2/C9 确立的 extensions 先例须调和：**定义源（JSON 声明）进 bundle 签名；引擎部署物（BPMN）是运行期派生物**——两者用 §9 的 releaseKey→deploymentId 映射衔接（§3.3/§5.2）。ADR-0016 记录该调和 |
| 初版草案（轻量引擎）三项否决 Flowable 的理由：消费者错配 / 语义权威分裂 / 与 extensions 割裂 | 主理人知情裁定仍选 Flowable（代价已呈报）。其中**语义权威分裂**一项在 Flowable 语境下被本文件重新论证化解：用户可编辑面只有 JSON 声明，BPMN 是 TS 翻译产物（编译器中间表示），Java 从不解释用户手写定义（§6.1——这是本重签的支点论证，P3 纪律硬边界不许静默放弃） |
| PM 硬分叉：执行位置（bundle 内 vs 服务端） | 延续 C2 分面原则在编排域的 Flowable 落法：TS 校验并翻译声明（编译期），Flowable 引擎执行 BPMN（运行期）。声明式前提保留：动作白名单封闭、无用户代码步骤（§12「永久不做」不变） |
| C2 已确立：`SqlTemplateExecutor`/`HttpQueryExecutor`/`DataRowService`/`DataQueryService` 带注入防护/allowlist/超时/租户注入 | 流程动作 = 对这批既有执行器的编排调用（经白名单 delegate），零新执行语义；执行预算逐字复用 |
| `extensions` 扩展位已被 C2/C9 使用，零兼容负担 | 流程声明走 `extensions["dimlu:flows"]`——同一扩展位第三租户（§3.1） |
| 6 组件足迹（ADR-0003）无 MQ；Flowable async executor 自带 DB 轮询 job executor | **不需要 MQ、不需要新 ADR 打破足迹**：Flowable 是嵌入式库不是新部署单元（单 JAR 内引擎 + 线程池）；代价=DB 表数 +17 张、JVM 内存增量（§10），ADR-0016 显式登记。ADR-0003「渐进启用治理组件」纪律不受影响 |
| `deployment.md` §12.1：schtasks 只用于宿主级备份 | 定时触发用 **Flowable 原生 timer start event**（引擎 job executor 驱动），不引入 schtasks、不引入 Spring `@Scheduled` 业务调度（引擎即调度权威，单点）；schtasks 领域边界不变 |
| `TenantContext` 三态 + `TenantLineConfig.TENANT_TABLES` 统一注入 | `flow_webhooks`/`flow_deployments` 纳入 TENANT_TABLES（第一列 tenant_id）；**ACT_* 引擎表不在拦截器射程**（引擎自管 schema）——隔离契约 = 全部引擎访问经 `FlowRunAccessService` 单点强制注入 TenantContext.tenantId（§5.4，E09 偏差登记，AC-OR-12） |
| C7 审计先例：`api_write_audit` 只答 key 态写；API Key secret = sha256 单向哈希（ADR-0010） | Webhook secret 治理逐字复用 C7 凭据先例：明文只在创建/轮换时返回一次，库内只存 sha256；执行审计 = Flowable `ACT_HI_*`（§5.5） |
| P1 分页契约 `{items,total,page,limit,hasMore}`、`limit≤100` | #29/#31 逐字沿用 |
| Spring Boot 3.5.14 / Java 21（`dimlu-core/pom.xml:16-28` 已核实） | Flowable 7.1.0（Jakarta 系）兼容锚定；Flowable 6.x（javax 系）不可用——版本锚定唯一（§0.2） |

---

## 2. 引擎形态：裁定执行与代价如实登记（契约 C1）

### 2.1 轻量方案 vs Flowable（初版对比保留，代价不藏）

| 方案 | 做法 | 初版判定（未采纳） | 主理人裁定值 |
|---|---|---|---|
| A. 轻量声明式引擎 | JSON 声明 + 进程内解释器 + PG 队列表 + JVM tick | 初版倾向：零新依赖、工程量小 | **未采纳**（2026-12-15 裁定） |
| **B. Flowable BPMN 引擎** | 嵌入式 `flowable-spring-boot-starter`，JSON 声明经 TS 翻译为 BPMN 2.0 XML 部署执行 | 初版否决三理由：①消费者错配（ACT_* 十余表 + job executor + 历史归档运维负担）②语义权威分裂风险 ③与 extensions 生态割裂 | **采纳（裁定值）**。三项代价如实落入契约：①运维代价 → §10.4 登记表；②语义权威 → §6.1 重新论证（JSON 单一可编辑面化解）；③割裂 → §3.3 调和（定义源进 bundle + 部署物运行期派生） |
| C. node sidecar 执行流程 | sidecar 跑解释器 | 双版一致否决：sidecar 契约无 DB/凭据/租户（P3 §5.1），流程执行三者全需 | 维持否决 |

**初版论证保留的登记（不删不藏）**：①ACT_* 表足迹与 job executor 线程池的运维语义在 §10.4 逐项列明；②历史归档是 ADR-0002 自己登记过的长期负担，本契约给出 30 天清理机制（§5.5）把表有界化；③Flowable 引入后「审批/会签」能力的**获得路径被打开**（这是用户选择的真实收益——MVP 不做人工任务但引擎能力在场，C4 RBAC 联动后增量开通，§12）。

### 2.2 与已拍板约束的关系（ADR-0016 裁定内容摘要）

| 约束 | 本批处理 |
|---|---|
| 无 MQ（ADR-0003 足迹） | **无需 MQ、无需新 ADR 打破足迹**：Flowable 内嵌 async executor 用自有 `ACT_RU_JOB` 表 + 进程内线程池轮询 DB（ADR-0002「Outbox relay 轮询 PG 足够」的同族裁定）；Flowable 是嵌入式库，非新部署单元。代价（表数/内存）在 ADR-0016 与 §10.4 显式登记 |
| 语义权威唯一在 TS（P1/P3 复刻禁令） | **重签后的核心论证（§6.1）**：用户可编辑面 = JSON 声明（`dimlu:flows`）；BPMN XML = TS 确定性翻译的编译中间表示，用户不可直接编辑；平台语义规则（引用解析/白名单/环检测/翻译）全部在 TS→node sidecar；Flowable 的 BPMN 2.0 结构校验是引擎内部基础设施（同 PostgreSQL 校验 SQL 语法的性质），不是平台校验规则的复刻。红线改写为可执行判据：**Java 侧不得出现 `flow.*` 平台 issue code 的产生逻辑；Flowable 不得接收任何非 TS 翻译产物的 BPMN 部署** |
| ADR-0002 §9（流程定义独立资产 + 部署映射） | **部分恢复**：releaseKey→deploymentId 映射（`flow_deployments` 台账）与「激活时部署」语义回到架构；但定义源是 bundle 内 JSON 声明（C2/C9 先例），BPMN 为派生物——「定义进 bundle」与「§9 部署映射」通过「源/派生」分层同时成立（§3.3/§5.2） |
| ADR-0015（轻量引擎定案） | **未接受即被取代**：状态改「被 ADR-0016 取代（初版草案未获采纳，未进入已接受状态）」，其取舍论证由本文件 §2.1 承接 |

---

## 3. 流程定义契约（契约 C2）

### 3.1 声明位置与定义形态：JSON 声明进 extensions，BPMN 为派生物

- **不新增 ApplicationSchema 顶层字段**，不动 `schemaVersion=0.1.0`。流程声明写在 `extensions["dimlu:flows"]`，载荷形如 `{ "schemaVersion": "0.1.0", "flows": [ <Flow> ] }`。
- `flow-model.v0.1.json`（draft-07，架构师签发）约束 Flow 结构——字段类型、必填、id pattern、触发器/动作白名单、`$path` 引用形状、`forEach` 嵌套约束。
- **作者面 = 图编辑器（主）+ JSON 源码视图（逃生舱），两者产出同一份 draft JSON 声明**（§3.5）：不要求用户懂 BPMN；原始 BPMN XML 编辑**不做**（§12）——它是编译产物，不是作者语言。
- 服务端 structural 校验加载唯一签发文件；语义规则与翻译走 TS 权威（§6），Java 不复刻。

### 3.2 Flow 结构（契约字段，签发）

```
flow-model.v0.1.json 顶层（extensions["dimlu:flows"] 的载荷）：
{
  "schemaVersion": "0.1.0",
  "flows": [{
    "id": "orderFollowup",                // ^[a-zA-Z][a-zA-Z0-9_.-]*$，app 内唯一（引擎 process key）
    "title": "订单跟进",
    "trigger": {                           // 恰一个触发器（MVP 无多触发器）
      "type": "manual" | "scheduled" | "data.changed" | "webhook",
      // manual:       {}（用户态 API #28）
      // scheduled:    { "intervalMinutes": 15 } 或 { "dailyAt": "09:30" } 二选一；
      //               intervalMinutes ∈ [5,1440]；dailyAt = HH:mm（服务器本地时区）
      //               → TS 翻译为 BPMN timer start event（interval → ISO 8601 R/PTnM；dailyAt → cron）
      // data.changed: { "modelId": "orders", "ops": ["create","update","delete"] }（至少一项）
      //               → 不翻译为 BPMN 事件；由平台触发器服务在业务写事务内 startProcessInstance（§5.2）
      // webhook:      { }（声明存在性进 bundle；secret/URL 绑定是运行期数据，§4.1/§8.2）
    },
    "steps": [{                            // 图结构：线性主链 + forEach 体（≤1 层嵌套）
      "id": "s1",                          // ^[a-zA-Z][a-zA-Z0-9_.-]*$，flow 内唯一
      "type": "query" | "createRow" | "updateRow" | "deleteRow" | "condition" | "forEach",
      // query:     { "transportId": "...", "input": {...} } —— 语义= #27 同款（model/sql/http 三执行器；只读）
      // createRow: { "modelId": "...", "data": { 字段: 字面量 | $path 引用 } }
      // updateRow: { "modelId": "...", "rowId": $path引用, "data": {...} }
      // deleteRow: { "modelId": "...", "rowId": $path引用 }
      // condition: { "left": $path引用, "op": "eq|ne|gt|lt|gte|lte|exists", "right": 字面量|$path引用,
      //              "onFalse": "skipRest" }  —— 条件门：onFalse 仅 skipRest（跳过剩余步骤）
      // forEach:   { "items": $path引用（须解析为数组）, "body": [ ≤10 个步骤 ] }
      //            body 内步骤类型：query|createRow|updateRow|deleteRow|condition（**禁止嵌套 forEach**，深度=1）
      //            body 内可用 $loop.item / $loop.index 路径根；items.length > 100 → 运行期失败（§4.2）
    }]
  }]
}
```

**`$path` 引用语法（本契约签发的最小引用 DSL）**：

- 形状：`{"$path": "<点分路径>"}`，根为 `$trigger`（触发载荷）、`$loop`（仅 forEach body 内）、`steps.<stepId>`；中间段只能是字段名或数字下标。
- 语义：执行期机械解析——不可解析 → run 失败并指名路径（fail-fast，不静默 null）。
- TS 静态校验边界：校验**结构前缀**（step 存在/下标是数字/`$loop` 只出现在 body 内）；深入 JSONB 数据的叶子路径运行期解析兜底（双模式既有语义差异同款登记）。
- [ ] `$path` 是唯一跨步骤数据传递机制；不引入模板插值、不引入表达式求值器。（证据：`$path`、§3.2）

### 3.3 生命周期与 bundle 边界（源/派生分层——ADR-0002 §9 的调和）

| 对象 | 进 draft/revision/release/bundle？ | 理由 |
|---|---|---|
| 流程**JSON 声明**（`dimlu:flows` 全字段）+ **`flowHashes`**（`flowId → bpmnHash`，翻译产物 sha256） | **进**，随 bundle 签名 | 定义源随发布版本冻结：pointer 切换即声明版本可审计；`flowHashes` 里的 `bpmnHash` 把部署物锁定到「发布时翻译过的那版」（内容寻址，C9 codeHash 同款纪律；口径勘误见 ADR-0022） |
| **BPMN 2.0 XML**（TS 翻译产物） | **不进 bundle JSON**（派生物，内容寻址引用） | 与 C9「代码不进 JSON」同构：BPMN 由 `bpmnHash` 引用；翻译在冻结/发布链内完成并暂存（实现批次定暂存位置），部署时与 hash 比对后交引擎 |
| 引擎部署物（`ACT_GE_BYTEARRAY` 等） | **不进 bundle**（引擎运行期状态） | 引擎自管；`flow_deployments` 台账记录 releaseKey→deploymentId（§5.2） |
| 执行历史 / 运行状态（`ACT_HI_*`/`ACT_RU_*`） | **永不进** | 引擎运行期状态；bundle 是不可变发布快照 |
| Webhook secret / 凭据 / env 值 | **永不进** | secret 是运行期数据（`flow_webhooks`），bundle 只声明 webhook 触发器的存在性（§4.1） |
| 业务数据行 | **永不进** | 沿用 C2 §6 |

- 流程演进：改流程 = 新 draft → 新 release → 新 bundle → 激活时 TS 重翻译 + 引擎重部署（新 definition version）。历史 release 的流程按**自己的 bundle 快照**——pointer 切回旧 release，旧流程恢复可触发（§5.2 激活语义）。
- [ ] 用户面只有 JSON 声明；BPMN 是 TS 翻译产物且部署前经 `bpmnHash` 比对；引擎不接收任何非翻译产物的 BPMN。（证据：`bpmnHash`、§6.1）

### 3.4 消费者确认（能力缝纪律）

流程声明有真实消费者：①触发器（引擎 timer / 平台触发器服务 / #28 / #34）；②动作 delegate（§5.3 白名单）；③编译期校验与翻译（§6）；④#29/#30 历史查询；⑤`flow_webhooks`/`flow_deployments`；⑥**图编辑器（§3.5，作者面）**。`onFalse` 仅 `skipRest` 单值枚举：运行期语义有消费者，C6 需要分支时回本文件扩签。

### 3.5 最小流程图编辑器（契约 C2b——2026-12-15 裁定 B，作者面可视化）

> 裁定 B 落地：本批交付最小图编辑器。**不破坏分面原则**：编辑器只是 JSON 声明的可视化前端——节点/连线/面板的全部编辑操作产出仍是 `dimlu:flows` JSON 声明，走同一 `flow-model.v0.1.json` 校验与 TS→BPMN 翻译链；编辑器**不产 BPMN、不内嵌翻译器副本**（前端零翻译逻辑，翻译只在服务端 node sidecar）。

**声明数据权威（双面同步语义，签发）**：声明数据的单一权威是 **draft document 的 `dimlu:flows` JSON**；图视图与 JSON 源码视图（Monaco 逃生舱，复用既有代码模式先例）是**等价编辑面**——各自全量读写同一份 draft，切换视图时全量重解析（无增量同步状态、无两份副本）。JSON 非法（校验 issues）时图视图**拒绝打开**并展示 issues（不静默重排丢失编辑）。

- [ ] 声明数据单一权威在 draft JSON；图/源码两视图等价读写、切换全量重解析；非法 JSON 图视图拒绝打开并展示 issues。（证据：§3.5、AC-OR-20）

**范围圈定（做，防蔓延）**：

| 能力 | 定案 |
|---|---|
| 流程图渲染 | 读 JSON 声明渲染：触发器起点节点（1 个）→ 步骤节点线性主链 → forEach 体展开为子流程框内节点（深度 1 可视化）；**自动布局**（自上而下分层），坐标不进声明（每次打开重排，无 layout 字段） |
| 节点增删 | 触发器（固定 1 节点，类型四选一）/ 动作（5 类+forEach）/ 条件门节点增删；节点数上限沿用 `flow.size.limit`（主链 ≤20） |
| 连线 | 仅顺序主链连线（自动维持线性序）+ forEach 体连接；**不支持自由连线**（不存在用户可画的跳转边——`flow.cycle` 检测器守住的构造边界在编辑器侧物理不存在） |
| 属性面板 | 节点字段编辑（触发器参数/动作参数/`$path` 引用输入），字段定义来自 `flow-model.v0.1.json`；保存即触发前端 AJV 即时校验 + 冻结/发布走服务端深度校验（同一签发 schema 文件，**前端首次成为校验消费者**——补签：编辑器 AJV 引用 `dimlu-core` 唯一签发文件的构建期同步副本路径，禁止复制内容，对齐 P4-DATA §2.1 澄清的「C6 需要时回签」条款） |
| 校验联动 | 图上编辑 → JSON 变更 → 即时校验（issue 就地标注在节点/面板）→ 保存进 draft |

**明确不做（编辑器侧，每条带原因）**：

| 不做 | 原因 |
|---|---|
| 自由拖拽画布布局美化/坐标持久化 | 坐标进声明=呈现数据污染签名载荷；自动布局够用。触发条件：用户反馈布局不可接受 |
| 拖拽物料/模板市场 | 与流程编辑无关，范围蔓延 |
| 协作编辑 | 无多主体模型（draft 一人一稿），C4 后续 |
| 撤销/重做 | 编辑状态可丢弃重开（draft 未保存前无损失）；深度 undo 栈无消费者，登记不做 |
| 运行实例可视化跟踪（跑流程看进度） | 需要运行态订阅面（SSE/轮询渲染），无消费者，C6 后续 |
| 编辑器内嵌翻译/BPMN 展示 | 分面原则地基：前端零翻译逻辑，BPMN 对用户不可见（§6.1） |

**技术选型（签发）**：`@xyflow/react@12.x`（MIT，SPDX 白名单内，React 生态成熟；版本锚定进 §0.2，锁定 minor 不浮动）。图标沿用 C9 锁定 `lucide-react@1.70.0`；图编辑器代码分割、仅 `/:appId/editor` shell 按需加载、**不进运行时首屏 180KB(gz) 预算**（预算独立登记 ≤250KB(gz)，§10.1）。

---

## 4. 范围圈定：触发器与动作（契约 C3）

### 4.1 触发器白名单（本批 4 类）

| 类型 | 触发机制 | 启动语义 | 幂等与去重 |
|---|---|---|---|
| `manual` | 用户态 API #28 → `RuntimeService.startProcessInstanceByKey`（同事务） | 同步启动，202 返回 | `clientRequestId`（可选）作为 process businessKey；**不强制唯一**（业务语义「手动执行」允许重复，诚实声明） |
| `scheduled` | **Flowable timer start event**（`R/PTnM` 或 cron），引擎 job executor 驱动 | 引擎原生：到期自动启动实例 | 引擎保证每到期时刻一次；**停机补跑语义由引擎 job executor 决定**（到期 job 在引擎恢复后执行一次）——不逐 slot 回放，登记为引擎原生语义 |
| `data.changed` | 平台触发器服务：`DataRowService` 写事务内启动实例（引擎与业务共享 DataSource/事务管理器 → **同事务原子**，ADR-0002 §8 核心收益兑现） | 无队列表——原子性即幂等：业务写回滚则实例启动同回滚 | `businessKey = row:<rowId>:<op>:<version>`；写事务重试不会重复启动（同一事务） |
| `webhook` | 入站端点 #34 → secret 校验 → 启动实例 | **独立入站安全域**（§8.2 全节） | secret 常量比较（时序安全）+ 限流 30/min/hook + payload ≤64KB；`X-Dimlu-Request-Id` 头（可选）作为 businessKey，**不强制唯一**——重放防护的诚实边界：secret+限流是主防护，无服务端去重账本（§8.2） |

- 时区纪律：`dailyAt` 按服务器本地时区解释（cron 表达式），`intervalMinutes` 无时区语义；中国无 DST，不引入 IANA 时区配置。
- Webhook 双角色澄清：bundle 只声明「该流程有 webhook 触发器」；**secret 与开关是运行期数据**（`flow_webhooks`，用户态 API #31–33 管理）。未绑定 secret 的 webhook 流程：#34 对其调用返回 404（不可触发）。

### 4.2 动作白名单（本批 6 类，复用既有执行器 + 引擎循环）

| 动作 | 翻译目标（BPMN/引擎） | 复用底座 | 失败语义 |
|---|---|---|---|
| `query` | 服务任务（白名单 delegate） | `DataQueryService`（#27 三执行器；注入防护/allowlist/超时/1000 行截断逐字复用） | 沿用 #27 语义映射 |
| `createRow` | 服务任务 | `DataRowService.create`（校验/版本/软删链同款，跳 HTTP 层） | 校验失败 → run 失败 |
| `updateRow` | 服务任务 | `DataRowService.update`；流程内**不做 If-Match CAS**（顺序编排无并发竞争方；版本照常递增；竞态登记为已知限制） | 同上 |
| `deleteRow` | 服务任务 | `DataRowService.delete`（软删）；重复删第二次 = 失败，不静默吞 | 同上 |
| `condition` | 排他网关（条件表达式由 delegate 求值，非引擎原生 UEL——见 §6.3） | 平台谓词求值器（白名单 7 操作符） | 求值失败（类型不可比/路径不可解析）→ run 失败指名 |
| `forEach` | **顺序多实例内嵌子流程**（`flowable:collection`） | 引擎原生循环执行 | **行数上限 100**：`items.length > 100` → run 失败指名（显式失败，不静默截断）；body 内步骤失败 → 整 run 失败（顺序多实例：第 n 项失败即终止） |

- **循环/环检测（按裁定重设计）**：
  - TS 编译期对步骤图做**真实环检测**：把主链顺序边、condition 边、forEach 体边展开为有向图，DFS 检测环——发现环即 `flow.cycle` issue 拒绝（§6.2）。声明式 JSON 下环主要由「未来扩展引入跳转边」或翻译缺陷产生——检测器是防回归的硬门禁，不是摆设。
  - 引擎侧兜底：Flowable BPMN 2.0 结构校验在部署时拒绝非良构图（引擎内部基础设施，§6.3）。
  - 嵌套深度 = 1（body 禁套 forEach）；`flow.loop.limit` issue 强制。
- **外部 HTTP 写不做**（§12）：query 的 http kind 仅 GET；外部副作用需 outbox/幂等/对账，无消费者。
- **并行网关/子流程调用/人工任务不做**（§12）：forEach 顺序多实例是本批唯一引擎高级语义；审批类场景待 C4 RBAC 联动扩签。

### 4.3 与 C2/C7 的边界（契约 C4）

| 问题 | 裁定 | 依据 |
|---|---|---|
| 流程能否写数据行？ | **能**——经 `DataRowService` 同一条校验/版本/软删链（§4.2） | 流程的本质价值；风险由编译期校验 + 白名单 delegate + 引擎历史吸收 |
| 流程能否被 API Key 触发/管理？ | **否**——#28–33 key 态 404（对齐数据 API 先例）；#34 不属于 C7 体系（独立 secret 域，§8.2） | 开放面是端点子集圈定；key 态触发流程 = 第三方间接写生产数据且绕过限流审计 |
| 流程能否触发流程（链式）？ | **否**——动作白名单无「触发流程」动作 | 图执行入口 + 级联故障域；触发条件与 §12 循环项同源 |
| `auth.mode=env` 下流程可用？ | **否**——#28–34 全部 404，且引擎触发器不激活（部署时判定 auth.mode≠jwt 则不部署 timer/不接收触发），与数据面/C7 同源纪律 | env 无真实认证主体，自动化写生产数据无审计主体 |
| `data.mode=demo` 下流程可用？ | 流程动作执行不依赖 `data.mode`（数据 API 两模式都存在；流程是服务端编排非页面 transport）；默认部署无流程声明 = 零行为变化 | 存量升级零 diff（§9） |

---

## 5. 执行引擎架构（契约 C5）

### 5.1 全链与部署形态

```
触发源                              启动路径                                执行
─────────────────────────────────  ─────────────────────────────────      ─────────────────────
DataRowService 写事务 ─────────→   同事务 startProcessInstance（原子）
Flowable timer start event ────→   引擎 job executor 自动到期启动
#28 手动触发（用户态）─────────→   同步 startProcessInstance
#34 Webhook（secret 校验后）───→   同步 startProcessInstance
                                                                            Flowable 引擎（单 JAR 内嵌）：
                                                                            BPMN 执行 → 白名单 delegate 调
                                                                            DataRowService/DataQueryService
                                                                            → ACT_RU_* 运行态 → ACT_HI_* 历史
```

- 部署形态：Flowable 为**嵌入式引擎**（单 JAR 进程内），与业务共享 DataSource 与事务管理器；**无 MQ、无独立引擎进程、无新部署单元**（ADR-0003 足迹不破，代价登记见 ADR-0016/§10.4）。
- 引擎线程模型：async executor 线程池上限显式配置（建议 4，代码常量），防流程风暴挤占 HTTP 线程池；引擎 DB 连接池与业务连接池**共用**（同 DataSource），连接预算在 §10.4 登记。
- 单实例假设（明写）：多实例水平扩容时引擎 job executor 天然多实例竞争安全（SKIP LOCKED 语义），但「数据变更触发」与历史清理需复核——触发条件：部署形态变为多实例时回本文件补签。

### 5.2 部署与激活语义（releaseKey→deploymentId，ADR-0002 §9 恢复）

- 激活（pointer 切换）：`FlowRunDeployer` 读 active bundle 的 `dimlu:flows` → 对每流程：TS 翻译产物与 `bundle.flowHashes[flowId]`（即该流程 `bpmnHash`）比对 → `RepositoryService.createDeployment().tenantId(tenantId)` 部署 → 台账落 `flow_deployments`。
- 下线：旧 release 的 flow 定义 **timer start event 的 job 取消**（旧定时流程停止触发）；旧定义**不挂起**（in-flight 实例继续按旧定义跑完——在途实例策略待拍板 §15 #A，本条为倾向值）。
- 台账：

```sql
CREATE TABLE IF NOT EXISTS flow_deployments (
  id            uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id     uuid        NOT NULL,
  app_id        uuid        NOT NULL,
  release_id    uuid        NOT NULL,           -- 对应 release.id
  flow_id       text        NOT NULL,
  deployment_id text        NOT NULL,           -- Flowable deployment id
  definition_id text        NOT NULL,           -- Flowable process definition id
  bpmn_hash     text        NOT NULL,           -- 与 bundle.flowHashes[flow_id] 一致（见 ADR-0022）
  created_at    timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT fk_flow_dep_app FOREIGN KEY (tenant_id, app_id) REFERENCES app (tenant_id, id)
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_flow_dep ON flow_deployments (tenant_id, app_id, release_id, flow_id);
CREATE INDEX IF NOT EXISTS idx_flow_dep_scope ON flow_deployments (tenant_id, app_id, created_at DESC);
```

- [ ] 引擎只接收经 `bpmnHash` 比对的 TS 翻译产物部署；部署幂等（同 release 重激活按台账去重）。（证据：`flow_deployments`、§5.2）

### 5.3 白名单 delegate（动作执行的唯一通道）

- 动作翻译为 BPMN 服务任务，`flowable:delegateExpression` 只允许引用平台预置 Spring bean：`flowQueryDelegate`/`flowCreateRowDelegate`/`flowUpdateRowDelegate`/`flowDeleteRowDelegate`/`flowConditionDelegate`（固定集合）。
- TS 翻译器只产出白名单 delegate（闭合集合，§6.1）；Java 侧不提供任何按名解析用户 bean/class 的注册路径——**任意 Java 调用在构造上不可达**。
- [ ] delegate 白名单封闭且 TS 翻译产物覆盖 100%（无手写 BPMN 注入路径）。（证据：§5.3、§6.1）

### 5.4 执行上下文与租户注入（E09 偏差显式登记）

- delegate 执行时构造 `TenantContext.set(tenantId, subject="flow:<flowId>:<processInstanceId>")`——**无 userId**（`data_rows` 无归属列，流程不触碰 `uuid NOT NULL` 归属列，不引入第四凭据形态）。
- **ACT_* 引擎表不在 `TenantLineConfig.TENANT_TABLES`**（引擎自管 schema，MyBatis-Plus 拦截器不适用）：隔离契约 = **全部引擎读写经 `FlowRunAccessService` 单点**，强制携带 `TenantContext.tenantId` 作为引擎查询条件（Flowable 原生 tenantId 字段）；绕过单点直调引擎 Service 的代码路径为 P0 评审项。这是 E17「tenant_id 第一列」纪律的**显式偏差登记**（引擎表 schema 不可改），由 AC-OR-12 与代码评审兜底。
- `data.changed` 同事务启动：引擎实例与业务行写入原子提交/回滚（E04 纪律由引擎共享事务兑现，无需 outbox）。
- [ ] 引擎访问单点化 + 全查询带 tenantId；越权/跨租户历史查询统一 404 语义。（证据：`FlowRunAccessService`、AC-OR-12）

### 5.5 执行历史、审计与保留（30 天，按裁定）

| 项 | 定案 |
|---|---|
| 历史记录 | **Flowable 原生 `ACT_HI_PROCINST`/`ACT_HI_ACTINST`/`ACT_HI_VARINST`**——不再造 `flow_runs` 第二张历史表（双源漂移禁令）；history level 配置为 `audit`（actinst 级，含步骤边界） |
| 步骤明细 | `ACT_HI_ACTINST`（每步起止/状态）+ 失败信息存流程变量 `lastError`（ACT_HI_VARINST）；#30 run 详情由历史拼装（§7） |
| 敏感内容 | delegate 不把外部 HTTP 响应全文/凭据写入流程变量——变量只存摘要（`row_count`/`truncated`/错误信息），E16 同源纪律 |
| 保留策略 | **30 天**（主理人裁定值）：实现批次优先启用 Flowable 内建 history cleanup（锚定版本 7.1.0 支持自动清理，实现注记核实配置项）；若引擎配置粒度不足则用 `@Scheduled` 日任务经 HistoryService 按结束时间清理——二选一在实现批次定案并注记，**不双跑** |
| 审计定位 | 执行审计 = 引擎历史（谁触发=businessKey/启动者变量、何时、逐步结果）；不进 `api_write_audit`（key 态语义）；手动触发启动者 userId 存流程变量 `initiator`（供 #30 回显） |
| 数据变更触发溯源 | `data.changed` 启动的实例 businessKey=`row:<rowId>:<op>:<version>`，可反查到业务行写入 |

- [ ] 无 `flow_runs` 表；历史唯一来源是引擎 `ACT_HI_*`；30 天清理生效且表有界。（证据：`ACT_HI_PROCINST`、§5.5、§10.2）

---

## 6. 编译期校验与翻译（契约 C6——分面原则的 Flowable 重论证）

### 6.1 核心论证：JSON 单一可编辑面 + TS 翻译 = 语义权威不分裂

> 初版草案认为「声明式使分面成立」在 Flowable 语境失效（Flowable 执行的是 BPMN，语义权威看似回到 Java）。重签后的论证：

| 层 | 权威 | 内容 |
|---|---|---|
| **用户可编辑面** | JSON 声明（`dimlu:flows`）——经**图编辑器（§3.5，主作者面）**或 JSON 源码视图（逃生舱）产生，两者产出同一份 draft 声明 | 用户（人与 C6 之前的全部批次）从不写 BPMN；BPMN XML 对用户不可见；编辑器前端零翻译逻辑 |
| **翻译层** | **TS 唯一权威**（`packages/runtime` flow 翻译器，node sidecar 执行） | JSON → BPMN 2.0 XML 的**确定性翻译**：触发器→timer start event、动作→白名单 delegate 服务任务、condition→排他网关、forEach→顺序多实例子流程。翻译规则（哪个 JSON 结构映射哪个 BPMN 构造）是平台语义，归 TS |
| **校验层** | **TS 唯一权威** | 平台 issue code（§6.2 全集）：引用解析、白名单、环检测、路径形状——全部 TS 产出 |
| **执行层** | Flowable 引擎（Java） | 执行 TS 翻译产物；其 BPMN 2.0 结构校验是**引擎内部基础设施**（性质同 PostgreSQL 校验 SQL 语法、MyBatis 校验 mapper XML），不是平台校验规则的复刻 |

- **红线改写为可执行判据**（P3 纪律的 Flowable 语境落法）：
  1. Java 侧不得出现任何 `flow.*` 平台 issue code 的产生逻辑（校验规则零复刻）；
  2. 引擎不得接收任何非 TS 翻译产物的 BPMN 部署（`bpmnHash` 比对 + 部署入口唯一，§5.2）；
  3. delegate 白名单封闭（§5.3）——Java 不解释任何用户可定义的行为，只执行 TS 产出的闭合集合。
- 三判据共同保证：**语义规则只有一个产地（TS），Java 只消费**。这与 C2「Java 执行已过审的 SQL 模板/HTTP 模板」完全同构。
- [ ] 三判据可机械核查（代码评审 + AC-OR-03/AC-OR-13）。（证据：§6.1）

### 6.2 编译期校验（冻结/发布时 node sidecar 执行）

- [ ] 冻结/发布时 node sidecar 对 `extensions["dimlu:flows"]` 完成校验 + 翻译 + `bpmnHash` 计算；新增 issue code 集（`{path,code,message}` 沿用 P3 §3.4，message 原样透传 TS 文案；实现于 `packages/schema`/`packages/runtime`，Java 不复刻）。（证据：P3 §5、`flow.duplicate`）
- [ ] `compile.mode=structural` 不做深度解析与翻译（P3 双模式一致）；`node` 模式下校验+翻译全量执行。已知差距：structural 模式下无效引用仍可发布 → 激活部署时（运行期）翻译/部署失败，实例不启动——登记为双模式既有语义差异。
- [ ] Java 侧无 flow 校验规则复刻（§6.1 判据 1）。（证据：代码评审 + P3 AC-14 延伸）

**issue code 集（签发）**：

| code | 检查 | 失败语义 |
|---|---|---|
| `flow.duplicate` | flow id / step id 重复 | 编译期 issue 指名 id |
| `flow.trigger.invalid` | 触发器形状：type 白名单外 / intervalMinutes 越界 / dailyAt 格式错 / data.changed 的 modelId 未声明或 ops 非法 / webhook 形状非法 | 同上 |
| `flow.step.type` | 动作 type 白名单外 | 同上 |
| `flow.model.missing` | createRow/updateRow/deleteRow 的 modelId 未在 `dimlu:dataModels` 声明 | 同上 |
| `flow.transport.missing` | query 的 transportId 未在 `dimlu:connections` 声明 | 同上 |
| `flow.path.invalid` | `$path` 结构前缀不可解析 / `$loop` 出现在 body 之外 | 同上 |
| `flow.condition.invalid` | op 白名单外 / 操作数形状非法 / onFalse 非 `skipRest` | 同上 |
| `flow.loop.limit` | forEach 嵌套深度 >1 或 body 步骤 >10 | 同上 |
| `flow.cycle` | 步骤图（主链顺序边+condition 边+forEach 体边）DFS 检出环 | 同上 |
| `flow.size.limit` | flows >20 或主链步骤 >20 | 同上 |
| `flow.translate` | 翻译器内部不变量失败（JSON 已过 schema 校验但翻译产物结构非法——防御性，正常不应出现） | 编译期失败，发布阻断，按缺陷处理 |

- [ ] `flow-model.v0.1.json` 服务端 structural 校验（唯一签发文件加载）+ TS 深度校验双端，golden 对拍防漂移（含「同一 JSON 两次翻译 BPMN 哈希一致」的确定性测试锚点）。（证据：`flow-model.v0.1.json`、`bpmnHash`）

### 6.3 引擎侧结构校验的边界澄清

- Flowable 部署时的 BPMN 2.0 XSD 校验/引用完整性校验（如 delegate bean 缺失）是**引擎基础设施行为**：失败表现为部署异常（500 语义、激活失败），**不产生平台 issue**——平台语义校验在发布门禁（TS）已闭环，引擎校验只是防翻译缺陷的最后兜底（`flow.translate` 的运行期镜像）。
- condition/forEach 的业务谓词**不用** Flowable 原生表达式引擎（UEL）：谓词求值走平台 `flowConditionDelegate`（白名单 7 操作符，§4.2）——理由：原生 UEL 是服务端任意表达式执行面（沙箱/资源限额问题），引入即破「无用户代码」前提。BPMN 内的 conditionExpression 只作网关路由标记，求值全部在 delegate。

---

## 7. REST API 契约（v1，唯一签发人：架构师）

### 7.1 通用约定

- 端点编号延续（P1 #1–11、P2 #12–15、JWT #16–18、C7 #19–21、C2 #22–27）→ 本批 **#28–34**，共 7 条。统一信封、分页沿用 `{items,total,page,limit,hasMore}`、`limit≤100`。
- 认证分三面：#28–33 仅 `auth.mode=jwt` 用户态（key 态 404）；#34 是 Webhook 入站面（secret 认证，独立于 C7/TenantContext 用户态，但归属解析仍走 tenant/app）；env 模式下 #28–34 全部 404。
- 归属：#28–33/34 URL 含 `{appId}`，租户注入 + app 存在性校验沿用 P1 #2（越权统一 404）。
- **错误码：零新增**（复用 `VALIDATION_FAILED`/`NOT_FOUND`/`RATE_LIMITED`/`INTERNAL_ERROR`；`RATE_LIMITED` 的 `data.scope` 枚举扩值 `"flow-manual"`、`"flow-webhook"`，属枚举扩展非新码）。

### 7.2 端点清单

| # | Method / Path | 认证 | 请求 | 成功 | 错误码 |
|---|---|---|---|---|---|
| 28 | `POST /api/v1/apps/{appId}/flows/{flowId}/run` | 用户态 | body 可选 `{clientRequestId?: uuid}` | **202** `{runId=processInstanceId, flowId, status}` | 404（flow 不在 active release/越权）、422（trigger.type≠manual / 引擎不可用）、429（10/min/user）、500 |
| 29 | `GET /api/v1/apps/{appId}/flow-runs` | 用户态 | query `page`、`limit`(≤100)、`flowId`、`status` | 200 分页 `{items:[{processInstanceId,flowId,triggerType,businessKey,startTime,endTime,duration,state}],...}`（引擎历史投影） | 400/404 |
| 30 | `GET /api/v1/apps/{appId}/flow-runs/{processInstanceId}` | 用户态 | — | 200 `{processInstanceId,flowId,triggerType,businessKey,state,startTime,endTime,steps:[{activityId,name,type,startTime,endTime,status}],lastError,initiator}` | 404（含跨租户） |
| 31 | `GET /api/v1/apps/{appId}/flow-webhooks` | 用户态 | query `page`、`limit` | 200 分页 `{items:[{id,flowId,name,enabled,createdAt,lastRotatedAt}],...}`（**无 secret**） | 400/404 |
| 32 | `POST /api/v1/apps/{appId}/flow-webhooks` | 用户态 | `{flowId, name}`（flowId 须指向 active release 中 trigger.type=webhook 的流程） | 201 `{id, secret}`（**明文 secret 仅此一次返回**，sha256 入库） | 422（flow 不存在/非 webhook 触发）、404 |
| 33 | `POST /api/v1/apps/{appId}/flow-webhooks/{hookId}/rotate`；`DELETE /api/v1/apps/{appId}/flow-webhooks/{hookId}` | 用户态 | — | 200 `{secret}`（轮换）/ 200 `{id}`（删除） | 404 |
| 34 | `POST /api/v1/hooks/{appId}/{hookId}` | **Webhook secret**（Header `X-Hook-Secret`） | 任意 JSON object body（≤64KB、depth ≤5） | **202** `{processInstanceId}`（envelope code 0；异步执行不等待） | 404（hook 不存在/未绑定 secret/流程未激活/env 模式）、401（secret 不符——时序安全比较）、429（30/min/hook）、422（payload 超 64KB / depth 超限 / 非 JSON）、500 |

**语义细则**：

- #28/#34 同语义：同步启动（202），执行异步（引擎线程池）；`triggerType` 以 bundle 声明为准。
- #29 `triggerType` 从 businessKey 前缀推导（`row:` 前缀=data.changed；webhook/manual 记录在启动变量中）；`businessKey` 直通引擎。
- #34 的 `X-Dimlu-Request-Id` 头（可选）作为 businessKey；**不强制唯一**——重放防护主防线是 secret+限流（诚实边界，§8.2）。
- #32/#33 secret 治理逐字复用 C7 API Key 先例（ADR-0010）：sha256 单向、明文一次性、轮换即时生效、删除软删（`deleted_at`）。
- [ ] openapi.yaml 增补 #28–34（user-state / webhook-ingress 双标注、key 态 404 语义注记），spec_check 锚点同步。（证据：`docs/api/openapi.yaml`、`flow-runs`、`flow-webhooks`）

---

## 8. 边界与安全

### 8.1 与 C7 开放面 / C2 数据面（契约 C7 汇总）

- #28–33 不纳入开放面（key 态 404）；C7 14 端点、限流键、`api_write_audit` 零改动。
- #34 是**新增独立入站面**，不属于 C7 凭据体系（不消费 `X-Api-Key`），但复用 C7 限流组件（key 维度 = hookId）与错误码表；`api_write_audit` **不覆盖** #34（webhook 触发是匿名外部事件，审计= 引擎历史 businessKey）。
- 流程写数据行经 `DataRowService` 同一校验链；流程引用的外部连接凭据 = C2 `credential_env` 同款治理（env 引用、不入 bundle、不入历史变量/日志）。

### 8.2 Webhook 入站安全域（按裁定新增，全节签发）

| 项 | 定案 |
|---|---|
| 认证 | `X-Hook-Secret` 常量时间比较（`MessageDigest.isEqual` 同款）；secret= 32 字节随机、URL 不含 secret（hookId 为 uuid，secret 只在 header） |
| 限流 | 30/min/hook（代码常量，Redis 固定窗口，复用 C7 限流组件）；超限 429 + 告警日志 |
| 载荷 | Content-Type 必须 application/json；body ≤64KB、JSON depth ≤5、必须是 object——超限 422 不解析不执行 |
| 触发前提 | hookId 绑定的 flowId 必须在当前 active release 且 trigger.type=webhook 且已绑定 secret 且 enabled；任一不满足 → 404（不泄漏存在性差异） |
| 幂等 | 可选 `X-Dimlu-Request-Id` → businessKey，不强制唯一；**重放防护诚实边界**：MVP 主防线= secret+限流，无服务端去重账本。触发条件：外部系统要求恰好一次语义时回本文件补签去重表 |
| 内容注入 | body 作为流程变量 `triggerBody`（JSON 变量），`$trigger.body....` 可引用；body 内容**不做语义校验**（外部数据），运行期路径不可解析 → run 失败（fail-fast） |
| 模式门 | `auth.mode≠jwt` → #34 全量 404；引擎 timer/触发器不激活 |
| 攻击面登记 | ①secret 爆破 → 限流+时序安全比较；②64KB×高并发打满引擎 → 限流+async executor 线程池上限（§5.1）+ app 级未完成实例配额（500，§10.4）；③secret 泄漏 → rotate 端点即时轮换；④SSRF 无关（#34 是入站非出站；出站仍走 C2 allowlist） |

- [ ] `flow_webhooks` 纳入 TENANT_TABLES、secret 只存 sha256、明文只出现一次、日志不含 secret。（证据：`flow_webhooks` DDL、E16/E07）

```sql
CREATE TABLE IF NOT EXISTS flow_webhooks (
  id              uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id       uuid        NOT NULL,
  app_id          uuid        NOT NULL,
  flow_id         text        NOT NULL,        -- 须存在于 active release 且 trigger.type=webhook
  name            text        NOT NULL,
  secret_hash     text        NOT NULL,        -- sha256 hex（C7 凭据先例）
  enabled         boolean     NOT NULL DEFAULT true,
  created_by      uuid        NOT NULL,
  created_at      timestamptz NOT NULL DEFAULT now(),
  updated_at      timestamptz NOT NULL DEFAULT now(),
  last_rotated_at timestamptz NULL,
  deleted_at      timestamptz NULL,
  CONSTRAINT fk_flow_hook_app FOREIGN KEY (tenant_id, app_id) REFERENCES app (tenant_id, id)
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_flow_hook_id ON flow_webhooks (tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_flow_hook_scope ON flow_webhooks (tenant_id, app_id, flow_id) WHERE deleted_at IS NULL;
```

### 8.3 门禁映射

| 规则 | 落地位置 | 门禁 |
|---|---|---|
| 越权（IDOR） | 拦截器 + appId 归属校验 + 引擎访问单点 | E09（ACT_* 偏差见 §5.4）/ 代码评审 |
| 多写同事务 | data.changed 同事务启动 | E04 |
| 参数/载荷校验 | Controller 入口 + webhook 载荷上限 | E01 |
| SQL 注入/SSRF | 沿用 C2 执行器（无新增出站面） | E02 |
| 外部调用超时 | 沿用 C2 预算 + run 级预算 | E11 |
| 密钥/secret 泄露 | secret_hash 单向 + 日志脱敏 | E07/E16 |
| 新错误码 | 零新增（scope 枚举扩值知会） | E15（零 diff 知会） |
| 新增依赖许可 | Flowable starter + 传递依赖树 | 许可证门禁（实现批次复核） |
| 索引 tenant 打头 | `flow_webhooks`/`flow_deployments` DDL | E17 |
| 配置纪律 | 引擎参数代码常量（线程池/限流/配额）；Flowable 引擎配置项白名单（禁止 UEL 等危险开关开启） | E18 / 代码评审 |
| 复刻校验规则 | §6.1 三判据 | 代码评审 / P3 AC-14 |
| 单文件 ≤300 行 | 新增 flow 包文件（含编辑器模块） | G03 |
| 图标纪律 | 图编辑器图标仅 `lucide-react` | G01/G08 |
| 前端首屏预算 | 图编辑器代码分割，不进运行时首屏 | 既有性能预算（§10.1） |

---

## 9. 迁移与兼容

- [ ] 存量部署升级零行为变化：无 `dimlu:flows` 声明 → 引擎零部署、timer 零激活、#28–34 对不存在资源 404；前端 diff 为空。（证据：`dimlu:flows`、git diff --stat 前端路径）
- [ ] 引擎表由 Flowable 自动建表（`database-schema-update` 配置实现批次定案，Expand 前置 DDL 检查纳入真库冒烟）；既有业务表零 DDL 变更。（证据：ACT_ 建表）
- 回滚：移除 starter 装配 + 引擎表留存（不清不删，回滚不丢历史）+ webhook 端点 404；登记为实现批次回滚预案。
- `flow-model.v0.1.json` 变更向后兼容（只加可选字段）；破坏性变更单独发布 + 新主版本 + 新 ADR。（证据：§3.1）

## 10. 非功能

### 10.1 SLO / 预算（数字）

| 属性 | 目标 | 约束来源 |
|---|---|---|
| 手动/Webhook 启动延迟 | #28/#34 p95 < 500ms（同事务启动含引擎写入） | 本契约 |
| scheduled 触发精度 | 引擎 job executor 到期启动（分钟级） | 引擎原生 |
| run 端到端 | ≤60s（run 级预算硬上限，超时按引擎 async executor 超时失败）；单步内部沿用 C2（外部 3s/查询 5s） | §10.4 |
| 手动触发限流 | 10/min/user；Webhook 30/min/hook | §7.2 |
| 前端 JS | 零改动 | §8/§9 |
| 编译期 | flow 校验+翻译并入发布链，单 app 全量 p95 < 5s（含 BPMN 生成） | P3 预算同源 |
| 历史查询 | #29/#30 p95 < 500ms（引擎历史表查询，tenantId 过滤走 ACT_ 索引） | 本契约 |
| 图编辑器加载 | 代码分割、仅编辑器 shell 按需加载；图编辑器包 ≤250KB(gz)（独立预算，不占运行时首屏 180KB(gz)）；工作台渲染链零感知 | §3.5 |

### 10.2 容量估算

MVP 假设：单 app ≤20 flows、scheduled 最密 5min（288 run/day/flow）→ 上界 5,760 run/day/app；ACT_HI_* 每 run 约数 KB（audit 级）→ 30 天最坏 ~1.5GB/app。现实（10 flows × 15min）≈ 1,920 run/day。webhook 流量按限流上界 30/min/hook 计。**超过此量级 → 回本文件重估（历史分区/async history 模式触发条件）**。

### 10.3 RPO / RTO

- 引擎表（`ACT_*`）与 `flow_webhooks`/`flow_deployments` 纳入既有全库备份（无新增备份对象类型）；RPO 沿用 5min（业务方已确认）。
- 丢失影响：运行中实例随库恢复续跑（引擎 job 持久化）；webhook secret 丢失 → 重建（#32）；部署台账丢失 → 重激活重建。恢复路径无新增步骤（随库恢复）。

### 10.4 资源与运维代价登记（Flowable 路线，如实不藏）

| 项 | 代价 | 缓解 |
|---|---|---|
| DB 表数 | +17 张 ACT_*（引擎自建自管） | 引擎生命周期自管；备份随全库 |
| JVM 内存 | 引擎 + async executor + 连接占用，估 +150–300MB heap | 线程池上限（4）显式配置；部署文档登记 heap 建议值 |
| DB 连接 | 引擎与业务共用连接池，高峰抢占 | 连接池上限上调并登记；流程风暴由 app 级配额（§8.2）与限流封顶 |
| 历史表增长 | ACT_HI_* 随 run 线性增长 | 30 天自动清理（§5.5）+ §10.2 容量锚 |
| 升级耦合 | Flowable 版本升级是持久化格式升级（引擎表 schema） | 版本锚定 7.1.0；升级= 新 ADR（引擎表迁移属不可逆操作纪律） |
| 故障降级 | 引擎线程池饱和 → 手动/Webhook 启动延迟上升 | 配额+限流封顶；页面渲染链路不经过引擎（bundle 纯渲染），核心链路零耦合 |

---

## 11. 能力缝三角

| 能力 | 定义 | 实现 | 消费者 | 默认值 | 失败语义 |
|---|---|---|---|---|---|
| JSON 流程声明→BPMN | §3 + §6.1 翻译契约 | TS 翻译器（node sidecar） | 部署器（§5.2）/ 引擎 | 无声明=零部署 | 编译期 issue；structural 模式激活时失败 |
| 触发器（4 类） | §4.1 白名单 | 引擎 timer / 同事务启动 / #28 / #34 | 引擎实例 | 无 | 同事务原子；timer 引擎原生；webhook secret 域 |
| 白名单 delegate | §5.3 闭合集合 | 5 个平台 bean | BPMN 服务任务 | — | 任意 Java 调用构造上不可达 |
| 部署与激活 | §5.2 releaseKey→deploymentId | `FlowRunDeployer` + 台账 | 激活链路 | 旧 timer 取消/在途跑完（待拍板 #A） | bpmnHash 不符拒绝部署 |
| 执行历史 | §5.5 引擎原生 | ACT_HI_* + 30 天清理 | #29/#30 | 30 天保留 | 单点租户注入；越权 404 |
| Webhook 安全域 | §8.2 全节 | `flow_webhooks` + #31–34 | 外部系统 | 30/min、64KB | 404/401/429/422 分层 |
| 人工任务/审批 | **无定义、无实现、无消费者** | — | — | — | **本批不建**（C4 联动，ADR-0016 触发条件） |
| 原始 BPMN 编辑 | **无定义、无实现、无消费者** | — | — | — | **本批不建**（§12：作者面只有 JSON） |
| 并行网关/子流程调用 | **无定义、无实现、无消费者** | — | — | — | **本批不建**（§12 触发条件） |

## 12. 明确不做（每条带原因）

| 不做 | 原因 |
|---|---|
| 人工任务/审批/会签 | Flowable 能力在场但 MVP 无消费者；需 C4 RBAC（角色/多主体）先行。触发条件：审批场景落地 → 新 ADR 扩签（引擎引入的获得路径已打开） |
| 原始 BPMN XML 编辑 | BPMN 是 TS 翻译产物不是作者语言；开放直接编辑 = 用户面出现第二定义源，语义权威分裂（§6.1 论证的根基）。永久不做，除非重开架构评审 |
| 自定义 JS/代码步骤（脚本任务） | 服务端执行用户代码=沙箱/资源限额全新安全域；`flowConditionDelegate` 白名单谓词已覆盖条件表达（§6.3 不用 UEL 的同源理由）。永久不做 |
| 并行网关/包容网关/子流程调用/事件子流程 | 引擎高级语义 MVP 无消费者；forEach 顺序多实例是本批唯一引擎级构造。触发条件：并行汇总/复用流程段需求 |
| 流程间触发/链式流程 | 级联故障域 + 图执行入口；触发条件同上 |
| 外部 HTTP 写动作 | 外部副作用需 outbox/幂等/对账（C2 §11 同款否决）；query 的 http 仅 GET。触发条件：真实外部写集成 |
| SSE/WebSocket 执行推送 | #29/#30 轮询够用；推送面无消费者 |
| Flowable 原生 UEL 表达式 | 服务端任意表达式执行面（沙箱问题）；平台谓词走 delegate（§6.3） |
| 多实例部署仲裁 | 单实例假设成立；多实例时回签（§5.1 触发条件） |
| 引擎配置 env 化 | 代码常量 + 配置白名单纪律（P3/C7 同款） |

## 13. 验收标准（EARS，每条带证据）

- [ ] **AC-OR-01**（ubiquitous）系统应保证 `extensions["dimlu:flows"]` 通过 `flow-model.v0.1.json` 双端校验，`schemaVersion` 仍为 `0.1.0`、存量 draft/release/bundle 逐字节可读。（证据：`flow-model.v0.1.json`、`dimlu:flows`）
- [ ] **AC-OR-02**（event）当 node 模式冻结含流程声明的 schema 时，系统应完成校验+确定性翻译+`bpmnHash` 计算，且同一声明两次翻译的 BPMN 哈希一致；structural 模式不翻译（双模式既有差距登记）。（证据：`bpmnHash`、§6.2）
- [ ] **AC-OR-03**（unwanted）若流程声明含白名单外的触发器/动作/引用缺失/`$path` 前缀非法/嵌套超限，则 node 模式应返回编译期 issue（`flow.*` 码，message 与 TS 逐字一致）；Java 侧无任何 `flow.*` issue 产生逻辑。（证据：§6.2、§6.1 判据 1）
- [ ] **AC-OR-04**（event）当步骤图（顺序边+condition 边+forEach 体边）存在环时，系统应返回 `flow.cycle` 拒绝发布。（证据：`flow.cycle`、§4.2）
- [ ] **AC-OR-05**（ubiquitous）系统应保证 bundle 含 JSON 声明与 `bpmnHash` 但不含 BPMN XML、凭据、业务数据行；引擎只接收经 hash 比对的翻译产物部署。（证据：§3.3、§5.2）
- [ ] **AC-OR-06**（event）当 pointer 切换时，系统应部署新 release 流程并落 `flow_deployments` 台账、取消旧 release timer job、旧定义不挂起（在途实例按待拍板 #A 裁定值处理）；同 release 重激活幂等。（证据：`flow_deployments`、§5.2）
- [ ] **AC-OR-07**（event）当 `DataRowService` 写入命中 `data.changed` 流程时，系统应在同一业务事务内启动实例（businessKey=`row:<rowId>:<op>:<version>`），业务回滚则实例同回滚。（证据：§4.1、E04）
- [ ] **AC-OR-08**（event）当 scheduled 流程到期时，引擎 job executor 应自动启动实例；停机跨多个到期时刻恢复后按引擎原生语义补执行，不逐 slot 回放。（证据：timer start event、§4.1）
- [ ] **AC-OR-09**（event）当用户态调用 #28 触发 manual 流程时，系统应同步启动实例并返回 202；`trigger.type≠manual` 422；超 10/min/user 429。（证据：§7.2）
- [ ] **AC-OR-10**（event）当 #34 收到 secret 正确的 webhook 调用时，系统应校验 secret（时序安全比较）→ 限流（30/min/hook）→ 载荷上限（64KB/depth 5/JSON object）→ 启动实例返回 202；secret 不符 401；任一前置不满足 404 且不泄漏存在性差异。（证据：§8.2）
- [ ] **AC-OR-11**（ubiquitous）系统应保证 `flow_webhooks` 纳入 TENANT_TABLES、secret 只存 sha256、明文仅创建/轮换时返回一次、日志与历史变量不含 secret 与外部响应全文。（证据：`flow_webhooks`、E07/E16）
- [ ] **AC-OR-12**（unwanted）若任意代码路径绕过 `FlowRunAccessService` 直调引擎 Service 或查询不带 tenantId，则应视为 P0 缺陷；跨租户流程/历史访问统一 404 且逐字节无泄漏。（证据：§5.4、AC 前置代码评审）
- [ ] **AC-OR-13**（unwanted）若 BPMN 中出现白名单外 delegate 或 UEL 条件表达式，则 TS 翻译器不应产出该构造（闭合集合）且部署入口拒绝非翻译产物；`flow.translate` 失败阻断发布。（证据：§5.3、§6.1 判据 2/3）
- [ ] **AC-OR-14**（event）当 `forEach` 步骤的 items 解析为数组长度 >100 时，系统应使 run 失败并指名步骤，不静默截断；body 内失败使整 run 失败。（证据：§4.2）
- [ ] **AC-OR-15**（ubiquitous）系统应保证 `ACT_HI_*` 历史按 30 天保留自动清理（引擎内建或日任务二选一，不双跑），history level=audit；#29/#30 供用户态按租户查询逐步明细。（证据：§5.5、§7.2）
- [ ] **AC-OR-16**（unwanted）若 `X-Api-Key` 调用 #28–33 或 `auth.mode=env` 下调用 #28–34，则系统应返回 404；env 模式引擎触发器不激活。（证据：§4.3、§7.1）
- [ ] **AC-OR-17**（ubiquitous）系统应保证存量部署升级零行为变化（无流程声明时引擎零部署零触发、前端 diff 为空），且既有业务表零 DDL 变更。（证据：§9）
- [ ] **AC-OR-18**（ubiquitous）`docs/api/openapi.yaml` 应增补 #28–34（user-state/webhook-ingress 标注），spec_check 锚点通过；Flowable 传递依赖许可证树复核（GPL 家族禁入）作为实现批次门禁前置。（证据：`docs/api/openapi.yaml`、许可证门禁）
- [ ] **AC-OR-19**（event）当用户在图编辑器完成节点增删/连线/属性编辑时，系统应产出受 `flow-model.v0.1.json` 校验的合法 `dimlu:flows` JSON 并写入 draft；节点/主链数超限由编辑器就地拦截（与 `flow.size.limit` 同源）。（证据：§3.5、`flow-model.v0.1.json`）
- [ ] **AC-OR-20**（ubiquitous）系统应保证声明数据单一权威在 draft JSON：图视图与源码视图等价读写、切换全量重解析；JSON 含校验 issues 时图视图拒绝打开并展示 issues，不静默重排。（证据：§3.5、AC-OR-20）
- [ ] **AC-OR-21**（unwanted）若图编辑器前端出现 BPMN 生成/翻译逻辑或对 BPMN 的 fetch，则应视为 P0 缺陷（前端零翻译纪律）；编辑器产物只能经既有服务端翻译链（node sidecar）到 BPMN。（证据：§3.5、§6.1 判据 2 延伸）
- [ ] **AC-OR-22**（ubiquitous）系统应保证 `@xyflow/react@12.x`（MIT）锁定版本进 §0.2 锚定表、图标仅 `lucide-react`、图编辑器代码分割且 ≤250KB(gz) 独立预算、工作台渲染链零改动。（证据：§0.2、§3.5、§10.1）

## 14. 术语三行制

```
[术语] Flowable 嵌入式引擎
[人话] 把一台成熟的流程发动机装进我们现有的服务里，不单独再起一个服务
[决定] flowable-spring-boot-starter 7.1.0 内嵌单 JAR，与业务同库同事务
[代价] 中：+17 张引擎表、JVM 内存 +150–300MB、版本升级耦合引擎表格式；换来审批/定时/重试等引擎级能力在场

[术语] 单一声明权威（图编辑器 + JSON 源码双视图）
[人话] 流程画布和 JSON 文本只是同一份声明的两张脸，改哪张脸改的都是同一份数据
[决定] draft JSON 是唯一权威；图视图为主作者面、源码视图为逃生舱；切换全量重解析；编辑器不产 BPMN
[代价] 低：无增量同步状态可漂移；换来编译期校验与 TS→BPMN 翻译链原封不动

[术语] 分面原则（Flowable 语境重论证）
[人话] 规则谁说了算（TS 校验+翻译）和谁干活（Flowable 执行）分开，两边不抄对方的活
[决定] 三判据：Java 无 flow.* issue 逻辑 / 引擎只收翻译产物 / delegate 白名单封闭
[代价] 低：多一层翻译；换来 P3 零复刻红线在引擎语境下可机械核查

[术语] 同事务触发（data.changed）
[人话] 业务数据一写入，流程在同一个数据库事务里就被点着了——要么都成要么都不成
[决定] 触发器服务在业务写事务内 startProcessInstance（引擎共享 DataSource）
[代价] 低：无需队列表；换来不丢触发、不重触发

[术语] Webhook 入站安全域
[人话] 给外部系统开一扇带钥匙的小门：凭密钥敲门，限速进门，超重拒收
[决定] secret sha256 单向 + 时序安全比较 + 30/min/hook + 64KB 上限；独立于 C7 凭据体系
[代价] 中：新增一个无会话入站面要长期盯防；换来外部系统事件推入能力

[术语] forEach 顺序循环
[人话] 对一批数据（最多 100 条）逐条执行同一组动作，做完一条再下一条
[决定] 引擎顺序多实例实现；超 100 条整 run 失败指名（不静默截断）；禁嵌套
[代价] 中：只有顺序没有并行；换来批量重算类自动化可用

[术语] 引擎历史即审计
[人话] 每次流程执行 Flowable 自动留全程记录：谁触发、每步何时开始结束、错在哪
[决定] ACT_HI_* audit 级 + 30 天清理；不另造 flow_runs 第二张历史表
[代价] 低：历史在引擎表里，查询经单点注入租户；换来无双源漂移
```

### 14.1 技术决定的「人话 + 代价」表（给用户看的风险地图）

| 决定 | 我选了什么 | 一句话人话 | 改的代价 |
|---|---|---|---|
| 引擎形态 | Flowable 7 内嵌（裁定值） | 装一台成熟流程发动机进现有服务，审批/定时/重试能力一步到位 | 中：+17 张表+内存增量；嫌重时回轻量方案是重写级（ADR 已登记） |
| 定义形态 | JSON 声明→编译器生成 BPMN；图编辑器是声明的主作者面 | 画布上拖节点连线，底下自动生成简单清单，BPMN 机器翻译 | 低：以后做更强编辑器，改的还是这份 JSON |
| 触发器 | 数据变更/定时/手动/Webhook 四类 | 数据一变、到点、手点、外部系统敲门，都能启动流程 | 低：扩新触发器是扩白名单 |
| 循环 | forEach 顺序循环，上限 100 条 | 逐条处理一批数据，超限直接报错不偷偷截断 | 中：要并行要更大批量需扩契约（新 ADR） |
| Webhook | 密钥+限速+体积上限的独立小门 | 外部系统拿钥匙敲门触发流程 | 中：多一扇对外的门，安全面长期维护 |
| 历史 | Flowable 原生历史+30 天清理 | 引擎自动记全程，30 天前清掉 | 低：要更久是改配置+重估容量 |
| 表达式 | 平台白名单谓词，不用引擎自带表达式 | 条件判断只有 7 种固定写法，不能写任意代码 | 低：要更强表达力需扩白名单（编译期校验兜住） |

---

## 15. 待拍板事项 §X（Flowable 路线重梳理；每项带倾向，标出建议用户过目的骨架项）

> 初版 §15 四项已裁定（#1 Flowable / #2 含 Webhook / #3 30 天 / #4 含 forEach），不再重复。以下为 Flowable 路线**新产生**的待拍板项：

| # | 事项 | 选项 | 倾向 | 建议过目层级 | 主理人裁定（2026-12-15） |
|---|---|---|---|---|---|
| A | **发布切换时在途实例策略** | A. 旧版流程跑完 + 旧 timer 取消（本 Spec 倾向） B. 立即终止全部在途实例 C. 双版本并行收流（新旧 timer 都留） | **A**：在途业务不丢；旧定时不再触发；B 会撕断正在执行的业务动作 | **用户过目**（骨架项：发布切版本时正在跑的流程算谁的） | **A 签**（旧版跑完 + 旧 timer 取消） |
| B | **BPMN 编辑器形态与作者面** | A. 本批只交 JSON 声明（schema 手编，C6 出流程 UI）（本 Spec 原倾向） B. 本批同步出最小流程图编辑器 | 原 **A**；裁定值 **B**（用户明确要可视化）——按 §3.5 补签最小图编辑器契约 | **用户过目**（骨架项：流程谁来写、怎么写） | **B 签**（本批出最小图编辑器，§3.5） |
| C | **Webhook 安全档位** | A. secret+限流+载荷上限（本 Spec 倾向） B. A + HMAC 请求签名（防篡改/重放更强，外部系统需配合） C. A + IP allowlist（内网交付适用） | **A**：MVP 主防线够；B/C 是外部系统集成成熟度的函数 | **用户过目**（安全面：外部调用方的配合能力与部署环境决定） | **A 签**（secret+限流+上限；B/C 登记为后续放开项，触发条件=外部系统对接成熟度需求） |
| D | Flowable 版本锚定 | A. 7.1.0（Jakarta/Boot3.5 兼容，已核实，本 Spec 倾向） B. 6.8.x（javax 系，与现栈不兼容） | **A**：唯一可行项 | 架构师可定知会（兼容性硬约束，非取舍） | **A 签**（7.1.0） |
| E | MQ 引入与否 | A. 不引入（Flowable 内嵌 async executor + ACT_RU_JOB，本 Spec） B. 引入 MQ 解耦 | **A**：引擎自带 DB 轮询执行器；B 无消费者且破 ADR-0003 足迹 | 架构师可定知会（技术裁定，ADR-0016 已显式记录） | **A 签**（不引入 MQ） |
| F | forEach 上限与超限语义 | A. 上限 100、超限 run 失败指名（本 Spec） B. 上限可配 + 截断标记 | **A**：显式失败纪律（不静默截断） | 架构师可定知会 | **A 签**（上限 100、超限失败） |
| G | 历史清理机制 | A. Flowable 内建 history cleanup 优先、不足则日任务补（本 Spec，二选一不双跑） B. 全自研日任务 | **A**：用引擎原生，少一个自研件 | 架构师可定知会（实现批次按锚定版本核实后定） | **A 签**（内建优先） |
| H | 引擎资源参数 | A. async executor 线程池 4、app 级未完成实例配额 500、全代码常量（本 Spec） B. env 可调 | **A**：代码常量纪律 | 架构师可定知会 | **A 签**（代码常量） |

**待拍板清零（2026-12-15）**：A/B/C 三项用户过目项已裁定（A 按倾向、B 推翻倾向取图编辑器、C 按倾向），D–H 架构师可定项随裁定知会。**§15 无未决项**；**主理人 2026-12-15 最终签字：B 图编辑器设计与 D–H 五项全按签发确认，契约锁定**——ADR-0016 同步转「已接受」。

## 16. 变更记录

| 日期 | 变更 | 签发 | 性质 |
|---|---|---|---|
| 2026-12-15 | 初版契约草案签发（轻量声明式引擎倾向，方案 A；待拍板 4+4 项 + ADR-0015 提议） | 高见远 | 契约草案（未采纳） |
| 2026-12-15 | **契约重签**：主理人裁定轻量方案未获采纳——#1 引擎形态=Flowable BPMN、#2 触发器含 Webhook、#3 历史保留 30 天、#4 动作含 forEach。本文件按裁定值**全文重签**：Flowable 7.1.0 嵌入式引擎架构（§2/§5）、分面原则 Flowable 语境重论证与三判据（§6.1）、JSON 单一可编辑面+bpmnHash 派生分层（§3.3）、Webhook 入站安全域（§8.2）、forEach+真实环检测（§4.2/§6.2）、执行历史改引擎原生 30 天（§5.5）、端点扩至 #28–34、AC 扩至 18 条、待拍板重梳理（新 A/B/C 用户过目 + D–H 架构师可定）；配套 ADR-0015 状态改「被取代」、新 ADR-0016 提议 | 高见远 | 契约重签（待裁定） |
| 2026-12-15 | **§15 三项拍板落地 + B 补签**：A=旧版跑完+旧 timer 取消（按倾向）、C=secret+限流+载荷上限（按倾向，HMAC/IP allowlist 登记为后续放开项）、**B=本批出最小流程图编辑器（推翻倾向，用户明确要）**。补签 §3.5 最小图编辑器契约：范围圈定（渲染/节点增删/连线/属性面板/校验联动）、声明数据单一权威在 draft JSON（图+源码双视图等价读写、切换全量重解析、非法 JSON 拒开图视图）、技术选型 `@xyflow/react@12.x`（MIT，§0.2 锚定）、编辑器前端零翻译纪律（AC-OR-21）、独立预算 ≤250KB(gz)；AC 增补 4 条（AC-OR-19..22，总 22 条）；§15 待拍板清零（D–H 随裁定知会）；§0.2/§10.1/§8.3/§14 同步 | 高见远 | 裁定落地 + 契约补签 |
| 2026-12-15 | **契约锁定**：主理人最终签字——B 图编辑器设计 + D–H 五项可定全按签发确认，§15 八项全落定；头部状态改「已锁定」，ADR-0016 状态由「提议」转「已接受（主理人 2026-12-15 签字）」。范围变更（如纳入人工任务/并行网关/HMAC 档位）须回本文件重签新 ADR，不得直接改契约字段 | 主理人 2026-12-15 签字 | 契约锁定 |

## 17. 实现注记（贝洛奇，2026-12-15）

> 本节为实现批次注记，契约字段零改动（§头部纪律）。全部注记与实现同批落盘，供 QA/架构师复核。

### N-1 依赖 artifact 细化：`flowable-spring-boot-starter-process`（7.1.0）

§0.2 契约名「flowable-spring-boot-starter」。实现取同族 process-only starter：全量 starter 自动装配 CMMN/DMN/App/IDM/EventRegistry/Form 等引擎（+40 张表 +beans），与 §10.4 登记足迹矛盾。application.yml 显式 `spring.autoconfigure.exclude` 排除上述引擎自动装配（生产面与测试面同规则）；版本锚定与许可证（Apache-2.0）不变。实现注记知会主理人/架构师，如需回到全量 starter 走发版。

### N-2 BPMN 暂存策略：确定性重译 + bpmnHash 比对（无独立暂存）

§5.2「翻译在冻结/发布链内完成并暂存（实现批次定暂存位置）」。实现定案：bundle 只冻结 flowHashes（flowId→sha256，内容寻址，进 bundle 签名）；激活部署时对同一声明**确定性重译**（AC-OR-02：同声明两次翻译逐字节一致，TS golden 测试锚定）并重算 sha256 与冻结值 constantEquals 比对，比对通过才交引擎。暂存介质=声明本身；引擎只收与冻结哈希一致的 TS 翻译产物（判据②最强形态）。node sidecar 新端点 `POST /internal/flows/translate`（P3 §5.2 /internal/compile 契约逐字节未动）。

### N-3 forEach items 解析复用 `flowConditionDelegate`（保持 5-bean 白名单闭合）

§5.3 白名单固定 5 bean，不含 forEach 解析器。实现：`flowConditionDelegate` 承担 `mode=forEachItems`（$path 解析 items → 写集合变量 `items_<stepId>`，供多实例 `flowable:collection` 引用）与 `mode=predicate`（7 操作符求值）双模式——condition delegate 本就是平台路径解析权威（left/right 操作数解析同源），不新增第 6 个 bean 即不扩注入面。BPMN 中 forEach 展开为：serviceTask（flowConditionDelegate mode=forEachItems）→ subProcess 顺序多实例（flowable:collection 属性 + elementVariable=loopItem）。

### N-4 bundle 内容字段 `flowHashes`（空则省略）

bundle 增加内容字段 `flowHashes`（参与 bundle_key 与签名）；无流程声明时省略该字段——存量 bundle 序列化逐字节不变（bundle_key/验签兼容，§9 零 diff）。`CompileResult`/`CompiledBundle` 均带兼容构造。

### N-5 平台表归属（api_keys 先例扩展）

`flow_webhooks`/`flow_deployments` **不进** `TenantLineConfig.TENANT_TABLES`：#34 入站发生在租户上下文建立之前（api_keys §3.1 已知坑同源），纳入拦截器即入站全挂。隔离纪律=全部查询/插入显式携带 tenant_id（E09）；#34 认证后由 hook 行权威 tenant_id 注入 TenantContext（认证后业务表隔离恢复）。台账同规则（同族平台表）。

### N-6 查询步骤变量保留策略（E16 具体化）

query 步骤结果变量：model 类保留前 100 行（$path 数据传递需要）；sql/http 类只存 `{rowCount,truncated}` 摘要——外部响应全文不入流程变量（§5.5/E16 从严）。$loop.index 映射 Flowable 原生 loopCounter 变量。

### N-7 双模式差距（既有登记项的具体化）

compile.mode=structural 冻结的 release 不含 bpmnHash（不调 node）：含流程声明的 release 在**激活部署时**失败（422 issue code `compile_gate_required`，指针切换事务回滚，实例不启动）——§6.2 登记的既有语义差距。node 模式冻结 + structural 激活同样命中此门禁（bundle 无 hash 即拒）。

### N-8 冒烟实录（隔离实例，2026-12-15）

隔离 PG 库 `dimlu_flow_smoke`（运行栈 PG 内新库，schema.sql 全量）+ 本机 sidecar（9100）+ 冒烟实例（8081，compile.mode=node，auth.mode=jwt）。全链证据：
- 声明→冻结→发布→激活：pointer 切换 200；5 流程部署带 tenantId；台账 5 行；39 张 ACT_* 表引擎自建
- 触发器：#28 手动 202（businessKey=clientRequestId）；data.changed 同事务启动（businessKey=row:<rowId>:create:<version>，201 响应时实例已在 ACT_HI_PROCINST）；nightly 定时（ACT_RU_TIMER_JOB handler_type_=timer-start-event 1 行）
- 动作链：kickoff 全链 s1(query)→s2(createRow)→s3(condition+排他网关路由)→s4(updateRow)→end；数据行 created→updated version 2；forEachRun 迭代 N 行逐项 createRow；webhook 入站 `$trigger.body.name` 落行
- 历史：#29 分页投影（triggerType 推导/状态）；#30 详情 steps=13（ACT_HI_ACTINST）；30 天清理=bpmn-history-cleanup timer job 在场
- 负例：#34 错 secret 401 / 未知名 404 / depth6 422；#28 第 11 次 429（scope=flow-manual）；未知 run 404；同一 release 重激活幂等
- 冒烟抓真缺陷 3 个并当场修复：flowable:collection 须属性形态；forEach 主链连线 target 须指 __items 解析任务；#34 无上下文路径被租户拦截器拒绝（N-5）
