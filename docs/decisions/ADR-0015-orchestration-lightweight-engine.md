# ADR-0015: C3 自动化流程采用自研轻量声明式引擎，Flowable 适配域延后（部分取代 ADR-0002 §8/§9）

- 状态：被 ADR-0016 取代（初版草案未获主理人采纳，未进入已接受状态；2026-12-15 主理人裁定引擎形态=Flowable BPMN，取舍论证由 P4-SPEC-ORCHESTRATION §2.1 承接）
- 日期：2026-12-15
- 决策者：首席架构师 高见远
- 适用范围：C3 逻辑编排的引擎形态、流程定义的版本化归属、执行基建（队列/调度）与既有已拍板约束的关系

## 背景

P4 批次 4 要补齐 C3 逻辑编排（gap-synthesis §三：触发器+动作链+条件分支，PM 判定「平台 vs 框架」分水岭）。执行位置的第一分叉已由 C2 分面原则给出解法：流程是**声明**（触发器+白名单动作），TS 权威校验声明合法性（编译期→node sidecar），Java 机械执行已校验声明（运行期）——「语义权威在 TS」与「服务端执行」不再冲突，前提是流程不承载用户代码。

但引擎形态仍有一个必须现在裁定的分叉。ADR-0002 §8 曾选型 Flowable（BPMN 2.0 + 自带 job executor）、§9 规定流程定义为独立版本化资产、不进 Release bundle、releaseKey→deploymentId 绑定。该决策早于 P1 bundle 签名架构与 C2/C9 建立的 `extensions` 扩展位先例。四股力量迫使重评：

1. **消费者错配**：MVP 的 C3 场景是「数据变更→动作链」自动化。BPMN 的核心增量（人工任务/会签/补偿/事件子流程）在 MVP 无消费者；引入 Flowable 即背上 ACT_* 十余张表、job executor 线程池与历史表归档（ADR-0002 自己登记的运维负担）。
2. **语义权威**：流程合法性校验（引用存在性、条件形状、结构约束）若落在 Flowable/BPMN 侧即打破 P3 复刻禁令；若 TS 校验再翻译 BPMN 则多一套无消费者的翻译层。
3. **足迹**：6 组件无 MQ 是 ADR-0003 已拍板约束。Flowable 自带 job executor 虽非 MQ，但表足迹与运维面实质扩张，需要新 ADR 打破约束才能启用。
4. **版本一致性**：C2（`dimlu:dataModels`）与 C9（`dimlu:extensions`）已确立「声明进 extensions 随 bundle 签名」先例。流程定义若独立实体化（ADR-0002 §9 原文），流程与页面/数据模型的版本将不同源，pointer 切换无法整批生效/下线。

同时，执行基建在 6 组件足迹内已有既定解：ADR-0002 部署形态明确「MVP 不引 Kafka/RabbitMQ，Outbox relay 轮询 PG 足够」——PG `SKIP LOCKED` 队列表 + JVM 内 `@Scheduled` 是该裁定的直接落地，且 Windows 宿主现实下 schtasks 只适合宿主级运维任务（备份先例，deployment §12.1），不适合随发布状态机变化的应用级调度。

## 决策

我们将 C3 自动化流程采用**自研轻量声明式引擎**：流程 = JSON 声明（`extensions["dimlu:flows"]`，随 bundle 签名）+ 进程内解释器逐步调用既有执行器（C2 的 DataRowService/DataQueryService/SqlTemplateExecutor/HttpQueryExecutor）+ `flow_runs` 表（outbox 入队、SKIP LOCKED 认领、重试/死信/执行历史一体）+ JVM 内分钟级 tick 调度。零新增依赖、零新增组件、零新增数据库对象之外的基建。

本 ADR 对既有决策的三处处理：

1. **部分取代 ADR-0002 §8**：MVP 自动化流程不引入 Flowable。Flowable 的适配域（人工审批、会签、BPMN 补偿、事件子流程）**延后不推翻**——出现「人工审批/多角色流转」需求（与 C4 RBAC 联动）时，新建 ADR 重评引入方式；届时本批的流程声明可向 BPMN 翻译（线性链+条件门是 BPMN 序列图的子集），不构成返工。
2. **部分取代 ADR-0002 §9**：自动化流程定义**进** Release bundle（`dimlu:flows` 扩展位），随签名不可变；pointer 切换即整批部署/下线。§9 的 `releaseKey→deploymentId` 绑定映射与 Outbox `release.activated` 部署事件在本架构下无消费者（运行期从 active bundle 派生生效流程集），不实现。「流程执行状态/运行历史永不进 bundle」边界维持不变（与业务数据行同款边界）。
3. **确认无 MQ 路径**：队列用 `flow_runs` 表 + `FOR UPDATE SKIP LOCKED`（同库事务、与业务写入原子入队），调度用 JVM 内 `@Scheduled`（单实例假设，多实例触发条件登记于 Spec §5.1）。**不触碰 ADR-0003 的 6 组件足迹**，不需要打破「无 MQ」约束的新 ADR。

流程声明不承载用户代码（动作白名单封闭，无 JS/脚本步骤）是本决策的前提条件——该前提失效时本 ADR 与分面原则一并失效，须重开架构评审（登记于 Spec §12「永久不做」）。

## 后果

**变容易的**
- 零新依赖、零新组件、单表基建：MVP 工程量与消费者规模匹配；运维足迹与 C7/C2/C9 交付后状态完全一致。
- 分面原则在编排域闭环验证：TS 校验声明、Java 机械执行，无第二语义权威，复刻禁令零触碰。
- 流程与页面/数据模型同版本：pointer 切换整批生效/下线，版本可审计不可抵赖（签名覆盖）。
- 失败语义可控：重试/死信/执行历史一张表闭口；历史即审计，无第二审计面。

**变困难的**
- 表达力上限：无循环/并行/子流程/人工任务——超出「行变更→查→改」级自动化的场景须回签契约扩步（forEach/外部写均有触发条件登记）。
- 重放语义：run 级重放无步骤断点，createRow 重放可能产生重复行（诚实登记，缓解=条件判重）；步骤断点续跑需第二张状态表，MVP 不做。
- 若未来引入 Flowable，本批声明需一次性翻译为 BPMN（子集关系成立但翻译器本身是新增面）。
- 调度单实例假设：水平扩容前须补调度仲裁（ShedLock/advisory lock，触发条件已登记）。

**引出的新决策**
- C5 集成批次：Webhook 触发器的无会话入站安全面（匿名端点/滥用防护/重放幂等）。
- C4 RBAC 落地 + 人工审批需求出现时：Flowable 引入方式新 ADR（取代或修订本 ADR）。
- 多实例部署时：调度仲裁机制裁决（ShedLock vs PG advisory lock）。

## 备选方案

| 方案 | 为什么没选 |
|---|---|
| Flowable BPMN（ADR-0002 §8 原选型） | MVP 消费者错配（自动化≠审批流）；ACT_* 足迹 + 历史归档运维负担无对应收益；流程合法性校验落 BPMN 侧撞复刻禁令、TS→BPMN 翻译层无消费者；定义形态与 extensions 生态割裂。延后重评，不永久排除 |
| node sidecar 执行流程解释器 | sidecar 契约是无状态编译门禁（P3 §5.1），无 DB/凭据/租户上下文；流程执行三者全需，引入即扩散故障域（C2 §5.1 方案 C 同款否决） |
| schtasks 宿主调度 | 流程定义随 bundle 签名、随 pointer 切换——schtasks 注册表成为签名外第二调度权威，漂移不可审计；每发布一次需同步改宿主任务，运维语义断裂。schtasks 领域=宿主级运维任务（备份先例不变） |
| pg_cron / 数据库层调度 | 新增数据库扩展=变相新组件足迹；调度逻辑应随应用版本走，不沉到数据库层 |
| Spring Integration / Quartz | Quartz 引入新表与配置面，换来的触发能力（cron 表达式全量）远超 MVP 需要（intervalMinutes/dailyAt 二选一够用）；Spring Integration 是集成总线不是流程引擎，错配 |

> **不可变**：已接受后不得修改本文件；改变主意请新建 ADR 并标注「取代」。

## 关联决策（2026-12-28 勘误补记，不修改原文）

- 被 **ADR-0016 取代**（初版草案未获主理人采纳，未进入已接受状态）；引擎形态与取舍论证由 `P4-SPEC-ORCHESTRATION.md` §2.1 及 ADR-0016 承接。
- 上游：ADR-0002 §8/§9（Flowable 原始选型与独立版本化流程定义）；本文件曾提议部分取代该两节，随 ADR-0016 采纳而作废。
