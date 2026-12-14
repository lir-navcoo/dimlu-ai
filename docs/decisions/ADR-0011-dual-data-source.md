# ADR-0011: C2 双数据源——存储形态与查询执行位置

- 状态：已接受（主理人 2026-12-14 签字；四项全按倾向签定）——随 `docs/specs/P4-SPEC-DATA.md` 同批锁定
- 日期：2026-12-14
- 决策者：首席架构师（契约签发）；主理人评审（用户过目 3 项见 Spec §14）
- 适用范围：Dimlu 自建业务数据模型、外部连接、运行时查询执行、与发布链/TS 语义权威的边界

## 背景

差距分析拍板流派 C（Budibase 式混合：自建表 + 外部连接）。现状：`ApplicationSchema.transport` 是 schema 一等公民，但 `src/data-transports.ts` 的 `demo.peopleQuery` 是 setTimeout 模拟数据；表单提交的业务数据无处可存，闭环停在「页面渲染一致」而非「业务可用」。同时既有不动约束：bundle 不可变+签名（P1 §5/§6.4）、TS 语义权威唯一+Java 禁复刻（ADR-0002/P3 §5.4）、每表 tenant_id + 无迁移工具（P1 §3/§8.3）、C7 已锁定的开放面与凭据模型（不重复造限流/凭据体系）。许可证门禁：Budibase/ToolJet GPL 家族只能读设计禁搬代码。

## 决定

1. **模型定义走 ApplicationSchema 扩展位**：`extensions['dimlu:dataModels']` / `['dimlu:connections']`，新增专用 `data-model.v0.1.json`（draft-07 子集），不改 `schemaVersion=0.1.0`、不新增顶层字段——存量 draft/release/bundle 零兼容负担，模型定义随 bundle 冻结。
2. **自建存储 = 通用 JSONB 行表 `data_rows`**（tenant_id/app_id/model_id/data/version/deleted_at + GIN 索引），不做每模型动态 DDL（模型随 draft 可变 → DDL 破坏不可变/回滚/备份，且无迁移工具）。触发条件：单模型 >100 万行或 P95 >500ms 且 GIN 无解时回签。
3. **外部连接声明 = `data_connections` 表 + env 凭据引用**：凭据只存环境变量名（`credential_env`，pattern 约束），值永不入 DB 明文/schema/bundle/日志；凭据使用需可逆，C7 API Key 的 sha256 单向模式不适用；加密列方案无消费者，不引入。查询定义：自建声明式、外部 Postgres 只读参数化 SQL 模板（`:param` 绑定、禁 `${}`/多语句/DDL/DML、parser 白名单）、HTTP GET + host allowlist（默认全拒）。
4. **执行位置 = 服务端 Java（第一分叉定案）**：CRUD + 统一查询端点 #22–27 在服务端执行；浏览器 transport adapter 调 API，schema/dataSources 声明不变。**否决逻辑进 bundle**（凭据泄露 + SSRF/注入不可控 + bundle 是渲染快照不是数据代理）**与否决 node sidecar 执行数据查询**（sidecar 职责是编译门禁，无 DB/凭据，扩散故障域）。
5. **TS 语义权威与服务端执行按面切分**：编译期校验（模型/连接/查询引用解析、issue code）走 TS→node sidecar；运行期执行与注入防护走 Java（参数绑定、allowlist、超时）。Java 不复刻 validate.ts 规则——执行期传输安全 ≠ schema 语义校验的第二权威。
6. **生命周期边界**：模型/连接/查询声明进 draft/revision/release/bundle 随签名不可变；凭据值与业务数据行永不进 bundle；写入校验只认当前 active release 的模型定义（草稿态模型不接收业务写入）；历史 release 按自身 bundle 快照解析模型。
7. **双模式**：`DIMLU_C2_DATA_MODE=demo`（默认，现有 transports 逐字节不变）|`platform`（adapter 调服务端查询）；非法值启动失败指名字段。数据 API 不纳入 C7 开放面（key 态调用 404）。
8. **安全基线**：tenant+app 双隔离（TENANT_TABLES 注入）、参数绑定+allowlist、查询超时逐层递减（5s/3s）、1000 行上限 + 分页 ≤100 + 字段体积上限；行级权限/RBAC 不做（C4 后续），公网化或多角色共享时回签。

## 后果

- **变容易的**：业务数据有落点，表单提交闭环可用；连已有库/API 无需先迁数据；页面与模型同版本发布；凭据治理无新密钥域；存量部署 default demo 零行为变化。
- **变困难的**：新增两表、6+1 端点与三执行器（model/sql/http）；通用 JSONB 的索引/约束弱于物理列（GIN + 白名单表达式索引按需补）；模型演进只能加字段不能改 type/id（用新 model id）；SQL 模板执行面引入注入/SSRF 风险，靠参数绑定+allowlist+超时封住；env 凭据要求运维逐连接配置（无 UI 自助添加）。
- **引出的新决策**：C6 数据后台/报表/导入导出后续批次；行级权限与 C4 RBAC 联动；外部写（mutation→外部）需 outbox/对账后回签；动态 DDL 触发条件已达时重评。

## 备选方案

| 方案 | 为什么没选 |
|---|---|
| 每模型一动态物理表 | 模型随 draft 可变，DDL 破坏不可变/回滚/备份；无迁移工具；通用表+索引足够 MVP |
| 逻辑进 bundle（浏览器直连） | 凭据泄露、SSRF/注入不可控、bundle 角色错配、改连接要重发版 |
| node sidecar 跑查询 | 打破 P3「无状态、无 DB/凭据」契约，故障域扩散 |
| 凭据加密列/secret manager | 需主密钥治理+轮换+re-encrypt，MVP 无消费者；env 引用已够 |
| sha256 存凭据（复用 C7 API Key 模式） | 凭据使用必须可逆，单向哈希不可用（与 refresh token 同款逻辑） |
| 纯声明式查询（禁 SQL 模板） | 连已有库必须有表达力；注入面由参数绑定+白名单封住，收益大于风险 |
| 业务数据行进 bundle | MB–GB 高频可变 vs 不可变签名快照，角色错配 |
| 行级权限本批做 | RBAC 未做，无角色可裁；tenant+app 隔离对 MVP 足够 |
| 数据 API 纳入 C7 开放面 | C7 开放面 14 端点已锁定；数据面用户态先跑通，暴露需独立拍板 |

## 关联决策

- ADR-0002 / P3 §5.4：语义权威唯一在 TS，Java 禁复刻；本 ADR 决定 5 按「编译期 TS / 运行期 Java」切面，不制造第二权威。
- P1-SPEC §5/§6.4：bundle 不可变+签名；本 ADR 决定 6 把数据行排除在签名链外、模型定义留在链内。
- ADR-0003 / P1-SPEC §3/§8.3：无迁移工具、tenant_id 全表；本 ADR 决定 2 的通用表零 DDL。
- P4-SPEC-OPENAPI（ADR-0010）：C7 凭据/限流/开放面已锁定；本 ADR 决定 7 的数据 API 不纳入其开放面，凭据模式按面别选择（env 引用 vs sha256）。
- 契约文件：`docs/specs/P4-SPEC-DATA.md`（双数据源/执行位置/CL 边界唯一签发处）。
