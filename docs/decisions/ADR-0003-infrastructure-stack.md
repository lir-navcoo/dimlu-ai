# ADR-0003: 后端采用 Spring Cloud 技术栈、RustFS 对象存储、MyBatis-Plus 与服务端草稿

- 状态：已接受（2026-12-12 追认：本文件决策者字段已记「项目主理人（技术栈选型）」；四项调整已在 `pom.xml:16,29`、`docker-compose.yml`、MyBatis-Plus 依赖与服务端草稿链路落地。追认只推进状态，不改变任何决策内容；若主理人认为追认越权，可回退为「提议」）
- 日期：2026-11-29
- 部分取代：ADR-0002 中的「Spring Boot 单体框架表述」「MinIO 对象存储选型」「草稿在浏览器」
- 决策者：项目主理人（技术栈选型）
- 适用范围：Dimlu 后端服务的框架、依赖治理、对象存储、数据访问层与草稿持久化

**一句话结论：后端用 Spring Cloud 技术栈但渐进启用治理组件（初期单 JAR 部署，无注册中心），对象存储用 RustFS 替代 MinIO，ORM 用 MyBatis-Plus，草稿上服务端（浏览器不再存权威副本）。**

## 背景

ADR-0002 确立了 Java 后端 + 语义/状态分家的架构，并默认用 Spring Boot 单体、MinIO 存产物、草稿留在浏览器。项目主理人在复核技术栈时提出四项调整：

1. 框架要 Spring Cloud，但注册中心一类治理组件暂时不要，后续要能扩展。
2. 对象存储用 RustFS。
3. ORM 用 MyBatis-Plus。
4. 草稿也上服务端。

四项都成立，理由如下。Spring Cloud 是一套技术栈（依赖管理、模块化、后续可插拔的治理能力），不等于一上来就上注册中心/配置中心/网关服务；把技术栈先立住、治理组件按需开启，是可持续的演进路径。RustFS 是 Apache 2.0 的 S3 兼容对象存储，定位就是 MinIO 替代，契合 Dimlu 的 Apache-2.0 开源与私有化交付。MyBatis-Plus 在 Java 生态里对复杂查询与可控 SQL 的支持成熟，适合发布状态机与租户数据访问。草稿上服务端则解决多设备续写、浏览器清理丢数据与 SaaS 多租户权威存储的问题——这是 ADR-0002 留下待定项（草稿存储位置）的明确结论。

## 决定

### 1. 后端框架：Spring Cloud 技术栈，渐进启用治理组件

- 以 Spring Boot 为基础，引入 **Spring Cloud BOM** 做依赖版本统一管理（不是只引 Spring Boot）。
- 代码按有界上下文分包：控制面、发布状态机、流程、权限、规则、数据源代理、Outbox worker，模块间走显式接口与领域事件，为后续拆分留缝。
- **初期物理部署仍是单个 JAR**：不启用注册中心、配置中心、网关服务、熔断、分布式事务。网关只用 Nginx/Caddy 反向代理，配置用环境变量 + 单配置文件，`request_id` + 结构化日志贯穿。
- 后续按触发条件渐进开启治理组件（见下表），一次只开一件，不批量引入。

| 治理组件 | 触发条件 | 触发前替身 |
|---|---|---|
| 注册中心 Nacos/Eureka | 服务实例动态漂移、3+ 团队独立发布、不用 K8s 时 | Compose 服务名 / DNS / K8s Service |
| 配置中心 | 同一配置要在数十实例热更新，且改配置比发版频繁 | env / ConfigMap + 启动即校验 |
| 网关服务 Spring Cloud Gateway | 3+ 对外服务需统一鉴权/限流/版本 | Nginx/Caddy + 应用内中间件 |
| 熔断 Resilience4j/Sentinel | 3+ 跳跨服务且 P95 无法归因 | typed adapter 内显式超时 + 有限重试 |
| 分布式事务 Seata | 跨服务资金/库存一致性且 Outbox + 对账兜不住 | 本地事务 + Outbox |

纪律：Spring Cloud 依赖可以先上（BOM + 模块化），治理组件必须等触发条件。P1 阶段引入 Spring Cloud BOM 但不开任何治理组件，避免"技术栈先立住"变成"运维包袱先背上"。

### 2. 对象存储：RustFS 替代 MinIO

- RustFS（Apache 2.0、Rust 编写的 S3 兼容分布式对象存储）取代 ADR-0002 中的 MinIO，作为编译产物、上传资源、发布物 blob 的存储层。
- 通过 **S3 兼容 API** 访问，用标准 S3 客户端/AWS SDK，不绑定 RustFS 私有接口；`ObjectStorePort` 实现指向 RustFS，核心代码不感知具体产品。
- 私有化交付用单节点起步，后续多节点分布式；Docker/Helm/Operator 部署形态均有官方支持。
- **风险与验证要求**：RustFS 官方明确"S3 兼容但不等于全部 AWS S3 API"，依赖的操作必须逐项验证（bucket 创建、对象 PUT/GET/DELETE、multipart upload、presigned URL、版本控制、lifecycle）。P1 需先跑一次 capability 探测，不支持的操作显式失败，不静默降级。
- RustFS 容器以非 root 用户运行，数据卷目录需 UID 10001 权限；写入私有化交付文档。

### 3. 草稿持久化：上服务端

- 草稿的权威副本从浏览器 localStorage 迁到服务端（PostgreSQL + MyBatis-Plus），浏览器只保留临时编辑态与离线缓存。
- 这改变了 ADR-0002「草稿在浏览器」的假设：Draft 成为服务端领域对象，但**仍是未提交的工作副本**，不是状态机的正式状态。
- 状态机纪律不变：编辑器不本地模拟 Revision/Release/Pointer，只调用发布 API、只读状态回显。区别只是"工作副本存在哪"——现在存在服务端，带租户归属与版本。
- 约定：
  - 草稿保存走 `PUT /api/v1/apps/{appId}/draft`，带 `If-Match` 乐观锁（版本号），冲突返回 `REVISION_CONFLICT`，不静默覆盖。
  - 服务端按 `tenantId + appId + userId` 归属草稿，禁止跨租户/跨用户读取。
  - 自动保存节流（建议 2–5s 防抖 + 30s 兜底）； flush 成功才允许导航离开，失败留在原路由。
  - 浏览器 localStorage 降级为离线草稿缓存与崩溃恢复副本，不作为权威源；首次登录时把本地草稿上传合并到服务端，冲突时提示用户选择。
  - 私有化单机模式同样走服务端草稿（本地部署的 PostgreSQL），不再有"纯浏览器草稿"模式。

### 4. ORM：MyBatis-Plus

- 数据访问层用 MyBatis-Plus（MyBatis 增强），不用 JPA/Hibernate。
- 适用于发布状态机、Revision/Release/Pointer 持久化、租户业务数据与流程/规则表的查询。
- 约定：
  - 多租户强制走租户上下文注入，不信任前端传入的 `tenantId`；共享库启用行级过滤并有跨租户访问测试。
  - 发布状态机相关的写操作用乐观锁（版本号字段），配合幂等键。
  - SQL 变更纳入 Flyway/Liquibase 迁移管理（工具待定），禁止生产手工改表。
  - 复杂查询优先 XML mapper + 显式 SQL，避免隐式 N+1。

## 后果

**变容易的**
- Spring Cloud 技术栈先立住，后续拆服务时依赖版本、模块边界、调用契约已经就绪，是重构不是重写。
- RustFS 与 Dimlu 同为 Apache 2.0，私有化授权干净；S3 兼容让迁移和工具链复用成本最低。
- MyBatis-Plus 对复杂 SQL 与可控查询的支持，适合发布状态机和多租户数据访问。
- 草稿上服务端后，多设备续写、浏览器清理不丢数据、SaaS 租户隔离与审计都有了单一权威源，localStorage 不再是平台天花板。

**变困难的**
- 引入 Spring Cloud BOM 增加依赖面与版本对齐成本；若治理组件长期不启用，需定期审视是否有"为栈而栈"的依赖。
- RustFS 相对年轻，社区规模小于 MinIO；S3 API 差异需要能力探测与验证矩阵，这部分工作量要计入 P1。
- MyBatis-Plus 需维护 XML mapper 与实体映射，相比 JPA 的代码量更大，但换来 SQL 可控性。
- 草稿上服务端意味着每次编辑都依赖网络：必须设计防抖保存、离线缓存、乐观锁冲突提示与崩溃恢复，否则弱网体验会明显下降。

## 关联决策

- ADR-0002：Java 后端架构（语义权威留 TS、状态与引擎权威留 Java）——本 ADR 调整框架、存储、ORM 与草稿位置，不推翻架构分家。
- ADR-0001：已被 ADR-0002 取代，保留为演进记录。
- `docs/routing-plan.md`：路由级边界不受本 ADR 影响。
- Flowable / Casbin / Drools 选型沿用 ADR-0002；流程引擎最终选型（Flowable vs Camunda 7）仍待主理人拍板。

## 状态勘误（2026-12-28 补记，不修改原文）

- **回退口作废**：状态行「若主理人认为追认越权，可回退为『提议』」依据 `ADR-0020-review-errata-20261220.md` F3 勘误登记为文本残留；本 ADR 已接受状态确定，不设回退口。
- **下游已落定**：末行「流程引擎最终选型仍待主理人拍板」已由 ADR-0016 落定为 Flowable 7.1.0（版本锚定见 ADR-0007）；框架与依赖版本以 ADR-0007 为准。
