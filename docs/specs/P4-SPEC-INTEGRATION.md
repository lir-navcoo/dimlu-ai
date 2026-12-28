# P4 Spec（批次 6）：C5 外部集成——连接管理面 + 出站通知动作（规格即契约）

- 日期：2026-12-16
- 状态：**已锁定（主理人 2026-12-17 终局签字：①at-most-once 通知按倾向、②连接 CRUD admin only 按倾向、③凭据治理 = 加密列升级、④主密钥入密钥库/离线备份——全部裁定闭合）**；锁定后本文件的契约部分不可单方修改。后端可追加「实现注记」小节，不得改契约字段；要改先回本文件，由主理人同步前端
- 作者：首席架构师 高见远
- 补签说明：初版草案（2026-12-16）待拍板 §13 三项用户过目项经主理人拍板——两项按倾向签定，第 3 项（凭据治理）被推翻：用户选择**自助闭环**（加连接不再依赖运维配 env），加密列方案按裁定值补签。初版倾向论证保留在 §8/§13（代价如实登记，不藏）；凭据加密列是本批工程量最大增量（主密钥治理 + 加密实现 + 端点写入面 + 双轨共存 + 迁移脚本），逐项落 §15
- 前置决策：`docs/specs/P4-SPEC-DATA.md`（C2：`data_connections` 表/三执行器/#27/allowlist/env 凭据，§16 N-3 连接解析顺序）、`docs/specs/P4-SPEC-ORCHESTRATION.md`（C3：动作白名单 6 类、§5.3 五 bean 闭合 delegate、§8.2 入站安全域、§12 外部 HTTP 写不做登记）、`docs/specs/P4-SPEC-RBAC.md`（C4：RoleAuthorizer 两形态、16 权限点矩阵、#35–37 管理端点先例、403/404 二分）、`docs/decisions/ADR-0011-dual-data-source.md`、`ADR-0016-orchestration-flowable-engine.md`、`ADR-0017-rbac-tenant-level-roles.md`
- 上游依据：`outputs/gap-analysis/gap-synthesis.md`（C5 = REST/Webhook/连接器，10/10 竞品共性）、`outputs/gap-analysis/competitor-matrix.md` §5、`outputs/gap-analysis/dimlu-capability-inventory.md` §5（占位级 → C2 已补大半）
- 契约归属：**连接管理面端点 #38–42、连接测试语义、编译期连接存在性校验的放宽口径、出站通知动作 `notifyWebhook`（动作白名单 6→7、第 6 个 delegate bean）、flow-model.v0.1.json 加法扩展、权限点 16→18（`connection:read`/`connection:manage`）由本文件签发**。后端可追加「实现注记」小节，不得改契约字段；要改先回本文件，由主理人同步前端
- 范围边界：本批做**连接管理 CRUD + 连接测试 + 流程出站 Webhook 通知动作（at-most-once）+ 凭据加密列（主理人 2026-12-16 裁定升级，§15）**。**不做**：新连接类型（mysql/OAuth）、连接器市场/物料化、outbox/投递对账、连接引用级联、数据源浏览/Schema 内省（§8 全表）
- 工作树纪律：本 Spec 交付只新增 docs（本文件 + ADR-0018）；不改源码、门禁、测试；实现另行开工
- P0 团队规则：本文件不含 emoji；图标纪律沿用 C9 锁定（`lucide-react`）；本批无前端增量

---

## 0. 证据约定与版本锚定

### 0.1 证据约定

沿用 P4 系列惯例：`- [ ] ...（证据：<可在代码/SQL/文档中搜索的标识>）`。搜不到 = 证据不足，必须核实。

### 0.2 版本锚定

| 组件 | 变更 / 约束 | 来源 |
|---|---|---|
| PostgreSQL 16.x | **零新表 + 1 expand 列**（补签 2026-12-16，§15）：`data_connections` 表 C2 已建（kind CHECK / 软删 / 复合唯一均复用）；本批补签新增 `credential_cipher` 可空列 + 互斥 CHECK——Expand-only，存量行全部满足 | §1、§15.2 |
| 主密钥配置 | 新配置项 **1 个**：`DIMLU_C2_CREDENTIALS_MASTER_KEY`（+轮换窗口 `DIMLU_C2_CREDENTIALS_MASTER_KEY_PREVIOUS`，可选）——启动 fail-fast（E18）；连接凭据缺失仍在**运行期** fail-fast（连接是数据不是启动配置的裁定不变，主密钥是平台配置所以启动校验） | §15.1 |
| `flow-model.v0.1.json` | **加法扩展**：`steps[].type` 枚举 +1（`notifyWebhook`）+ 对应形状定义；`schemaVersion` 仍 `0.1.0`（存量声明仍合法——加枚举值向后兼容） | §5 |
| ApplicationSchema | 零改动：`extensions` 命名空间零新增（`dimlu:connections` 复用） | §4 |
| delegate 白名单 | 5 bean → **6 bean**：新增 `flowNotifyWebhookDelegate`（C3 §5.3 闭合集合由本文件扩签登记） | §5.4 |
| TypeScript 语义权威 | `notifyWebhook` 校验与 BPMN 翻译走 TS（node sidecar）；Java 零复刻 | §5.5 |
| 端点 | **+5**（#38–42）；#43 起留后续批次 | §6 |
| 错误码 | **零新增**（复用 `VALIDATION_FAILED`/`NOT_FOUND`/`FORBIDDEN`/`STORAGE_UNSUPPORTED`；测试端点 200+`ok` 标志、凭据解密失败 503 归类，均不入错误码表） | §6.4、§15.5 |
| 权限点 | 16 → **18**（`connection:read`、`connection:manage`） | §7 |

---

## 1. 现状盘点（只读，来自契约与代码）——C5 以增量为骨架的依据

| 现状事实（已核实） | 契约含义 |
|---|---|
| `data_connections` 表已落地（`dimlu-core/db/schema.sql:302`）：kind CHECK('postgres','http')、`credential_env ~ '^DIMLU_C2_[A-Z0-9_]+$'`、软删 `deleted_at`、`uq_conn_app_name` 复合唯一（WHERE deleted_at IS NULL）、纳入 `TENANT_TABLES` | 连接存储底座齐全，**C5 不建表不加列**；管理面只是给这张表补 API |
| 三执行器已落地（`SqlTemplateExecutor`/`HttpQueryExecutor`/`DataQueryService`）：`:param` 绑定、jsqlparser 白名单、host allowlist（`DIMLU_C2_HTTP_ALLOWLIST` 空则全拒）、Redirect.NEVER、3s 超时、响应 ≤2MB | 出站安全域已有权威实现——C5 出站动作**逐字复用**，零新出站面 |
| 连接两条来源已契约化（C2 §16 N-3）：bundle 声明优先 → 物理表回退（运维预置连接）；凭据缺失查询时 fail-fast 指名 | 管理端点 = 把「运维 SQL 预置」升级为正式 API；解析顺序**不动** |
| 连接声明随 bundle 签名（C2 §6）：endpoint/credential_env 引用进 bundle；凭据值永不进 | API 建的连接进物理表**不进 bundle**；编译期对物理表连接的存在性校验必须放宽（§3.2 双模式差距登记，`$path` 叶子路径同款先例） |
| C3 动作白名单 6 类（query/createRow/updateRow/deleteRow/condition/forEach）；「外部 HTTP 写不做」显式登记（C3 §4.2/§12，触发条件 = 真实外部写集成需求） | **C5 即该触发条件的兑现批次**：以「通知动作」形态做最小外部写，交付语义诚实登记（§4） |
| C3 §5.3 五 bean 白名单闭合（`flowQueryDelegate` 等）；任意 Java 调用构造上不可达 | 新动作 = 白名单 delegate +1，翻译器闭合集合 +1——扩签必须显式（§5.4），不得静默 |
| C3 §8.2 webhook **入站**安全域已实现（secret sha256/限流/64KB）；C3 §12 原论证「外部写需 outbox/幂等/对账」 | 入站/出站是两个域：本批只做出站**通知**（at-most-once），outbox 维持不做（§5.3 触发条件重签） |
| C4 先例齐备：`RoleAuthorizer.require(pt, appId)` 两形态、`FORBIDDEN`(403)、#35–37 管理端点三件套、DELETE 二次 404（AC-OA-04）、审计表独立先例（`app_membership_audit`） | 连接管理端点鉴权/幂等形态**逐字复用 C4 裁决**；但审计降级为日志（§5.3——连接是配置面非授权面，代价如实登记） |
| 端点全景 #1–37；错误码 10 个；权限点 16 个 | 本批 #38–42、错误码 +0、权限点 +2 |
| competitor-matrix §5：竞品连接器 24–2800+，Dimlu「占位级 → C2 已补大半」 | 竞品水位是长期差距不是 MVP 圈定依据；增量按**已投用消费者**圈定（§2） |

---

## 2. 增量圈定：本批做什么、不重做什么（契约 C1）

### 2.1 判定表

| 集成能力项 | C2/C3 现状 | 本批动作 | 理由 |
|---|---|---|---|
| 外部连接存储 | 已有（表 + 约束） | **复用，+1 expand 列（§15.2 补签）** | 底座齐全 |
| 外部连接执行（SQL/HTTP GET） | 已有（三执行器 + #27） | **复用** | 已投用消费者 |
| 连接创建途径 | bundle 声明 + 运维 SQL 预置 | **补管理 CRUD API（#38–41）** | 运维 SQL 是「无 UI 半步」（C4 终签同款论证）；API 化后带鉴权/幂等/错误语义 |
| 连接可达性验证 | 无（首次失败在查询时） | **补测试端点（#42）** | 配置错误发现时机从「业务查询」提前到「配置时」；显式失败纪律的配置面落法 |
| 出站 Webhook | 不做（C3 登记） | **补通知动作 `notifyWebhook`（at-most-once）** | C3 触发条件兑现；范围收敛为「通知」非「数据同步」（§5） |
| 连接类型扩展 | postgres\|http 两类 | **不扩** | 无消费者；触发条件登记（§8） |
| 凭据治理 | env 引用（C2 §14-3 已锁） | **升级加密列（§15 补签，主理人 2026-12-16 裁定推翻倾向）** | 用户选择自助闭环：加连接不依赖运维配 env；env 引用保留双轨兼容（§15.3） |
| outbox/投递对账 | 不做（C3 §12） | **维持不做** | notifyWebhook 诚实登记 at-most-once；升级触发条件重签（§5.3） |
| 连接器市场/数据源浏览 | 无 | **不做** | 范围蔓延；竞品水位非 MVP 依据 |

### 2.2 消费者确认（能力缝纪律）

| 能力 | 定义 | 实现 | 消费者 | 默认值 | 失败语义 |
|---|---|---|---|---|---|
| 连接管理 CRUD | §5.2 #38–41 契约 | `ConnectionController/Service` + `data_connections` 既有表 | 运维/admin（声明面）；编译期/运行期解析 | 无行 = 表回退无连接 | 重名 422；越权 403；跨租户 404 |
| 连接测试 | §5.2 #42 契约 | 复用 `SqlTemplateExecutor` 探针逻辑 / HTTP HEAD | 连接创建后的配置验证 | — | 200 `{ok:false}`（测试成功≠连接可用）；不入错误码表 |
| 出站通知动作 | §4 全节 | `flowNotifyWebhookDelegate`（第 6 bean）+ TS 翻译 | 流程作者（`notifyWebhook` 步骤） | 失败 = run 失败 | 超时/非 2xx/allowlist 外 → run 失败指名 |
| 凭据加密存储 | §15 全节（补签） | `CredentialVault`（AES-256-GCM）+ `credential_cipher` 列 | #39/#40 写入面、#42/执行器解密面 | 双轨：env 引用与加密列并存 | 主密钥缺失启动失败（E18）；密文损坏/解密失败 503 指名 |
| 编译期存在性放宽 | §3.2 口径 | TS 侧 connectionId 形状校验 + 运行期解析兜底 | 冻结/发布门禁 | — | 运行期 422/503 指名连接 |

无孤儿能力：每行都有本批内真实消费者。

---

## 3. 连接解析顺序与编译期校验放宽（契约 C2）

### 3.1 解析顺序不变（C2 §16 N-3 延续）

- [ ] 运行期连接解析维持「bundle 声明优先 → 物理表回退」；#38–41 管理的连接落物理表，**不进 draft/bundle**（连接是运行期数据——对齐 C3 webhook secret「运行期数据」同款裁定；bundle 保持「声明存在性」职责，endpoint 变更不触发重发版）。（证据：`DataModelResolver.connection`、§3.1）
- 代价登记：物理表连接**不随 release 冻结**——发布后管理员改/删连接，历史 release 的查询行为随之变化（bundle 内连接声明不受影响）。这是「连接是运行期数据」裁定的直接语义；需要「连接随版本冻结」的场景 = 回本文件重签（把连接声明升级回 bundle，代价 = 改连接必重发版）。

### 3.2 编译期存在性校验放宽（双模式差距登记，`$path` 同款先例）

- [ ] node 模式冻结/发布时，TS 对 transport/notifyWebhook 声明的 `connectionId` 只做**形状校验**（id pattern、app 内 bundle 声明可查则查重）；**存在性权威判定移至运行期**（bundle 内查 + 物理表点查，任一命中即可解析）。（证据：§3.2、`$path` 结构前缀先例）
- [ ] 双模式差距登记（与 C2 §5.2 已知差距同性质）：structural 模式与 node 模式下，无效 connectionId 均可通过发布，运行期 #27/流程步骤返回 422 `DATA_QUERY_INVALID`（issue `connection.missing`）/503 指名连接——**不新增编译期门禁补这层**（node sidecar 无 DB 连接是 P3 §5.1 契约边界，不可破）。
- [ ] 理由：TS 权威边界不可破（sidecar 无状态无 DB）；运行期 fail-fast 语义已存在且指名（C2 §2.4）；编译期补 DB 校验 = 权威分裂，与「Java 不复刻」同族禁令对称。

---

## 4. 出站通知动作 `notifyWebhook`（契约 C3——C3 触发条件的兑现）

### 4.1 定位与诚实边界

- **定位**：流程步骤对外部系统的「事件通知」——POST 一个 JSON 载荷到 allowlist 内的 HTTP 端点。不是数据同步、不是可靠投递、不是双向集成。
- **投递语义（本契约最重的一句）**：**at-most-once**。无重试、无 outbox、无对账账本、无服务端去重。失败 = run 失败指名（§4.4）；外部系统要「恰好一次」须自行按载荷内业务键幂等去重。
- **为什么不是 outbox**（初判保留，§13-1 用户拍板项，已按倾向签定）：outbox + 投递账本 + 重试调度 + 对账修复 = 独立子系统体量（C3 §12 原论证仍然成立）；MVP 消费场景（通知外部系统「订单创建了」）容忍偶发丢失 + 重跑流程补发。裁决权在用户（§13-1，2026-12-16 拍板 = A）。

### 4.2 动作契约字段（`flow-model.v0.1.json` 加法扩展）

```
steps[] 增加动作类型：
{
  "id": "s5",
  "type": "notifyWebhook",
  "connectionId": "opsHook",            // 必填；bundle 声明或物理表连接，kind 必须 = 'http'
  "pathTemplate": "/hooks/order-created", // 必填；:param 占位 + URL 编码替换（C2 N-5 同款）
  "params": { "id": "$path.steps.s1.rows.0.id" },  // 可选；值为字面量 | $path 引用
  "body": {                              // 必填；JSON object；叶子值 = 字面量 | $path 引用
    "orderId": "$path.steps.s1.rows.0.id",
    "source": "dimlu-flow"
  }
}
```

- [ ] `flow-model.v0.1.json` 加法扩展：`type` 枚举 +`notifyWebhook` + 上述形状定义；`schemaVersion` 仍 `0.1.0`；存量声明（不含新值）仍逐字节合法。（证据：`flow-model.v0.1.json`、`notifyWebhook`）
- [ ] 请求形态固定：`POST` + `Content-Type: application/json`；认证头由连接凭据解析——凭据来源按 §15.3 双轨（env 引用读 env / 加密列服务端解密），`Bearer ` 前缀走 Authorization、否则 X-Api-Key 的解析规则不变（C2 N-5 逐字复用）；method/headers **不可配置**（通知不需要 GET/PUT/自定义头——可配置头 = 头注入面 + 语义面膨胀，触发条件 §8）。（证据：§4.2、§15.3）
- [ ] 预算：body 序列化 ≤16KB（超限编译期 issue）；执行超时 3s（C2 外部预算逐字复用）；响应体 ≤64KB 且**丢弃不存**（只记 status 到流程摘要，E16）；行数/分页语义无（非查询）。

### 4.3 安全域（出站，复用 C2 权威，零新面）

- [ ] 目标 host 必须在 `DIMLU_C2_HTTP_ALLOWLIST`（空 = 全拒）；`Redirect.NEVER`；allowlist 判定在 delegate 服务端强制，前端/声明不可绕过。（证据：`HttpQueryExecutor`、`DIMLU_C2_HTTP_ALLOWLIST`）
- [ ] `credential_env` 引用纪律逐字沿用：值不入 bundle/流程变量/日志；缺失在执行时 fail-fast 指名（run 失败，issue/lastError 含 env 名不含值）。（证据：`credential_env`、E16）
- [ ] 新增 issue code **1 个**：`flow.webhook.invalid`（形状非法：body 含非字面量非 $path 值 / body 超限 / connectionId 缺失 / pathTemplate 非法）；message 原样透传 TS 文案，Java 零产生逻辑。（证据：§4.3 issue 条款）

### 4.4 失败语义与幂等声明

| 失败场景 | 语义 |
|---|---|
| allowlist 外 / allowlist 空 | run 失败指名步骤（fail-fast，不静默跳过） |
| 连接不存在 / kind≠http | run 失败指名（`connection.missing`） |
| credential_env 缺失（env 模式）/ 解密失败（加密模式）/ 超时 / 网络 3s | run 失败指名，lastError 含分类（`credential_missing`/`credential_decrypt`）不含凭据 |
| 外部返回非 2xx | **失败**（不把 4xx 当成功——外部系统业务幂等拒收时流程作者可感知；容忍配置登记触发条件 §8） |
| 外部返回 2xx | 成功，响应体丢弃，摘要 `{httpStatus}` 入流程变量 |

- **幂等声明**：`notifyWebhook` 不可安全重试（外部副作用）；流程重跑 = 重复通知，由外部系统按 body 内业务键去重——此约束写进 #42 文档与 AC。
- [ ] 失败明细 = 引擎既有链：ACT_HI_ACTINST 步骤状态 + `lastError` 流程变量（C3 §5.5 同款）——**不新增投递表**（双源漂移禁令；投递历史唯一来源 = 流程执行历史）。（证据：`ACT_HI_ACTINST`、§4.4）

### 4.5 翻译与 delegate 扩签

- [ ] TS 翻译器：`notifyWebhook` → BPMN 服务任务 `delegateExpression = flowNotifyWebhookDelegate`；闭合集合 5→6 bean，**翻译器白名单与 delegate 注册表同批同步**（§6.1 三判据不变：Java 无 `flow.*` issue 逻辑、引擎只收 hash 比对产物、delegate 白名单封闭）。（证据：`flowNotifyWebhookDelegate`、§5.4）
- [ ] `notifyWebhook` 在 forEach body 内**允许**（类型集合同步扩），受 body 步骤 ≤10 与 forEach 100 条上限既有约束。
- [ ] C3 §5.3「固定集合」由本文件扩签登记（§16 变更记录）；跨契约变更显式化，不静默。

---

## 5. 连接管理面端点（契约 C4——编号 #38–42）

### 5.1 通用约定

- 端点编号延续（…C3 #28–34、C4 #35–37）→ 本批 **#38–42**，共 5 条。统一信封、分页 `{items,total,page,limit,hasMore}`、`limit≤100`。
- 认证：仅 `auth.mode=jwt` 用户态 Bearer；key 态 404（连接管理是人的配置面，对齐 C4 #35–37 先例）；env 模式 404（`RoleAuthorizer` 直通下仍可用——env 弃用态纪律不变）。
- 归属：URL 含 `{appId}`，租户注入 + app 存在性校验沿用 P1 #2（越权统一 404）；`data_connections` 已在 `TENANT_TABLES`（零改动）。

### 5.2 端点清单

| # | Method / Path | 授权 | 请求 | 成功 | 错误码 |
|---|---|---|---|---|---|
| 38 | `GET /api/v1/apps/{appId}/connections` | `connection:read`（app 域） | query `page`、`limit`(≤100)、`kind` | 200 分页 `{items:[{id,name,kind,endpoint,credentialEnv?,credentialSource,createdAt,updatedAt}],...}`（`credentialSource:'env'\|'encrypted'`；无凭据值、加密模式不回 credentialEnv） | 400/403/404 |
| 39 | `POST /api/v1/apps/{appId}/connections` | `connection:manage`（app 域） | `{name, kind, endpoint, credentialEnv}` **或** `{name, kind, endpoint, credential}`（互斥，细则 6） | **201** `{id,name,kind,endpoint,credentialSource,createdAt}` | 422（重名/形状/环境变量名不匹配/凭据二选一冲突）、403/404 |
| 40 | `PATCH /api/v1/apps/{appId}/connections/{connectionId}` | 同上 | `{name?, kind?, endpoint?, credentialEnv? 或 credential?}`（部分更新；credentialEnv 与 credential 互斥） | 200 `{id,...credentialSource,updatedAt}` | 422、403/404 |
| 41 | `DELETE /api/v1/apps/{appId}/connections/{connectionId}` | 同上 | — | 200 `{id}`（置 `deleted_at`） | 404（第二次删除亦 404，对齐 AC-OA-04 先例）、403 |
| 42 | `POST /api/v1/apps/{appId}/connections/{connectionId}/test` | `connection:manage`（app 域） | — | **200** `{ok:boolean, reason?, latencyMs}` | 403/404（连接不存在） |

**语义细则**：

1. **POST 创建**：字段约束 = §2.4 DDL 既有 CHECK 逐条落 Controller 入口（E01）：kind ∈ {postgres,http}；credentialEnv 匹配 `^DIMLU_C2_[A-Z0-9_]+$`；name app 内唯一（活跃行），重名 422 + issue `field.duplicate`（不静默改名）。`created_by` = TenantContext.userId（列已存在，零 DDL）。
2. **PATCH 允许改 kind**（连接语义整体切换）：不做引用级联检查（§8「引用级联」行）——引用该连接的 transport/流程步骤在运行期 fail-fast 指名（既有语义），配置面与消费面解耦。
3. **#42 测试端点（防 SSRF 探测面裁定）**：**只测已存连接**（按 id），不接受 ad-hoc endpoint 内联探测——内联探测 = 开放 SSRF 探针（任意 host 3s 探测），否决。postgres：探针 `SELECT 1`（3s 超时）；http：对 endpoint 发 HEAD（allowlist 强制、3s、Redirect.NEVER）。响应：`{ok:true, latencyMs}` / `{ok:false, reason: "credential_missing"|"unreachable"|"allowlist_denied"|"timeout"}`——reason 只含分类不含 host/凭据/SQL 值（E16）。测试动作**不落审计不改变连接状态**（幂等只读语义）。
4. **凭据可用性判定诚实边界**：凭据按 §15.3 双轨分流——env 模式读服务端进程内 env（缺失返回 `credential_missing`）；加密模式解密（损坏返回 `credential_decrypt`）。凭据值**正确性**（密码对不对）无法在不发起真实认证的情况下单独判定，测试即真实探测（http HEAD 携带凭据）。
5. **软删与复活**：DELETE 置 `deleted_at`；POST 同名 = 新建（不复活——连接配置易变，复活语义无消费者；对齐 #36 membership 复活裁决的**偏离**，偏离理由如实登记：membership 复活有「重加同权」语义，连接复活有「旧配置失效」歧义）。
6. **凭据写入面（补签 2026-12-16，§15 配套）**：#39/#40 凭据字段二选一——`credentialEnv`（env 引用模式，走 §15.3 双轨）或 `credential`（明文一次写入，服务端即时 AES-256-GCM 加密落 `credential_cipher`，**写后不可读回**：任何 GET 响应、#42 响应、日志、异常均不回明文/密文）。两者同时出现 = 422（互斥 CHECK 对应的入口校验）。凭据轮换 = #40 PATCH 新 `credential`（按当前主密钥重加密，§15.6）。`credentialSource` 标志三端点回显（#38/#39/#40），供 UI 区分模式。

### 5.3 审计与幂等

- [ ] **不新增审计表**：连接管理操作沿用用户态既有日志（requestId + 主体 + 动作），不进 `app_membership_audit`（授权面专用）也不新建 `connection_audit`。理由：连接是配置面非授权面（改连接不改权限）；C4 审计表的核心价值（old_role→new_role 权限 diff）在连接上不存在。代价如实登记：连接变更的完整溯源弱于 membership（日志有轮转）；触发条件 = 需要连接变更不可抵赖留痕时回本文件补签审计表（照抄 C4 §3.7 模板）。（证据：§5.3）
- [ ] 幂等声明：#38/#41/#42 读/删幂等安全（重复删 404）；#39 重名 422（重试不产生双行）；#40 部分更新重放 = 同值 noop（200）。

---

## 6. 权限点与矩阵（契约 C5——16→18）

### 6.1 新增权限点（落 C4 §4.1 矩阵，本文件签发增量行）

| 权限点 | 语义 | 端点落位 | admin | editor | viewer | 解析域 |
|---|---|---|---|---|---|---|
| `connection:read` | 查看连接声明（编辑器起草 transport/流程需要） | #38 | Y | Y | Y | app 域 |
| `connection:manage` | 连接 CRUD + 测试 | #39、#40、#41、#42 | Y | N | N | app 域 |

### 6.2 裁决理由

1. **manage 收 admin（app 域）**：连接 = 出站面 + 外部系统入口配置，与 `webhook:manage`/`apikey:manage` 同级风险（C4 §4.2-3 论证同源）；editor 需要时回签放宽（矩阵一行变更，代价低——C4 `release:publish` 放宽先例）。
2. **read 放三值**：`connection:read` 是起草面依赖——editor 在 draft 里写 transport 声明、图编辑器属性面板选连接，都必须能列连接（只读，无 endpoint 之外的敏感信息——endpoint 本身对 editor 可见与 bundle 声明可见性一致）。
3. **notifyWebhook 不设新权限点**：流程内动作受 `draft:write`（作者面）+ 流程运行受既有触发链治理；动作白名单是能力边界不是权限边界。
4. **无租户级判定需求**：连接归属 app（`app_id` 列既有），app 域判定即可；防自利升级裁决（C4 §3.6）不适用（连接不是授权体系写面）。

- [ ] 权限点封闭枚举 16→18，`RoleAuthorizer` 矩阵 +2 行；#38–42 全部挂接 `require()`（解析域 = §6.1 逐行）。（证据：`RoleAuthorizer`、`connection:manage`）
- [ ] #34 入站 / auth / `/internal/**` 不受影响（零触碰）。

---

## 7. 安全与预算汇总

| 项 | 定案 | 门禁 |
|---|---|---|
| 越权 | `data_connections` 既有 TENANT_TABLES + appId 归属校验；跨租户 404 | E09 |
| 出站 SSRF | allowlist 逐字复用（空 = 全拒）、Redirect.NEVER、3s | E02/E11 |
| 凭据泄露 | env 引用纪律不变（双轨保留）；加密列密文/明文不出后端：bundle/schema/日志/openapi 响应/异常均无（§15.5）；#38 列表无凭据值；#42 reason 无凭据/host；日志脱敏 | E07/E16 |
| 主密钥治理 | `DIMLU_C2_CREDENTIALS_MASTER_KEY` 启动 fail-fast；密钥不入 DB 备份、不入日志；轮换走 runbook 窗口（§15.1/§15.6） | E18 |
| 入口校验 | #39/#40 Controller 逐字段校验（kind 枚举/env 名 pattern/name 长度/凭据二选一互斥） | E01 |
| 外部超时 | #42 与 notifyWebhook 均 3s（外层 Controller 8s > 内层） | E11 |
| 配置纪律 | 新配置项 +1（主密钥，§15.1）；非法值/缺失启动失败指名字段 | E18 |
| body 上限 | notifyWebhook 16KB（编译期）；响应 64KB（丢弃） | E01 |
| 单文件 ≤300 行 | `ConnectionController/Service`、`CredentialVault`、`flowNotifyWebhookDelegate` | G03 |

---

## 8. 明确不做（每条带原因 + 触发条件）

| 不做 | 原因 | 触发条件（回本文件重签） |
|---|---|---|
| 新连接类型（mysql/MySQL 系） | 无消费者；postgres 执行器可评估复用但解析器/方言/连接池是独立面 | 第一个 mysql 消费需求实证 |
| OAuth / 自定义认证头 | 凭据获取/刷新是全新凭据生命周期（token 过期/refresh） | 外部系统要求 OAuth 且 env 静态凭据不可行 |
| 凭据加密列 / secret manager | ~~C2 §14-3 拍板未失效~~ **已兑现（2026-12-16 主理人裁定推翻倾向）**——加密列升级为本批范围，契约见 §15 | ~~自助加连接 + 无法配 env~~ 已触发；secret manager（外部 KMS/托管密钥库）仍不做——主密钥自管（§15.1）够 MVP，触发条件：合规审计要求托管 KMS |
| outbox / 投递账本 / 对账 | at-most-once 已覆盖通知场景；outbox = 独立子系统（C3 §12 论证延续） | 外部系统要求投递保障 / 通知丢失业务代价实证（§13-1） |
| notifyWebhook 可配置 method/headers | 头注入面 + 语义膨胀；POST+固定头覆盖通知场景 | 真实 PUT/PATCH/自定义头集成需求 |
| 非 2xx 容忍配置（如 4xx 视为成功） | fail-fast 纪律；容忍 = 静默吞错变体 | 外部系统幂等拒收误报实证高频 |
| 连接引用级联（删除前检查引用） | 引用图跨 bundle（不可变）+ 物理表两域，维护成本 > 运行期 fail-fast 指名的代价 | 用户误删高频实证 |
| 连接变更审计表 | 配置面非授权面（§5.3 代价登记） | 连接变更需不可抵赖留痕 |
| 数据源 Schema 内省/浏览（列库表结构给编辑器） | 元数据缓存/刷新/方言适配子系统；`data-model.v0.1.json` 手编字段够 MVP | C6 数据后台 + 真实建模效率瓶颈 |
| 连接器市场 / 预置连接模板 | 范围蔓延；连接数 ≤10 规模无市场语义 | 多租户规模化 + 连接复用实证 |
| ad-hoc 连接探测（#42 内联 endpoint） | 开放 SSRF 探针面，构造上否决 | 永久不做（除非引入独立的运维诊断面并单独评审） |
| 连接随 release 冻结 | 连接是运行期数据（§3.1 代价登记） | 「改连接必重发版」可接受且版本一致性需求实证 |

---

## 9. 迁移与兼容

- [ ] 存量部署升级**零新表、1 expand 列（`credential_cipher` 可空）+ 零行为变化**（补签修订）：Expand-only DDL 存量行零影响；无 #38–42 调用方时端点存在但对既有连接列表为空/既有运维预置行可见；**双轨兼容——存量 env 引用连接逐字节不变继续工作（§15.3）**；无 `notifyWebhook` 声明的 release 部署/执行逐字节不变；前端 diff 为空。（证据：§9/§15.3、git diff --stat）
- [ ] `flow-model.v0.1.json` 加法兼容：旧声明（6 动作）在新 schema 下仍合法；新声明在旧 schema 下非法（实现批次同步 dimlu-core 资源侧 + 前端构建期副本路径——C3 §3.5「唯一签发文件同步路径」条款，禁止复制内容漂移）。（证据：`flow-model.v0.1.json`）
- [ ] openapi.yaml 增补 #38–42（含 18 权限点语义注记），spec_check 锚点同步。（证据：`docs/api/openapi.yaml`、`connections`）
- 回滚：移除 Controller 装配 + delegate bean + 翻译器枚举值即回退；`data_connections` 既有行零影响（回滚不清数据）。

## 10. 非功能

| 属性 | 目标 |
|---|---|
| #38–41 p95 | < 300ms（单表 CRUD，既有索引覆盖） |
| #42 测试 | 总预算 ≤ 5s（探针 3s + 组装）；p95 < 3.5s（ok 场景） |
| notifyWebhook | 执行 3s 硬上限（C2 外部预算）；run 级 60s 预算不变（C3 §10.1） |
| RPO/RTO | 零新增备份对象（`data_connections` 已在全库备份范围）；RPO 5min 沿用 |
| 容量 | 连接数 ≤100/app（管理面无配额 = 无滥用面；超配额回签）；notifyWebhook 量级并入 C3 §10.2 run 容量估算 |

## 11. 验收标准（EARS，每条带证据）

- [ ] **AC-INT-01**（ubiquitous）系统应保证本批 DDL 仅 1 条 Expand（补签修订：`credential_cipher` 可空列 + 互斥 CHECK）：`data_connections` 零新表、既有列/约束逐字节不变、存量行零影响。（证据：db/schema.sql、`credential_cipher`）
- [ ] **AC-INT-02**（event）当 admin 调用 #39 创建连接时，系统应完成字段校验（kind 枚举/env 名 pattern/name 唯一）并返回 201；重名返回 422 + issue。（证据：`ConnectionController`、§5.2）
- [ ] **AC-INT-03**（unwanted）若 editor 调用 #39–42 或 viewer 调用 #38，则系统应返回 403 `FORBIDDEN{permission}`；跨租户连接访问返回 404 逐字节无泄漏。（证据：`connection:manage`、403/404 二分）
- [ ] **AC-INT-04**（event）当 #41 删除连接后重复调用时，系统应第二次返回 404（对齐 AC-OA-04 先例）。（证据：§5.2 细则 5）
- [ ] **AC-INT-05**（event）当 #42 测试一条凭据缺失（env 模式）/解密失败（加密模式）/不可达/allowlist 外的连接时，系统应返回 200 `{ok:false, reason}`，reason 只含分类不含 host/凭据值；测试动作不改变连接状态。（证据：§5.2 细则 3/4、§15.3）
- [ ] **AC-INT-06**（unwanted）若 #42 请求携带内联 endpoint（ad-hoc 探测形态），系统应拒绝（422）——测试面只测已存连接。（证据：§5.2 细则 3）
- [ ] **AC-INT-07**（event）当流程声明含合法 `notifyWebhook` 步骤且流程触发时，系统应向 allowlist 内 host 发送 POST（credential_env 解析认证头），2xx = 步骤成功、响应体丢弃。（证据：`flowNotifyWebhookDelegate`、§4.4）
- [ ] **AC-INT-08**（unwanted）若 notifyWebhook 目标 host 不在 `DIMLU_C2_HTTP_ALLOWLIST`、或连接 kind≠http、或凭据缺失（env 模式）/解密失败（加密模式）、或外部非 2xx/超时，则系统应使 run 失败并指名步骤与分类（不静默跳过），失败明细进 ACT_HI 步骤 + lastError。（证据：§4.4、§15.3、E02）
- [ ] **AC-INT-09**（ubiquitous）系统应保证 notifyWebhook 无重试无 outbox（at-most-once），日志/流程变量/历史不含凭据值与外部响应全文。（证据：§4.1、E16）
- [ ] **AC-INT-10**（event）当 node 模式冻结含 `notifyWebhook` 或无效 connectionId 的声明时，系统应按 §3.2 口径：形状校验（`flow.webhook.invalid`/`connection.missing` 形状面）通过或拒绝；无效存在性放行并在运行期 fail-fast 指名（双模式差距登记）。（证据：§3.2）
- [ ] **AC-INT-11**（ubiquitous）系统应保证 delegate 白名单 = 6 bean 闭合集合；`notifyWebhook` 仅翻译为 `flowNotifyWebhookDelegate` 服务任务；引擎不接收非 TS 翻译产物；Java 侧无 `flow.*` issue 产生逻辑。（证据：§4.5、C3 §6.1 三判据）
- [ ] **AC-INT-12**（ubiquitous）系统应保证 `flow-model.v0.1.json` 加法扩展后存量声明逐字节合法、schemaVersion 仍 0.1.0；前端校验引用唯一签发文件同步路径（禁止复制漂移）。（证据：§9）
- [ ] **AC-INT-13**（unwanted）若 X-Api-Key 或 auth.mode=env 之外形态调用 #38–42，则系统应返回 404；env 模式下 RoleAuthorizer 直通语义不变（env 弃用态纪律）。（证据：§6.1、C4 §7.4）
- [ ] **AC-INT-14**（ubiquitous）系统应保证 `docs/api/openapi.yaml` 覆盖 #38–42 与 18 权限点语义，spec_check 通过；存量部署升级零行为变化（§9）。（证据：`openapi.yaml`、§9）

## 12. 术语三行制

```
[术语] 连接管理面
[人话] 以前连外部数据库要运维手工插数据，现在管理员在 API 里就能登记一条连接
[决定] data_connections 表不动，补 #38–41 CRUD + #42 测试；管理的是声明面，凭据仍配 env
[代价] 低：零新表（补签后 +1 expand 列）；换来不用改库就能增删连接，配错当场测出来

[术语] 连接是运行期数据
[人话] 连接配置跟着系统走，不跟着发布版本走——改连接不用重新发版
[决定] API 建的连接落物理表不进 bundle；解析仍 bundle 优先、表回退
[代价] 中：发布后改/删连接会影响历史版本页面的查询行为；要「连接随版本冻结」需回签

[术语] at-most-once 通知
[人话] 通知外部系统最多发一次：发了就不补发，失败了要么流程报错要么就丢——外部系统要自己防重
[决定] notifyWebhook 无重试无 outbox；失败 = 流程失败指名；外部按业务键幂等
[代价] 低：零新子系统；换来语义诚实——要「保证送达」是 outbox 级工程，明码标价回签

[术语] 第 6 个 delegate
[人话] 流程能干的活是一张封闭清单，这批在清单上加了一行「给外面发通知」
[决定] flowNotifyWebhookDelegate 加入白名单；翻译器同步；三判据不变
[代价] 低：一行白名单扩签；换来出站面仍构造上封闭（无任意 Java 调用路径）

[术语] 只测已存连接
[人话] 测试按钮只能测已登记的连接，不能拿任意网址来探
[决定] #42 只按 connectionId 测试，拒绝内联 endpoint
[代价] 低：少一个便捷形态；换来杜绝 SSRF 探针面

[术语] 凭据加密列（补签 2026-12-16）
[人话] 加连接时密码直接填进系统，平台自己加密保管——不用再找运维配环境变量
[决定] AES-256-GCM + 平台主密钥，密文落 credential_cipher 列；明文只写不读；env 引用双轨保留
[代价] 高（本批工程量最大增量）：主密钥治理+加密子系统+写入面+迁移脚本；换来加连接自助闭环

[术语] 主密钥（补签 2026-12-16）
[人话] 保管所有连接密码的那把总钥匙——丢了，所有密码全部打不开，只能重新填
[决定] env 配置 + 启动 fail-fast；不入 DB 备份；轮换走双密钥窗口 runbook
[代价] 高：丢失不可逆（AC-INT-16）；换来凭据不落明文、合规面过关
```

## 13. 待拍板事项 §X（骨架项 + 可定项）

| # | 事项 | 选项 | 倾向 | 建议过目层级 | 主理人裁定（2026-12-16） |
|---|---|---|---|---|---|
| 1 | **出站 Webhook 投递保障档位** | A. at-most-once 通知动作（本 Spec 倾向）：零新子系统，失败=run 失败，外部自行幂等 B. outbox + 投递账本 + 重试 + 对账（至少一次）：投递有保障，代价 = 新表 + 调度 + 对账子系统 + 容量面 | **A**：通知场景容忍偶发丢失；B 的体量 ≈ 半个 C3 | **用户过目**（骨架项：通知丢了算谁的） | **A 签**（按倾向） |
| 2 | **连接 CRUD 角色档位** | A. connection:manage = admin only（本 Spec 倾向，对齐 webhook:manage 先例） B. 放宽 editor（连接是编辑日常面，Retool 类平台惯例） | **A**：出站面配置与 secret 治理同级；放宽是矩阵一行变更 | **用户过目**（骨架项：连接谁来建） | **A 签**（按倾向） |
| 3 | **凭据治理升级时机** | A. 维持 env 引用（初稿倾向；管理面只管声明） B. 本批同步做加密列 + 主密钥治理（自助加连接彻底闭环，代价 = 主密钥/轮换/re-encrypt 全套） | **A**：C2 拍板未失效；B 的触发条件（自助 + 不能配 env）未实证 | **用户过目**（骨架项：运维是否仍需配 env） | **B 签（加密列）**——推翻倾向：用户选自助闭环，按裁定值补签 §15 |
| 4 | 连接类型扩展 | A. 不扩（本 Spec） B. 扩 mysql C. 扩 OAuth | **A**：无消费者 | 架构师可定知会 | A 签 |
| 5 | #42 测试面形态 | A. 只测已存连接（本 Spec） B. 支持内联 endpoint 探测 | **A**：B = SSRF 探针面，构造上否决 | 架构师可定知会 | A 签 |
| 6 | 非 2xx 语义 | A. 失败（本 Spec，fail-fast） B. 可配置容忍 | **A** | 架构师可定知会 | A 签 |
| 7 | 连接删除复活语义 | A. 不复活（本 Spec，偏离 #36 membership 先例已登记理由） B. 对齐 #36 复活 | **A** | 架构师可定知会 | A 签 |
| 8 | 连接审计深度 | A. 用户态日志（本 Spec） B. 独立审计表（照抄 C4 §3.7 模板） | **A** | 架构师可定知会 | A 签 |
| 9 | **主密钥托管与备份纪律**（补签新增） | A. 主密钥入运维密钥库/离线备份（倾向）：丢失可恢复 B. 不备份、接受丢失风险：密钥丢失 = 全部加密凭据不可恢复，仅能手工重录 | **A**：丢失不可逆，备份成本 ≈ 零（一条密钥） | **用户过目**（补签骨架项：不可逆风险接受） | **A 签**（主理人 2026-12-17：入密钥库/离线备份，§15.1 runbook 部署前置步骤） |
| 10 | env 双轨退役时限（补签新增） | A. 永续双轨（倾向）：存量 env 引用连接零触碰 B. 限期退役（登记截止日 + 强制迁移窗口） | **A**：迁移收益未实证，env 面维护成本 ≈ 零 | 架构师可定知会 | A 签（知会） |

**拍板登记（2026-12-16 → 2026-12-17 终局闭合）**：#1/#2 按倾向签定（A/A），#3 推翻倾向签定 B（加密列）——§15 补签；#4–8 可定项随三项一并确认；#9 主理人 2026-12-17 终局拍板 A（主密钥入密钥库/离线备份），#10 可定知会 A。**全部裁定闭合，契约锁定。**

## 14. 变更记录

| 日期 | 变更 | 签发 | 性质 |
|---|---|---|---|
| 2026-12-16 | 初版契约草案签发：C5 增量圈定（连接管理面 #38–42 + notifyWebhook at-most-once + 权限点 16→18 + 零 DDL）、编译期存在性校验放宽口径、delegate 5→6 扩签登记、明确不做 12 项、待拍板 3 用户过目 + 5 可定；配套 ADR-0018 提议 | 高见远 | 契约草案（待评审） |
| 2026-12-16 | **补签轮次 2**：主理人拍板 #1/#2 按倾向（A/A）、#3 推翻倾向签 B（凭据加密列）——新增 §15 凭据加密列契约（主密钥治理/AES-256-GCM/credential_cipher expand 列/双轨共存/写入面/轮换 runbook/AC-INT-15..20/工程量落账）；§0.2 版本锚定（+1 列 +1 配置项）、§5.2 端点凭据字段、§7 安全表、§8 不做表（加密列行改已兑现）、§9 迁移、§11 AC-INT-01、§12 术语、§13 裁定列 + 新增 #9/#10 同步修订；交叉引用勘误（§4.2→§3.2、§6.x→§5.x/§6 权限等） | 高见远（按主理人 2026-12-16 裁定值补签） | 契约补签（待最终锁定） |
| 2026-12-17 | **契约锁定**：主理人终局拍板 #9 = A（主密钥入密钥库/离线备份，§15.1 写入部署前置 runbook 步骤），#10 知会 A——全部裁定闭合（#1–10 全落定）；ADR-0018 状态改「已接受」 | 主理人 2026-12-17 签字 | 契约锁定 |
| 2026-12-17 | **架构师裁决（§16.5，活规格澄清不改契约字段）**：A-1 = (b) 登记差距（#27 引用物理表连接待 C6 触发，零被阻塞消费者不扩 C2 schema）；A-2 = (a) deadletter→failed 收敛必做但归 C3 后续批次（状态面谎言不可文档化治愈；过渡期 #29/#30 口径如实登记 + AC-INT-08 实现期差距澄清） | 高见远（契约签发权） | 活规格澄清 |

---

## 15. 补签：凭据加密列（契约 C7——主理人 2026-12-16 裁定，推翻初稿 env 引用倾向）

> 裁定背景：用户选择**自助闭环**——加连接不依赖运维配 env。env 引用不是被废弃，是降级为双轨兼容面（§15.3）。本节是本批工程量最大增量，逐项落账。

### 15.1 主密钥来源与治理

- 配置项：`DIMLU_C2_CREDENTIALS_MASTER_KEY`——**启动 fail-fast（E18）**：缺失/格式非法/长度不足 32 字节（base64 44 字符或 hex 64 字符，严格解析不兜底）→ 启动失败并指名字段与期望格式。主密钥是**平台级配置**（不是连接数据）——启动校验的裁定与「凭据缺失运行期 fail-fast」（C2 §2.4，连接是数据不是启动配置）不冲突：校验对象不同层。
- **不可逆后果显式登记**：主密钥丢失 = 全部 `credential_cipher` 凭据**不可恢复**（唯一补救 = 管理员在各连接上手工重录 `credential`）。连接元数据（name/kind/endpoint）不受影响。主密钥**不入 DB 备份**（与 P1 备份六件套纪律一致——密钥与密文不共备份域，共域 = 备份泄露即凭据泄露）。
- **主密钥托管定案（§13-9，主理人 2026-12-17 拍板 = A：入密钥库/离线备份）**：主密钥离线备份为**部署前置 runbook 步骤**（部署装配清单含主密钥备份项；运维凭据库或离线介质，与 DB 备份分域）——丢失可恢复，上述不可逆后果仅在「主密钥与其备份同时丢失」时成立。runbook 项：①部署前生成 32 字节密钥 → 配 env → **离线备份登记** → 启动 fail-fast 验证；②轮换时新钥同步备份后再关窗。
- 主密钥不入日志、不入异常消息、不出后端进程（与凭据同纪律，E16）。

### 15.2 加密算法与列形态

- 算法：**AES-256-GCM**（JDK 内置 JCA，零新依赖、许可证白名单零负担）；每次加密随机 12 字节 nonce，128 位 auth tag。
- 密文列形态：`credential_cipher text`，内容 `v1.<nonce_b64>.<ciphertext_b64>`（tag 由 JCA 追加于 ciphertext 尾）——`v1` 为算法/格式版本前缀，为未来算法演进预留（当前只有 v1，无消费者即不实现 v2 解析）。
- **AAD 绑定行身份**：`additionalAuthenticatedData = "<tenantId>|<appId>|<connectionId>"`——密文跨行挪用（把 A 连接的密文复制到 B 连接）在解密时必然失败（tamper = fail），防内部误操作与拖库后的行间替换。
- DDL（本批唯一 Expand，2026-12-16 补签签发；备份 → DDL → 校验 → 回滚预案）：

```sql
-- Expand：可空列 + 互斥 CHECK；存量行（全 env 引用）天然满足 CHECK，零数据迁移
ALTER TABLE data_connections ADD COLUMN IF NOT EXISTS credential_cipher text NULL;
ALTER TABLE data_connections DROP CONSTRAINT IF EXISTS ck_conn_cred_exclusive;
ALTER TABLE data_connections ADD CONSTRAINT ck_conn_cred_exclusive
  CHECK (num_nonnulls(credential_env, credential_cipher) = 1);
-- 校验：存量行数不变、全部 credential_env 非空。回滚（仅本地/测试）：DROP COLUMN credential_cipher;
```

- [ ] `ck_conn_env` pattern 约束保留（env 双轨的引用名纪律不变）。（证据：`ck_conn_env`、§15.2）

### 15.3 双轨共存策略（倾向 = 永续双轨，§13-10）

- **读取**：每行凭据来源由 CHECK 保证唯一——`credential_env` 非空 = env 模式（运行时读 env，C2 语义逐字节不变）；`credential_cipher` 非空 = 加密模式（运行时解密）。`#42` 测试与查询/流程执行器按行内模式分流，无优先级歧义。
- **写入**：#39/#40 二选一（§5.2 细则 6）；运维 SQL 预置 env 引用行的老路径**继续合法**（deploy 面零触碰）。
- **迁移脚本（可选 runbook，不自动执行）**：`scripts/migrate-credentials-env-to-vault`（实现批次交付，运维手工触发）——遍历 env 模式行，读 env 值 → 加密落列 → 置空 `credential_env`，单事务单行、失败即停指名连接 id；脚本不打印任何明文。**不做自动迁移**（启动时自动读 env 改写 DB = 隐式副作用，违背显式失败纪律；且迁移需要读 env，自动跑一次后 env 就成了摆设，运维知情权被剥夺）。触发条件：env 引用面成为安全审计负担时（§13-10 拍板 B 路线）。
- [ ] 存量 env 引用连接升级后行为逐字节不变（AC-INT-17）。

### 15.4 凭据写入面（#39/#40 配套，细则见 §5.2 细则 6）

- 明文 `credential` 只在请求体内出现一次：Controller 收到 → `CredentialVault.encrypt` 落列 → 引用丢弃。**无明文回读端点**（写后不可读回——C7 API Key sha256 单向先例的对称语义：加密列可逆但只在服务端内部使用，API 面永远单向写）。
- 轮换 = #40 PATCH 新 `credential`（按当前主密钥重加密覆盖 `credential_cipher`，旧密文被替换不保留历史——凭据历史无消费者；触发条件：需要凭据变更史审计时并入 §5.3 审计表重签）。
- env↔加密模式互转 = PATCH 对应字段（二选一互斥校验拒绝同时出现）。
- 防自利升级/权限语义沿用：写入面全在 `connection:manage`（admin only，§6 矩阵），无新增权限点。

### 15.5 安全边界

- **密文不出后端**：bundle/draft/schema/openapi 响应/日志/异常消息/ACT_HI 流程变量均无密文（E16/E07）；`credentialSource` 标志是唯一暴露面。
- **明文生命周期**：请求内存（加密前）与执行内存（解密后）瞬时存在，无缓存、无落盘、无日志；JVM String 不可靠清零如实登记（缓解 = 生命周期毫秒级 + 无拷贝路径）。解密只发生在：#42 探测、#27 执行器、notifyWebhook delegate——三个已存在消费点，解密失败（密文损坏/AAD 不匹配）返回 503 `STORAGE_UNSUPPORTED` 指名连接与 `credential_decrypt` 分类，不入错误码表。
- TLS 运输面沿用 P2 部署纪律（明文过网仅 HTTPS）。
- 加密实现零第三方依赖（JDK JCA）——许可证白名单零增量。

### 15.6 主密钥轮换（runbook，非 API）

- 双密钥窗口：新钥设 `DIMLU_C2_CREDENTIALS_MASTER_KEY`、旧钥设 `DIMLU_C2_CREDENTIALS_MASTER_KEY_PREVIOUS`（可选配置，缺省无）；解密按 当前 → previous 顺序尝试。
- 重加密脚本（与 §15.3 迁移脚本同族 runbook）：遍历加密模式行，解密（双钥回退）→ 按新主密钥重加密 → 落列；幂等（已在新钥的行解密+重加密结果不变）。全量完成后移除 `..._PREVIOUS` 关窗。
- 轮换**不走 API**（平台运维操作，非租户/用户语义；API 轮换 = 主密钥的权限面暴露，否决）。
- [ ] 轮换窗口内旧钥删除后，未重加密的连接在执行时 fail-fast 指名 `credential_decrypt`（不静默）。（证据：§15.6）

### 15.7 AC 增补（AC-INT-15..20）

- [ ] **AC-INT-15**（event）当 admin 调用 #39/#40 携带 `credential` 明文时，系统应即时 AES-256-GCM 加密落 `credential_cipher`（AAD 绑定 tenant|app|connection），且任何 GET/#42 响应/日志/异常均不回明文与密文，响应仅含 `credentialSource:'encrypted'`。（证据：`CredentialVault`、`credential_cipher`）
- [ ] **AC-INT-16**（unwanted）若 `DIMLU_C2_CREDENTIALS_MASTER_KEY` 缺失或格式/长度非法，则系统应启动失败并指名字段与期望格式（E18）；运行期解密失败返回 503 `STORAGE_UNSUPPORTED` + `credential_decrypt` 分类，不静默兜底。（证据：§15.1/§15.5）
- [ ] **AC-INT-17**（ubiquitous）系统应保证双轨共存：存量 `credential_env` 行升级后解析/执行/测试行为逐字节不变；`num_nonnulls(credential_env, credential_cipher)=1` CHECK 强制单来源。（证据：`ck_conn_cred_exclusive`、§15.3）
- [ ] **AC-INT-18**（event）当 admin 通过 #40 PATCH 提交新 `credential` 时，系统应按当前主密钥重加密覆盖（轮换语义）；主密钥轮换走 §15.6 双密钥窗口 runbook 且窗口关闭后未迁移行 fail-fast 指名。（证据：§15.6）
- [ ] **AC-INT-19**（unwanted）若某行 `credential_cipher` 密文被替换为其他连接的密文（AAD 不匹配），则系统应解密失败返回 503 指名 `credential_decrypt`，不产出任何明文。（证据：§15.2 AAD）
- [ ] **AC-INT-20**（ubiquitous）系统应保证加密模式凭据在 #42 测试、#27 查询执行、notifyWebhook 执行三个消费点端到端可用，且 bundle/draft/schema/openapi/日志/流程变量零密文零明文。（证据：§15.5）

### 15.8 工程量落账（相对「维持 env」倾向的增量，如实登记）

| 项 | 内容 | 量级 |
|---|---|---|
| 加密子系统 | `CredentialVault`（key 加载/fail-fast/encrypt/decrypt/双钥回退/AAD） + 单测（roundtrip/AAD/坏密文/钥缺失） | 新子系统 ≈ 一个执行器体量 |
| DDL | §15.2 Expand 2 语句 + 校验/回滚预案 | 小 |
| 端点 | #39/#40 凭据字段互斥校验 + `credentialSource` 回显 + #42 分流 | 小 |
| 执行链 | #27 三执行器 + notifyWebhook delegate + #42 探针的凭据解析改造（env/加密双模） | 中（触点多但语义单一） |
| runbook 脚本 | env→vault 迁移 + 主密钥轮换重加密（运维手工，幂等） | 中 |
| AC | +6（AC-INT-15..20） | — |

### 15.9 补签术语三行

```
[术语] 双轨凭据
[人话] 老连接继续用环境变量，新连接密码直接填进系统加密保存，两种都能用
[决定] 每行凭据单来源（CHECK 互斥）；写入二选一；迁移脚本可选不自动
[代价] 低：两条解析分支；换来存量部署零触碰升级

[术语] 写后不可读回
[人话] 密码填进去就再也看不见了——忘了只能重新填一个
[决定] credential 字段只写；API 面无任何明文/密文回读路径
[代价] 低：少一个「查看密码」便利；换来泄露面少一半
```

---

## 16. 实现注记（后端 贝洛奇，2026-12-17；实现批次登记，不改契约字段）

### 16.1 落点文件

| 契约面 | 落点 |
|---|---|
| §15 加密子系统 | `dimlu-core/.../common/vault/CredentialVault.java`（AES-256-GCM/JDK JCA 零新依赖；密文 `v1.<nonce_b64>.<ct_b64>`；AAD=tenant\|app\|connection；双钥窗口回退；主密钥缺失/非法启动 fail-fast 指名 + current_fp/previous_fp 指纹日志）+ `CredentialDecryptException`/`CredentialMissingException`（分类异常，不入错误码表） |
| §5.2 #38–42 | `connection/api/ConnectionController` + `connection/application/ConnectionService`（重名/互斥/形状 422、软删不复活、轮换重加密）+ `ConnectionTester`（postgres SELECT 1 / http HEAD；reason 五分类） |
| §6 权限点 16→18 | `RoleAuthorizer`：`connection:read` 三值 / `connection:manage` admin only（app 域，webhook:manage 先例） |
| §15.3 双轨解析 | `data/application/ConnectionCredentialResolver`（按 DB CHECK 单来源分流）；消费点 = #42 探针、#27 执行器（SqlTemplate/HttpQuery 改 `Supplier<String>` 惰性传凭据——解析点与既有 env 读取点逐字节同位，AC-INT-17 保序）、notifyWebhook delegate |
| §4 通知动作 | `flow/engine/FlowNotifyWebhookDelegate`（第 6 bean）+ `data/application/HttpOutboundClient`（出站域权威复用：allowlist/Redirect.NEVER/3s/响应 ≤64KB 丢弃） |
| §3/§4.2 TS 扩签 | `packages/runtime/flow/flow-model.ts`（NotifyWebhookStep；STEP_TYPES/BODY_STEP_TYPES 6→7）、`translate.ts`（DELEGATE_BEANS 5→6）、`validate-flows.ts`（flow.webhook.invalid；connectionId 形状 = 声明 id ∪ UUID）、`dimlu-core/src/main/resources/schema/flow-model.v0.1.json`（stepNotifyWebhook + $defs/connectionId，schemaVersion 0.1.0 不动） |
| §15.2 DDL | `dimlu-core/db/schema.sql`（credential_cipher 可空列 + ck_conn_cred_exclusive；**实现补全**：存量 ALTER 须先 `ALTER COLUMN credential_env DROP NOT NULL`，否则互斥 CHECK 不可满足——Expand-safe，已登记于 schema 注释） |
| §15.6 runbook | `dimlu-core/scripts/credentials/MigrateCredentialsEnvToVault.java` / `RotateCredentialsMasterKey.java`（Java 单文件源码直跑，`java -cp dimlu-core.jar:<postgresql-jdbc>`；密钥解析/AAD/格式与 CredentialVault 逐字同源，keyFp 对账；幂等）+ `docs/runbooks/credential-vault-runbook.md`（主密钥离线备份为部署前置步骤） |
| AC-INT-14 契约防漂移 | `docs/api/openapi.yaml`（#38–42 paths + Connection/ConnectionPage + permission 注记） |

### 16.2 at-most-once 的实现细化（§4.4 落地）

- 翻译器为 notifyWebhook 服务任务注入 `flowable:failedJobRetryTimeCycle=R0/PT0S`（作业级零重试）——压过 C3 §15 H 引擎默认 3 次作业重试，保证外部端点**恰好一次** POST（真库冒烟实测：失败端点 POST 计数 = 1）。
- 失败明细按 §4.4 认可的「C3 §5.5 既有链」：async 作业失败 → deadletter（`ACT_RU_DEADLETTER_JOB.exception_msg_` 持久化指名分类）+ 失败事务回滚（lastError 变量不落 ACT_HI）——**见 16.4 advisory A-2**。

### 16.3 测试与门禁（2026-12-17 实测）

- `mvn -o test`：292/292（基线 261 零回归 + 新增 31）；vitest flow 相关全过（含新增 9 条）；dimlu-compiler 74/74；`tsc --noEmit` 过。
- `gates_engineering.py --min-sev P0`：0/38；全量 P1 仅存量基线 + ConnectionController E04 同形态误报（Controller 只编排，Service 单语句写；AppController/FlowWebhookController 存量先例）；`check-rbac-single-point.py` OK。
- 真库隔离冒烟（qa-c5-pg/redis/rustfs 一次性容器，:55432-34，与共享栈零接触，验收后已清理 0 残留）：CRUD/权限二分/#42 探针/内联探测 422/软删二次 404/凭据零回显/#27 双轨/notifyWebhook 全链（成功 + 失败指名 + at-most-once 计数）/AAD 密文替换必败/轮换双钥窗口（重加密 2 行 + 幂等 0 行）/关窗后解密/env 存量零变化——见 `outputs/c5-acceptance/qa-c5-live.mjs`。

### 16.4 advisory 登记（跨契约集成差距，需架构师裁决，非本批擅改）

- **A-1（C5×C2）**：`dimlu:connections.queries.*.connectionId` 受 C2 `data-model.v0.1.json` `$defs/id`（letter 开头）约束，物理表连接（UUID）无法被 #27 查询声明引用——加密轨凭据经 #27 不可达（#42/notifyWebhook 同链路已实证）。冒烟已留证据（422 pattern）。候选：扩 C2 schema 增 connectionId 形状 / bundle 连接载体，回 C2 契约签发。
- **A-2（C5×C3）**：async delegate 失败 = 引擎作业 deadletter + `exception_msg_` 持久化指名，但 `run.state` 保持 running、lastError 变量随失败事务回滚不落 ACT_HI——「run 失败指名」在 #29/#30 面上的形态（state=failed）需平台级 deadletter→failed 收敛（C3 契约面）。notifyWebhook 的失败指名经 deadletter exception_msg_ 已可观测，不影响 at-most-once。
- **A-3（§15.2 DDL 补全）**：契约 DDL 缺 `ALTER COLUMN credential_env DROP NOT NULL`（互斥 CHECK 前置条件），实现注记补全（Expand-safe）。

### 16.5 架构师裁决（契约签发人 高见远，2026-12-17——活规格澄清，不改契约字段）

- **A-1 = (b) 登记差距，不扩 C2 schema**：
  - 判定：扩 C2 `data-model.v0.1.json`（connectionId 形状 = letter-id ∪ UUID）是对**已锁定 C2 契约**的跨批次变更 + TS golden 对拍同步链，而当前**零被阻塞消费者**——物理表连接的全部本批消费面（#42 测试、notifyWebhook 流程通知）已实证可用；页面查询引用自助连接缺起草面 UI（C6 连接选择器/数据后台才有）。能力缝纪律：无消费者不建实现，即使只是 schema 放宽。
  - 登记：物理表连接（含加密轨）当前消费面 = #42 + notifyWebhook；#27 查询声明引用物理表连接 = **显式差距**（422 pattern 为既有校验语义，非缺陷隐瞒）。
  - 触发条件（回 C2/C5 补签，加法兼容放宽，风险低）：C6 连接选择器落地，或第一个「页面查询引用物理表连接」的真实需求实证。
- **A-2 = (a) 平台级 deadletter→failed 收敛，登记 C3 后续批次（不并入本批）**：
  - 判定：run 停留 running 是**状态面谎言**——违背本契约 §4.4「失败 = run 失败指名」的诚实语义与全项目显式失败纪律，**文档化不能治愈状态面**，必须收敛而非永久登记差距。
  - 归属：收敛是 C3 域增量（后台扫描 job + run state 回写路径 + 扫描频率/幂等/租户注入），不属于本批收口范围（本批 292/292 已闭，不宜尾改跨域引擎行为）；排期与批次归属由主理人定，建议挂 C3 收敛/后续平台批次。
  - 过渡期口径（本批交付态，如实文档化）：#29/#30 语义 = 「notifyWebhook 失败 run 停留 running + `ACT_RU_DEADLETTER_JOB.exception_msg_` 存在 = 失败事实记录（指名分类）」；AC-INT-08「失败明细进 ACT_HI 步骤 + lastError」按活规格澄清登记为实现期差距——deadletter `exception_msg_` 为过渡期指名载体，收敛落地后恢复契约原语义（state=failed + lastError 可见）。
  - 不受影响面：at-most-once（16.2 已实证零重试）与失败指名可观测性（exception_msg_）在过渡期与收敛后均成立。

### 16.6 P2 观察登记（2026-12-28 补记，源自 `.workbuddy/HANDOFF.md:42`；全局评审 `architecture-review.md` F8）

> 此前四条观察仅存于一次性交接文档，随 HANDOFF 覆盖即丢失。现正式登记为 advisory（不影响已锁定契约字段），逐条给触发条件、归属与证据锚点。

| 编号 | 观察 / 事实 | 触发条件 | 归属与状态（2026-12-28） | 证据锚点 |
|---|---|---|---|---|
| O1 | `:param` 空格编码为 `+`（C2 N-5 继承） | 查询参数包含空格且下游按 `%20` 精确解析 | 开放（C2 契约域，待真实消费者触发）；不擅改 C2 已锁定契约 | `P4-SPEC-DATA.md` N-5、`HttpOutboundClient` 参数编码 |
| O2 | A-1 爆炸半径：非法 `connectionId` 拒绝整个 `queries` 块，而非仅拒绝指名 query | 同一 `dimlu:connections.queries` 中混入 UUID 连接与非法引用 | 开放（C2×C5 契约放宽时一并评审，按 §16.5 A-1 触发条件联动） | `P4-SPEC-INTEGRATION.md` §16.4 A-1、§16.5 A-1 |
| O3 | G03 基线债务：`translate.ts` 308 行 / `validate-flows.ts` 351 行（单文件复杂度） | 流程翻译/校验新增步骤或需扩展可维护性重构时 | 开放（C3 域技术债，非功能缺口）；按 G03 基线豁免留痕 | `packages/runtime/flow/translate.ts`、`packages/schema/validate-flows.ts` |
| O4 | release 空 `revisionId` 触发 NPE→500（C3 存量） | `POST /api/v1/apps/{appId}/releases` body 缺 `revisionId` | **已闭环（2026-12-28）**：`@NotNull + @Valid` 与 `ReleaseService.create` 服务层空值防御，返回 400 `VALIDATION_FAILED` | `ReleaseController.java`、`ReleaseService.java`、`ReleaseListApiTest.emptyRevisionIdReturns400Not500` |

- 关联：§16.4 A-2 已由 `ADR-0020` E-2 + A-2 收敛批（`57ec479`）闭环，真库断言见 `scripts/e2e/live-smoke.mjs`（`state=failed` + `lastError` + `at-most-once`）。
