# ADR-0002: 接纳 Java 后端，语义权威留 TS、状态与引擎权威留 Java

- 状态：已接受（2026-12-12 追认：用户明确偏好 Java 生态已记入 ADR-0001 状态行；本 ADR 的语义/状态分家已在 `P1-SPEC.md §5/§6` 与后端实现落地。追认只推进状态，不改变任何决策内容；若主理人认为追认越权，可回退为「提议」）
- 日期：2026-11-29
- 取代：ADR-0001（后端不采用 Spring Cloud，采用 TypeScript 模块化单体）
- 决策者：首席架构师 高见远
- 适用范围：Dimlu 服务端（控制面、运行面、发布协议、流程引擎、权限与规则引擎）

**一句话结论：Java 前提下的最优架构是「TS 独占编译与渲染权威、Java 独占发布状态机与引擎副作用，中间用内容寻址产物和 capability 契约解耦」。编译/渲染留在 TS，编排/副作用留在 Java。**

## 背景与反转原因

ADR-0001 基于「前后端同一语言、契约只有一份实现」的建议，结论是采用 TypeScript 单体。项目主理人提出不同意见：Java 生态的流程/规则/权限引擎（Flowable、Drools、jcasbin）成熟度与集成成本明显更优。经复核，该理由成立——这些引擎的成熟度、社区与企业接受度确实不是一个量级，尤其 Flowable 的嵌入式部署与业务数据同库事务能力，恰好命中 Dimlu 私有化与一致性的核心需求。因此本 ADR 取代 ADR-0001。

反转后要守住的核心风险仍是「双实现漂移」，但诊断后发现问题可以精确切分，不需要把整套系统翻译成 Java。

## 关键诊断：两件事，两种归属

| 对象 | 性质 | 唯一实现归属 |
|---|---|---|
| Schema 语义校验 / compiler | 语义实现，细节极多（默认值、引用解析、类型收窄） | **TS 唯一权威**，Java 不重写 |
| Draft→Revision→Release→Pointer | 事务状态，不是语义 | **Java 唯一实现**，编辑器不复制 |

状态机无漂移风险的纪律：Draft 是未提交的工作副本，不是状态机的一个状态；编辑器只调用发布 API、只读状态回显，绝不在本地模拟 Revision/Release/Pointer 流转。（草稿的存储位置由 ADR-0003 改为服务端，此处只约束状态机职责边界。）

## 决定

1. **编译产物是唯一真相**：`CompiledBundle = { ir, schemaHash, compilerVersion, diagnosticsDigest, capabilities:[{descriptorKey, providerKey, version}], signature }`，key 为规范 JSON 的 sha256，内容寻址存 RustFS（S3 兼容，见 ADR-0003）。Java 的 Revision/Release 只是指向不可变 blob 的指针集合，**Java 从不解释 IR 内容**。
2. **服务端权威校验但不重写**：发布时 Java 调 Node 侧 `POST /internal/compile`，跑同一个 npm 包 `@dimlu/compiler`（版本由 bundle 的 `compilerVersion` 决定，私有化镜像内置 npm 缓存）。客户端编译只做即时反馈，服务端编译是发布门禁。
3. **完整性校验不等于语义重实现**：Java 只验 hash/签名、compilerVersion 白名单、diagnosticsDigest 无 error 级诊断。篡改客户端绕不过门禁，因为服务端自己重编译。
4. **golden corpus 兜底**：CI 对 200+ fixture schema 跑 compiler 固定 IR digest，发布门禁断言 digest 匹配；漂移在合并前暴露。
5. **发布幂等**：`POST /api/v1/releases` 带 Idempotency-Key + 唯一索引；Pointer 切换用乐观锁 + Outbox 事件。
6. **前后端按部署边界分离，应用运行在浏览器**：应用页面是标准客户端渲染，IR 解释、页面动作链求值、React 渲染全部在浏览器运行时的前端包内，Node 进程不承担应用渲染（无 SSR 需求，不把运行职责塞进服务端）。Java 后端负责数据源代理（连接、事务、租户注入、凭据）、流程任务、规则求值、Outbox 与对外副作用。控制面全部在 Java（认证、租户、策略、发布状态机、Artifact 注册、capability 绑定、审计、所有写操作）。运行面只认已激活 Pointer 指向的 Release，不可变、可缓存。
   - 材料统一原则：`ComponentContract` / `ActionContract` / `MaterialMetadata` 是单一数据源，编辑器物料面板、浏览器运行时渲染、Java 侧 action provider 都引用同一份 descriptor 和同一产物哈希。实现可分处运行，但契约与产物不复制。
7. **跨语言契约只有一种消息**：TS 运行面 → Java 运行面发 capability descriptor 定义的 typed `ActionRequest`（descriptorKey / providerKey / version / input / tenantId / idempotencyKey / releaseKey）；Java 执行结果写 Outbox，TS 轮询或 SSE 取回刷新页面。对外仍是语言无关的 REST + OpenAPI 3.0，路径带 `/api/v1`。
8. **流程引擎选 Flowable**：Apache 2.0、嵌入式 Spring Boot starter、BPMN 2.0 + DMN 内置，与业务数据共用 DataSource 和事务管理器，任务完成 + 业务写入 + Outbox 一条 `@Transactional` 原子提交。否决 Camunda 8（Zeebe 集群 + Operate/Tasklist + OpenSearch 运维足迹重、无共享事务、企业版授权对私有化不友好）；Camunda 7 为次选但已进维护期；Activiti 活跃度低。
9. **流程与发布的关系**：流程定义是独立版本化资产，不塞进 Release bundle；Release 持有 `releaseKey → deploymentId` 绑定映射。Pointer 切换时 Outbox 发 `release.activated`，监听器激活对应流程部署。绝不轮询 Flowable history 表当集成总线，用引擎的 TaskListener / ExecutionListener 在引擎事务内写 Outbox，`FOR UPDATE SKIP LOCKED` 消费 + 幂等键保证恰好一次效果。
10. **权限与规则**：认证用 Spring Security（JWT 15min + refresh httpOnly，租户从 token claim 注入）；粗粒度授权用 Spring Security 注解，细粒度用 jcasbin（model/policy 存 DB，Java 运行面执行 action 时做 PDP 决策，数据源代理注入行级条件）。MVP 不引入 Keycloak 作 Authorization Server，保留为企业 SSO 的可选 OIDC provider。规则先留 `RuleProvider` 接口；简单决策表用 Flowable DMN，复杂前向链才上 Drools，且按 Release 绑定规则集 key+version，IR 只引用不内嵌。MVP 没有真实规则需求时只留接口不引入 Drools 依赖。

## 部署形态

Docker Compose 起步，2 个应用容器 + 4 个基础设施，不上消息中间件：

- `dimlu-core`：Spring Boot 单体 JAR，含控制面、Java 侧运行能力（数据源代理、流程、规则、权限、Outbox worker），同一 DataSource
- `dimlu-compiler`：Node.js，无状态服务端编译门禁，跑与前端同一份 `@dimlu/compiler`；不渲染页面、不连业务库
- PostgreSQL：业务 / 流程 / 规则 / Outbox 同库（事务一致性的物理基础）
- Redis：指针缓存、幂等键、Outbox 去重、refresh token、轻量队列
- RustFS：内容寻址的编译产物与上传资源（S3 兼容；可移植单元：迁移 = 搬 bucket + PG 快照）
- Nginx：托管浏览器前端静态资源，`/api/**` → core，`/internal/compile` → compiler（仅内网可达）

应用页面由 Nginx 直接下发的浏览器前端包运行，不经过任何服务端渲染进程。

刻意不做：MVP 不引 Kafka/RabbitMQ（Outbox relay 轮询 PG + Redis Streams 足够，Flowable 自带 job executor）；不引 Keycloak（可选 profile）。所有引擎 Apache 2.0，私有化授权干净。

运维侧结论：Java 方案可达生产就绪 Silver 基线，代价集中在内存（约为 Node 方案的 2–3 倍）和冷启动（8–20s），可控。必须守住：配置 fail-fast（缺失配置启动即退出）、回滚到达 health 静止、Flowable 历史表治理（定期归档）、统一 traceId 贯穿前端与 JVM、镜像与前端 dist 用同一 git SHA 打标。

## 前置投入判断（微前端与 Spring Cloud）

| 事项 | 现在前置做的 | 现在不做的 | 触发条件 |
|---|---|---|---|
| 材料与契约 | 单一数据源的物料契约、编译产物哈希、capability descriptor | 各端复制一套物料定义 | 无，属于地基 |
| 微前端 | 路由级边界按 appId 前置 + mode 划分（详见 `docs/routing-plan.md`）：`/:appId/{editor,admin}/*`、`/:appId/{workbench,preview}/*`、`/admin/*` 三类 shell；模块包边界、发布协议 artifact ID、统一设计系统与鉴权上下文 | 远程加载模块、组件级微前端、物料独立发布 | Release API 稳定一个版本周期；多个团队独立发布；有版本化 host protocol 与独立错误边界 |
| Spring Cloud | Spring Cloud BOM 管依赖 + 有界上下文分包 + 显式模块接口 + request_id 贯穿；初期单 JAR，不启用治理组件（见 ADR-0003） | 注册中心、配置中心、网关服务、熔断、分布式事务 | 3+ 团队各自 on-call 独立发布；某模块资源曲线差 10 倍；硬故障隔离或客户强制 Nacos/Eureka |

前置做契约和边界，后期拆分是重构；前置做运行时架构，后期是背着分布式包袱迭代。材料统一恰好属于"契约"而非"运行时"——所以它现在就该统一，而不是等到微前端或微服务阶段。

## 后果

**变容易的**
- 流程 / 规则 / 权限用 Java 成熟引擎，业务数据、流程状态、Outbox 同库同事务，一致性天然成立
- 私有化客户对 Java 栈接受度高，运维体系成熟
- 语义仍只有一份实现（TS compiler），注入 Java 不会造成校验漂移
- 状态机只有一份实现（Java），编辑器不复制

**变困难的**
- 失去前后端同构的语言红利；多一份 JS↔Java 的 IR/Action 契约要维护
- 多一个部署单元（render），运行路径多一跳网络
- JVM 内存占用与冷启动高于 Node；单进程 CPU 密集任务仍需显式并发上限与 worker 隔离
- 私有化交付要写 JVM 参数、GC、JDK 版本、离线镜像获取等文档

**引出的新决策**
- ADR-0003：控制面与运行面模块接口契约与超时预算
- ADR-0004：多租户边界与 SaaS/私有化共用代码策略
- ADR-0005：流程引擎执行隔离策略（进程内 vs 独立服务）
- 流程引擎最终确认：Flowable（推荐）vs Camunda 7（团队已有积累时）——需主理人拍板，代价不可逆

## 关联决策

- 取代 ADR-0001；本 ADR 不推翻其余已定路线：模块化单体、稳定发布协议、暂不做全量微前端、控制面与运行面分离、capability descriptor/provider 分离。草稿位置由 ADR-0003 改为服务端。

> 本文件为决策记录。状态改为「已接受」后不得修改；改变主意请新建 ADR 并标注取代关系。

## 关联决策与状态勘误（2026-12-28 补记，不修改原文）

- `## 关联决策` 已见上文；补充下游：ADR-0003（技术栈）、ADR-0007（BOM 版本锚定）、ADR-0016（Flowable 引擎取代 §8/§9 的流程定义形态）、ADR-0017（RBAC/多租户边界）。
- **回退口作废**：状态行「若主理人认为追认越权，可回退为『提议』」依据 `ADR-0020-review-errata-20261220.md` F3 勘误登记为文本残留；截至 2026-12-28 主理人未行使回退，且 `P1-SPEC.md`、`ADR-0009` 与全量实现均以本 ADR「已接受」为前提，状态确定且不可回退。
- **ADR-0004 双预留作废**：`:83` 预留的「ADR-0004 多租户边界」由 ADR-0017 与 TenantContext 实现覆盖，不再补号（见 ADR-0007 §关联决策）。
