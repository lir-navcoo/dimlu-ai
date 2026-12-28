# 低代码平台竞品能力矩阵

调研人：产品经理许清楚（mvp-dev-expert-team-pm）｜日期：2026-12-13｜任务来源：dimlu-gap-analysis 团队

## 0. 调研口径

- **目的**：为 Dimlu（自建低代码平台）找对标平台与能力差距，产出"共性核心能力清单"（必须补齐候选）与"差异化亮点"（选做参考）。
- **方法**：联网检索（官网/官方文档/定价页/源码仓库页），以**功能存在性为主，不深评体验与性能**。
- **覆盖**：10 个平台，国内外各 5。开源平台（amis、Appsmith、Budibase、ToolJet）可对照源码能力；国内 SaaS 平台以官方文档为准。
- **证据分级**：结论后括注来源类型；标注 `[未核实]` 的项为检索未获得一手证据，**不得**直接采信。
- **已知偏差**：轻流 vs 简道云对比数据来自轻流官网文章（存在自评偏差）；Budibase 许可证以 ToolJet 对比文章口径为准，未直接查源仓库。
- **反证检索说明**：本矩阵为能力存在性盘点，不存在单一"主结论"可被推翻；各平台的"强/成熟"评级若与官方定价页矛盾（即该能力仅在付费档提供），已在矩阵内注明。

## 1. 平台简介

| 平台 | 定位 | 开源 | 部署形态 | 来源 |
|------|------|------|----------|------|
| 钉钉宜搭 | 阿里/钉钉系企业低代码，表单+流程+门户，5 大核心编排能力（页面/业务模型/业务流程/服务/数据分析） | 否 | SaaS（钉钉工作台），另有 SaaS 工厂 ISV 分发；独立私有化方案未核实 | docs.aliwork.com；aliyun.com/product/yida；open.dingtalk.com（2026-12-13） |
| 简道云 | 帆软旗下零代码平台，IDC 2025H1 中国零代码市场第一（35.2%），表单驱动 | 否 | SaaS 五档（免费至旗舰）；独享版私有部署 | fsjdy.com/dj；m.jiandaoyun.com（2026-12-13） |
| 明道云 HAP | APaaS/超级应用平台，工作表+工作流+插件架构，强调私有部署 | 否（核心闭源） | SaaS；私有部署 Docker Compose/K8s、微服务、纯内网部署 | m.mingdao.com/hap/feature；blog.mingdao.com（2026-12-13） |
| 轻流 | AI 无代码，五大引擎（表单/流程/报表/数据/自动化），面向制造与多部门企业 | 否 | SaaS；私有化部署、信创适配 | qingflow.com；news.qingflow.com（2026-12-13） |
| 腾讯微搭 WeDa | 拖拽式低代码，深度绑定微信/企微/小程序生态，基于腾讯云开发 | 否 | 腾讯云 SaaS，云开发环境承载（静态托管+云函数+数据库） | docs.cloudbase.net/lowcode/cloudbase；cloud.tencent.com/document/product/1301（2026-12-13） |
| 百度 amis | 低代码**前端框架**（非平台）：JSON 配置驱动渲染，120+ 组件，百度内部 5 万+ 页面 | 是 | 前端库，嵌入任意系统；无自带后端 | aisuda.bce.baidu.com/amis；GitHub ~18.4k star（2026-12-13） |
| Retool | 面向开发者的内部工具 IDE，连接已有数据库/API 快速建管理面板与工作流 | 否 | Cloud；Self-host（VPC/本地） | retool.com/pricing；retool.com/enterprise（2026-12-13） |
| Appsmith | 开源低代码应用平台，拖拽 widget + 全量 JS 定制 | 是（Apache 2.0） | Cloud；Self-host（Docker/K8s）；air-gap 为 Enterprise 付费项 | appsmith.com；docs.appsmith.com（2026-12-13） |
| Budibase | 开源内部工具+工作流平台，内置数据库，一键从数据生成应用 | 是（整体 GPLv3；分包：builder AGPL-3.0、server GPL-3.0、client MPL-2.0、pro 包 BSL，2026-12-13 已核实官方 LICENSE） | Cloud；Self-host Docker/K8s，支持 air-gap | budibase.com；docs.budibase.com；github.com/Budibase/budibase/blob/master/LICENSE（2026-12-13） |
| ToolJet | 开源 AI 原生内部工具构建器，100+ 数据源，可视化 + React 源码双模式 | 是（AGPL-3.0） | Cloud；Self-host（免费档起） | tooljet.com；docs.tooljet.com（2026-12-13） |

## 2. 能力矩阵（平台 × 维度）

评级：无 / 基础 / 成熟 / 强。评级依据功能存在性+官方宣称深度，非实测。

| 维度 | 宜搭 | 简道云 | 明道云 | 轻流 | 微搭 | amis | Retool | Appsmith | Budibase | ToolJet |
|------|------|--------|--------|------|------|------|--------|----------|----------|---------|
| 1. 表单/数据建模 | 强（业务模型编排、关联表单、数据联动） | 强（子表单、聚合表、跨表联动） | 强（工作表+关联+27+ 数据库同步 ETL） | 成熟（20+ 字段、多表关联、跨应用引用） | 成熟（自建数据模型+外部数据源+MySQL） | 基础（仅前端 schema，无建模） | 成熟（不建库、连接已有库；内置 Postgres + database editor） | 基础（纯连接外部数据源，无内置建模） | 成熟（内置 BudibaseDB + 外接库） | 成熟（内置 ToolJet Database，底层真实 PostgreSQL） |
| 2. 页面/UI 构建 | 成熟（拖拽+门户+页面 JS） | 成熟（表单视图为主，自由页面较弱） | 成熟（自定义页面自由编排） | 成熟（页面引擎，AI 生成页面） | 强（拖拽组件库+一页多端） | 强（120+ 组件，JSON 全量描述，无限嵌套） | 强（IDE 式画布+全代码插手） | 强（45+ widgets + JS/HTML/CSS 自定义） | 成熟（40+ 组件，数据一键生成 UI） | 成熟（Visual Builder + React Builder 源码双模式） |
| 3. 逻辑编排 | 强（流程审批+集成自动化+定时） | 强（BPMN 式引擎：条件/并行分支、子流程、定时） | 强（工作流+JS/Python 代码块，流程有版本可回退） | 成熟（流程引擎+自动化+AI 智能体） | 成熟（工作流+事件动作+云函数） | 基础（事件动作+表达式，无流程引擎） | 成熟（Workflows，JS/Python） | 成熟（JS Workflows，Business/Enterprise 档） | 成熟（Automation：触发器/动作/分支/循环） | 成熟（可视化节点画布 Workflows，self-host 免费档含） |
| 4. 权限与协作 | 强（分层分级+钉钉组织架构打通） | 强（表单权限精细化；行级经视图实现） | 强（RBAC 细到记录与字段，外部门户） | 成熟（角色/组织/数据行三层管控） | 成熟（页面/按钮/数据源行·列权限） | 无（框架层不含） | 成熟（RBAC+数据级权限，Business+ 档） | 成熟（标准角色免费；自定义权限付费档） | 成熟（custom RBAC） | 成熟（权限细到 query/resource） |
| 5. 集成能力 | 强（50+ 连接器+自定义连接器+75+ OpenAPI） | 成熟（API/Webhook/SSO/插件市场） | 强（2800+ API 库、27+ 数据库双向同步、可视化 ETL） | 成熟（OpenAPI/Webhook/Q-Linker 连接中心） | 成熟（外部数据源+云函数+腾讯生态） | 基础（API 适配器，REST/GraphQL） | 强（任意 DB/API/LLM/向量库） | 强（24+ 原生连接器+任意 REST/GraphQL） | 成熟（外接库/REST/CSV/内置库） | 强（100+ 数据源） |
| 6. 发布与分发 | 成熟（钉钉工作台分发、ISV SaaS 工厂、酷应用） | 成熟（外部用户填报/微信链接/钉钉企微飞书集成） | 成熟（外部门户、多端、应用共享底座） | 成熟（企微/钉钉/飞书/小程序多端） | 强（小程序/H5/PC 一页多端，多小程序闭环管理） | 基础（产物为前端页面，分发自理） | 强（embed、外部用户门户、白标、多环境发布） | 成熟（云/自托管部署，分支自动部署） | 成熟（SPA 直发、embed、自托管） | 成熟（版本与发布管理、环境、白标） |
| 7. 数据管理（报表/导入导出/备份） | 强（报表+DataV 大屏） | 强（仪表盘/透视表/聚合表/导入导出） | 成熟（统计图表/仪表盘） | 成熟（10+ 报表类型） | 基础（数据管理后台，BI 弱） | 基础（CRUD 导出 Excel、图表组件，无持久化） | 成熟（database editor UI、仪表盘场景） | 基础（图表 widget，无内置库） | 成熟（内置库+备份） | 成熟（内置库表格化编辑） |
| 8. 安全与治理 | 强（三级等保、全局水印、审计、专属域名） | 成熟（SSO；审计日志未核实；独享版私有部署） | 成熟（等保三级、审计日志在底座、百余私有化参数） | 成熟（私有化+信创；SSO 细节未核实） | 基础（云开发环境隔离；SSO 未核实） | 无（不适用） | 强（SSO/SCIM、audit logs、environments+schema migration、secrets 管理，部分仅 Enterprise） | 成熟（SAML/OIDC/SCIM、audit logs、air-gap 均付费档） | 成熟（SSO/SAML/audit/备份、ISO 27001、air-gap） | 成熟（SSO、audit、super admin、SOC 2；多档付费） |
| 9. 开发者体验（API/SDK/扩展） | 成熟（OpenAPI 75+、页面 JS、自定义组件） | 基础（开放平台+自建插件；SDK 未核实） | 强（8 类插件架构+JSSDK+JS/Py 代码块） | 基础（OpenAPI/Webhook；SDK 未核实） | 成熟（云函数、自定义组件、APIs、开放源码模式未核实） | 强（Renderer 扩展+插件系统+React/Vue 混合开发） | 强（JS/Py/SQL、Modules、Platform API、自定义组件） | 强（JS IDE、Git 全档、自定义 widget、JS 库导入） | 成熟（插件、Public API、JS 扩展） | 强（JS/Py、自定义组件、Marketplace、MCP server、React 源码） |

## 3. 共性核心能力清单（"必须补齐"候选）

以下 9 项为 **10/10 或 9/10 平台具备且达到"基础以上"** 的能力（amis 作为纯前端框架豁免平台级维度）。它们构成低代码平台的事实基线，Dimlu 缺任何一项都应进入补齐路线评估。

| # | 共性核心能力 | 覆盖度 | 备注 |
|---|-------------|--------|------|
| C1 | 可视化拖拽页面搭建 + 内置组件库 | 10/10（amis 以 JSON schema 等价覆盖） | 全行业最低门槛共识 |
| C2 | 数据模型/数据表（自建或连接），含字段类型与关联 | 10/10 | 表单流派自建建模；Retool 类连接已有库 |
| C3 | 逻辑编排（流程引擎或自动化工作流：触发器+动作+条件） | 10/10 | 平台级必备；amis 仅到事件动作层 |
| C4 | RBAC 权限体系（角色→应用/页面/数据） | 10/10 | 企业级分水岭；行级/字段级为竞争性差异 |
| C5 | 外部集成（REST API + Webhook，或连接器体系） | 10/10 | 无集成 = 数据孤岛 |
| C6 | 数据管理后台（列表视图、筛选、导入导出） | 10/10 | 使用侧最低需求 |
| C7 | OpenAPI / 开放接口 | 9/10（amis 不适用） | 平台自身数据可被程序读写 |
| C8 | 应用发布 + 分发（多端或嵌入） | 10/10 | 形态各异（多端/门户/嵌入/自托管） |
| C9 | 代码逃生舱（JS 自定义逻辑或自定义组件） | 10/10 | 国内 SaaS 也全部提供；纯拖拽上限不足 |

次一级共性（7/10 左右）：**模板市场**（宜搭/简道云/微搭/Budibase/ToolJet/明道云有；amis/Retool 无）、**报表仪表盘**（amis/微搭/Appsmith 弱）。

## 4. 差异化亮点（"选做"参考）

| 平台 | 亮点 | 参考价值 |
|------|------|----------|
| 明道云 | 8 类型插件架构（视图/控件/工作流节点/数据源 Connector 等均可插）；27+ 数据库双向同步+可视化 ETL；流程有版本可回退 | 插件化扩展路线；流程版本化值得直接跟进 |
| 微搭 | 小程序全闭环：注册-授权-开发-预览-提交审核-发布；一页多端 | 若 Dimlu 需触达 C 端/微信侧 |
| 宜搭 | 钉钉组织架构/审批/待办深度打通；SaaS 工厂（ISV 二次分发自建应用） | 组织内分发模式参考 |
| amis | 纯 JSON schema 渲染引擎，120+ 组件，Renderer 注册机制，可与 React 混合 | **开源可对照源码**，Dimlu 渲染层 schema 设计的直接参照物 |
| Retool | 企业治理三件套：environments + schema migration、audit logs、Git source control（branch 编辑） | 多环境/治理是商业化必备演进方向 |
| Budibase | 从已有数据一键生成应用 UI；air-gap 部署；ISO 27001 | 快速冷启动体验；政府/合规客户 |
| ToolJet | MCP server：让 Claude Code/Codex/Cursor 用开发者自身权限建应用；Visual/React 双构建器 | AI 时代开发者体验新范式 |
| 简道云 | 企业互联 16 种跨组织协作方式；外部用户填报（游客/微信） | B2B 外部协作场景 |
| Appsmith | Apache 2.0 宽松许可（对比 AGPL/GPL）；全档 Git 集成 | 开源许可对自建方的采用门槛影响 |
| 轻流 | Q-Linker 连接中心；信创/国产化适配 | 国内政企合规路线 |

## 5. 对 Dimlu 的三条初步含义（待架构师验证）

1. **流派选择先于补齐顺序**：国内表单流派（宜搭/简道云/轻流）重心是"表单+流程+权限+报表"，UI 自由度弱；Retool 类是"连接已有数据库的 IDE"，无自建建模。两者补齐路径完全不同。Dimlu 的 schema 编辑器形态（页面/物料/发布快照）介于两者之间，需先定对标流派再排路线。
2. **C3 逻辑编排是最可能的整体缺口**：矩阵显示所有平台级产品都有流程/自动化引擎，而 amis 这类纯框架只能到事件动作层。若 Dimlu 目前只有页面级事件，缺工作流引擎（触发器/定时/分支/回退），这是与"平台"定位差距最大的一格。
3. **可直接对照的开源**（许可分级见 §7）：amis（schema 渲染）、Budibase（JSON 定义→SPA 运行时，`packages/client` 结构与 Dimlu 的 Release/bundle 快照模式同构）、ToolJet（工作流节点画布）。补齐设计不必从零发明。
4. **同构性修正**（架构师高见远 2026-12-13 复核）：Budibase client 与 Dimlu bundle 渲染层同构，但 Budibase client 是带数据的（直连内置库 CRUD），Dimlu bundle 是纯渲染快照——差异恰好印证 C2/C5 缺口，读它的**数据绑定协议**比看渲染更有价值。amis 的真正参照点是 schema 版本演进兼容策略；它无服务端校验，Dimlu 的深度门禁是强项，勿反向退化。版本回退缺口比矩阵初判小一格：Dimlu 应用层已有 release 不可变 + pointer 可切 + releases 列表 API，缺 UI 与流程定义级版本化。

## 6. 未核实项汇总（防止误用）

- 宜搭独立私有化部署方案（现有证据仅 SaaS/ISV 模式）
- 简道云审计日志、轻流/微搭的 SSO 细节、轻流 SDK
- 微搭自定义组件的开放源码模式细节
- ~~Budibase 许可证~~ **已核实**（2026-12-13，官方 LICENSE）：整体 GPLv3；builder=AGPL-3.0、server=GPL-3.0、client=MPL-2.0、pro 包=BSL（生产使用受限，4 年后转 GPLv3）。详见 §7。

## 7. 开源对照许可证门禁（2026-12-13 核实，对照工作前置硬约束）

Dimlu 为 Apache-2.0 项目，与三个开源对象的代码可复用边界：

| 开源项目 | 许可证（官方 LICENSE/README 口径） | Dimlu 允许的深度 |
|----------|----------------------------------|------------------|
| amis（Apache-2.0） | 宽松许可 | 可读、可复用代码（保留版权声明），无传染风险 |
| Budibase | 整体 GPLv3：builder AGPL-3.0、server GPL-3.0、client MPL-2.0、pro 包 BSL | **只能读设计，禁止搬代码**。GPL/AGPL 有传染性；"参考重写"需保持代码表达不构成派生。client 包为 MPL-2.0（文件级 copyleft），理论上可有限复用但需法务确认后方可触碰；pro 包（BSL）生产使用受限，不碰 |
| ToolJet | AGPL-3.0（MCP server 部分为 MIT） | **只能读设计，禁止搬代码**；MCP server 的 MIT 部分可复用（保留声明） |

执行纪律：读源码产出的应是**架构理解与设计参照**（协议、接口、演进策略），不是代码片段。搬运前逐个走合规确认。
