# ADR-0016: C3 流程引擎引入嵌入式 Flowable 7.1.0，取代 ADR-0015（不引入 MQ，语义权威经 JSON 单一可编辑面保住）

- 状态：已接受（主理人 2026-12-15 签字；引擎 Flowable/触发器含 Webhook/动作含 forEach/历史 30 天/旧版跑完/本批出图编辑器/Webhook secret 档位/B 设计确认/D–H 知会）
- 日期：2026-12-15
- 取代：ADR-0015（该 ADR 未进入已接受状态即被取代）
- 部分恢复：ADR-0002 §8（Flowable 选型）与 §9（releaseKey→deploymentId 部署映射）
- 决策者：项目主理人（引擎形态拍板）；本 ADR 由首席架构师 高见远 按裁定值落地登记
- 适用范围：C3 逻辑编排的引擎形态、流程定义的版本化归属、执行基建与既有已拍板约束的关系

## 背景

P4 批次 4 补齐 C3 逻辑编排。架构师初版草案（ADR-0015）倾向自研轻量声明式引擎，三项理由否决 Flowable：①消费者错配（MVP 是自动化不是审批流，ACT_* 足迹无对应收益）；②语义权威分裂风险（Flowable 执行 BPMN，校验权威看似回到 Java）；③与 extensions 生态割裂（BPMN 定义形态与 C2/C9「声明进 bundle」先例相撞）。

主理人在代价如实呈报的前提下**裁定采纳 Flowable**（#1 引擎形态=Flowable BPMN），并同步裁定：触发器含 Webhook、历史保留 30 天、动作含 forEach 循环。本 ADR 记录按裁定值落地后的架构形态，以及初版两项核心关切在 Flowable 语境下的化解方式——**化解失败即本 ADR 不成立**，须回退重议。

## 决策

1. **我们将引入嵌入式 Flowable 7.1.0**（`flowable-spring-boot-starter`，Apache-2.0，Jakarta 系，与现栈 Spring Boot 3.5.14/Java 21 兼容——pom 已核实），作为单 JAR 内嵌引擎，与业务共享 DataSource 与事务管理器。Flowable 6.x（javax 系）与现栈不兼容，版本锚定唯一。
2. **不引入 MQ**：Flowable 内嵌 async executor 用引擎自有 `ACT_RU_JOB` 表 + 进程内线程池轮询 DB（ADR-0002「Outbox relay 轮询 PG 足够」的同族裁定）。Flowable 是嵌入式库、非新部署单元——**ADR-0003 的 6 组件足迹裁定不破、无需新 ADR 打破**。代价显式登记：+约 17 张 ACT_* 引擎表、JVM 内存估 +150–300MB、版本升级耦合引擎表 schema（升级=新 ADR）。
3. **语义权威不分裂的架构前提（初版关切②的化解）**：用户可编辑面**只有 JSON 声明**（`extensions["dimlu:flows"]`，随 bundle 签名）；BPMN 2.0 XML 是 TS 翻译器（node sidecar 执行）的确定性编译产物，用户不可见不可编辑；部署前经 `bpmnHash`（翻译产物 sha256）内容寻址比对。红线改写为三条可执行判据：①Java 侧不得出现任何 `flow.*` 平台 issue code 的产生逻辑；②引擎不得接收任何非 TS 翻译产物的 BPMN 部署；③动作 delegate 白名单封闭（5 个平台 Spring bean，无按名解析用户代码的路径）。Flowable 部署时的 BPMN 2.0 结构校验是引擎内部基础设施（性质同 PG 校验 SQL 语法），不算平台规则复刻。
4. **流程定义归属调和（初版关切③的化解 + ADR-0002 §9 部分恢复）**：定义源（JSON 声明 + `bpmnHash`）进 bundle 随签名冻结（C2/C9 先例）；引擎部署物（BPMN）是运行期派生物，激活时部署并落 `flow_deployments` 台账（releaseKey→deploymentId 映射恢复）。ADR-0002 §9 的 Outbox `release.activated` 事件以部署器直调方式兑现，不引入独立事件面。
5. **范围按裁定值扩**：触发器 4 类（data.changed 同事务原子启动 / scheduled 走引擎原生 timer start event / manual 用户态 / **webhook 独立入站安全域**——secret sha256 单向 + 时序安全比较 + 30/min/hook 限流 + 64KB 载荷上限，secret 治理复用 ADR-0010 凭据先例；HMAC/IP allowlist 登记为后续放开项）；动作 6 类（+forEach 顺序多实例，行数上限 100、超限显式失败、禁嵌套）；执行历史用 Flowable 原生 `ACT_HI_*`（audit 级），**30 天**自动清理，不建 `flow_runs` 第二张历史表。作者面（2026-12-15 裁定 B 补签）：本批交付**最小流程图编辑器**（Spec §3.5）——可视化编辑 JSON 声明（`@xyflow/react@12.x`，MIT），声明数据单一权威在 draft JSON，编辑器前端零翻译逻辑，TS→BPMN 翻译链与三判据不变。
6. **租户隔离的显式偏差**：ACT_* 引擎表不在 `TenantLineConfig.TENANT_TABLES`（引擎自管 schema，E17 纪律的登记偏差）——隔离由「全部引擎访问经 `FlowRunAccessService` 单点、强制注入 TenantContext.tenantId」保证，绕过单点为 P0 缺陷。

## 后果

**变容易的**
- 审批/会签/定时/重试等引擎级能力**在场**：C4 RBAC 联动后人工审批场景可增量开通，无需二次引擎引入。
- data.changed 同事务原子启动（引擎共享事务管理器）——无需 outbox 队列表，无丢触发/重触发。
- 定时调度、重试退避、历史记录全部引擎原生，自研面收窄到「翻译器 + delegate + 部署器 + webhook 域」。
- 历史即审计（ACT_HI_* audit 级），无双源漂移。

**变困难的**
- 资源代价：+17 张表、内存 +150–300MB、DB 连接池高峰抢占——页面渲染链路不经过引擎（核心链路零耦合），但部署文档须登记 heap 建议值。
- 升级耦合：Flowable 版本升级是持久化格式升级，锁 7.1.0，升级走新 ADR。
- 新增 TS 翻译层：JSON→BPMN 确定性翻译是平台语义的扩展（TS 权威的合法辖区），但翻译器本身是要维护的编译组件，需 golden 对拍防漂移。
- Webhook 是永久新增的无会话入站面：限流/载荷上限/secret 轮换要长期运维。
- 初版轻量方案与 Flowable 方案之间的**回退是重写级**（执行基建不同构）——本决策对引擎形态的不可逆程度高于初版，已向用户如实呈报。

**引出的新决策**
- C4 RBAC 落地 + 审批需求出现时：人工任务/会签扩签新 ADR（引擎能力已在场，为增量而非引入）。
- 多实例部署时：触发与历史清理复核（§5.1 触发条件）。
- forEach/并行/子流程等引擎语义扩签时：回 P4-SPEC-ORCHESTRATION 扩 step 白名单（翻译器同步扩展）。

## 备选方案

| 方案 | 为什么没选 |
|---|---|
| 自研轻量声明式引擎（ADR-0015） | 主理人裁定未采纳（2026-12-15，代价知情后仍选 Flowable）。其论证保留于 Spec §2.1 作历史登记 |
| MQ 解耦引擎（外置 Flowable/Zeebe 型） | 无消费者且破 ADR-0003 足迹；嵌入式引擎 + 共享事务是 ADR-0002 §8 的原始收益点 |
| Camunda 7 / 8 | ADR-0002 已裁定：Camunda 7 进维护期、Camunda 8 集群足迹重且授权不友好 |
| JSON 声明 + Flowable 但允许原始 BPMN 编辑 | 打破「JSON 单一可编辑面」，语义权威分裂（判据②失效）。永久不做除非重开架构评审 |
| Flowable 原生 UEL 表达式做条件 | 服务端任意表达式执行面（沙箱问题）；平台谓词走白名单 delegate |

> **不可变**：已接受后不得修改本文件；改变主意请新建 ADR 并标注「取代」。

## 关联决策（2026-12-28 勘误补记，不修改原文）

- 取代 **ADR-0015**（自研轻量声明式引擎）；沿用 ADR-0002 §8/§9 的 Flowable 选型方向，修订流程定义入 bundle 的签名形态。
- 上游：ADR-0002（语义权威留 TS）、ADR-0005（bundle 签名密钥）、ADR-0007（Flowable 7.1.0 版本锚定）、ADR-0009（Node 编译 sidecar 为无状态翻译门禁）。
- 下游：ADR-0018（C5 出站通知 at-most-once）、ADR-0022（`bundle.flowHashes[flowId]` 契约勘误，`flow_deployments.bpmn_hash` 映射口径）；契约全文 = `docs/specs/P4-SPEC-ORCHESTRATION.md`。
