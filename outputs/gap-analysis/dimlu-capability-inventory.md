# Dimlu 现有能力面盘点（竞品交叉前的内部底稿）

- 日期：2026-12-14
- 作者：首席架构师 高见远
- 性质：**只读盘点**，不改任何源码 / 契约 / 门禁。信息源：`docs/specs/P1-SPEC.md`（权威契约）、`P2-SPEC.md`、`P2-SPEC-JWT.md`、`P3-SPEC-NODECOMPILE.md`、`docs/decisions/ADR-0001~0009`、`PROJECT_STATE.md`、`.workbuddy/HANDOFF.md`、代码目录（`dimlu-core/`、`src/`、`packages/`、`dimlu-compiler/`）。
- 当前事实基线：P1+P2（批次1/2）+P3 已交付，本机 Docker 6 组件部署运行中（JWT 真认证、node 编译门禁已启用）；生产放行曾 NO-GO 后四项缺口闭合，Go/No-Go 签字归用户。
- 深度自评口径：**已成熟**（契约+实现+QA 证据闭环）/ **部分**（有实现但有登记限制或单侧证据）/ **占位**（契约留痕、实现明确不做）/ **未做**（无契约无实现）。

---

## 1. 表单 / 数据建模

### 已有能力（证据）
- 物料契约体系：`src/materials/index.ts` 导出 `extendedMaterials`（29 个 React 物料）与 `extendedContracts`（契约集，不含渲染器）——表单类物料含 `ui.form`、`ui.radioGroup`、`ui.checkboxGroup`、`ui.fieldArray`、`ui.date`、`ui.time`、`ui.slider`、`ui.cascader`、`ui.upload`、`ui.rate`、`ui.colorPicker` 等。
- Schema 权威：`packages/schema/schema.ts` → 构建期导出 `public/schema/application.v0.1.json`（draft-07），前端 AJV 8 即时校验（`validateApplication`）+ 服务端 structural 门禁共用同一份文件（P1-SPEC §6.1，sha256 对拍）。
- 数据源/查询声明：`Registry['transports']` 机制 + `src/data-transports.ts`（含 `demo.peopleQuery`、records/purchase transports）；schema 内有 `sharedDataSources`、`dependencies` 声明与版本约束。
- 表单规则深度校验：P3 后服务端可执行引用解析 / 表达式编译 / 类型收窄三类规则（`P3-SPEC §3`，issue 码表含 `form.binding`、`field.type`、`rule.type/range/format`），golden 对拍 46/46 与前端逐字一致。
- 深度自评：**部分偏成熟**。表单建模本身成熟（物料+契约+双向校验闭环）；**真实数据面薄弱**——transports 目前是前端注册的演示实现（`demo.peopleQuery` 为 setTimeout 模拟数据），无服务端数据源代理、无真实数据库连接。

### 明确不做（引用不做章节）
- 数据源代理：P1-SPEC §1.2「代理要处理连接、租户注入、凭据，与最小闭环无关」。
- 服务端数据存储/业务数据 CRUD：schema 里只有应用文档，没有业务数据表。

### 占位项
- P3-SPEC §2.3：irFormat 不引入 `application-plan@1`（IR 下沉无消费者）；capability provider 无实现。

---

## 2. 页面 / UI 构建

### 已有能力（证据）
- 拖拽画布：`src/editor/Canvas.tsx`、`CanvasViewport.tsx`、`CanvasMarquee.ts`、`CanvasResize.tsx`、`DragDrop.tsx`、`drag-alignment.tsx`、`hit-test.ts`、`geometry.ts`、`coordinates.ts`——选区/缩放/对齐/命中测试齐全。
- 物料类型清单（29 个）：容器 5（container/layout/form/card/divider/tabs/tabPanel）、输入 12+（radio/checkbox/date/time/rate/slider/colorPicker/cascader/upload/fieldArray…）、数据展示 6（image/link/descriptions/list/table/pagination）、反馈 4（dialog/drawer/alert/loading）、富文本 2（richText 编辑态/richTextDisplay 只读态）。
- 代码模式：Monaco 编辑器（依赖治理：Monaco 0.57.0 + DOMPurify 3.5.1 隔离修复，#91–#94 已合入）+ 页面代码模式（#98–#102 验收局部 PASS）；`src/code/compiler.ts` 用 sucrase 3.35.1 编译 page actionCode。
- 页面管理：`PageManagementHome.tsx`、`PagePanel.tsx`、`PageLifecyclePanel.tsx`、`PageSettingsPanel.tsx`；多页面 + entryPageId + 移动预览（`MobilePreview.tsx`/`MobilePreviewDialog.tsx`）。
- 辅助编辑能力：剪贴板（ClipboardMenu/clipboard-operation）、片段（FragmentPanel）、组件树（ComponentTree）、引用路径（ReferencePaths 系）、键盘创作（keyboard-authoring）、author-guard/author-escape。
- 深度自评：**已成熟（编辑器侧）**。这是 Dimlu 当前最厚的能力域，QA 证据链最全（首屏 LCP 壳 633ms、可访问性、对比度、G01/G08 门禁均有实测记录）。

### 明确不做
- 微前端远程加载 / qiankun / module-federation（P1-SPEC §1.2，触发条件未满足）。
- SSR（ADR-0002：浏览器 CSR）；移动端真机兼容（P1-SPEC §8.6：iOS Safari / 微信 X5 / 低端安卓**明确不支持/未验证**，仅桌面 Chrome 158 / Edge 159 实测）。

### 占位项
- 无（本域无明显占位；移动预览是真渲染而非占位）。

---

## 3. 逻辑编排

### 已有能力（证据）
- 页面动作：page actionCode（TS 源码）经 `packages/runtime/page-actions.ts` + sucrase 编译（`src/code/compiler.ts`），编辑器内 `ActionPanel.tsx`、`NodeLogicPanel.tsx`、`EventReferencePaths.tsx` 支撑事件绑定与动作引用。
- 应用方法：`packages/runtime/application-methods.ts`（`withApplicationMethods`），issue 码 `method.compile`/`method.id`。
- 事件绑定：`Registry` 契约含事件名/插槽校验（`event.unknown`、`slot.unknown`、`slot.param`），P3 深度门禁在服务端强制执行。
- 状态与计算：state/scope 引用解析（`state.missing`、`scope.missing`）、计算函数契约（`computed.missing`）、值绑定表达式编译（`expression.invalid`）。
- 深度自评：**部分**。脚本级编排（表达式+动作代码+事件）已成熟且服务端可验；**流程引擎为零**。

### 明确不做
- Flowable / Camunda 流程引擎（P1-SPEC §1.2；PROJECT_STATE「已定决策」标注 Flowable 为最终选型但不在 P1）。
- Drools / 规则引擎（ADR-0002 只留 `RuleProvider` 接口）。

### 占位项
- `capability/` 模块：仅 `CapabilityDescriptor.java` + `CapabilityResolverPort.java`（注释「P1 无消费者，仅留接口不实现，G12」）；`CompiledBundle.capabilities` 恒为 `[]`。**descriptor 无真实 action、无消费者——纯占位。**

---

## 4. 权限与协作

### 已有能力（证据）
- JWT 双 token（已实现且已部署）：`P2-SPEC-JWT.md` 契约锁定 + ADR-0008；login/refresh/logout 三端点、access HS256 15min Bearer 内存、refresh 不透明 7d HttpOnly Cookie、重用检测全家吊销（REQUIRES_NEW 独立事务修复）、bcrypt cost 12、账号锁定 5 次/15min。`auth.mode` 双模式（env/jwt），**部署已切 jwt 真认证**（HANDOFF：dimlu-core:local + 6/6 healthy）。
- 租户隔离（代码层完备）：每表第一列 `tenant_id`、`TenantLineInnerInterceptor` 统一注入、复合唯一索引/复合外键带 tenant_id、越权统一 404（AC-16/AC-JWT-10）；跨租户隔离实测（evidence `e2e97-cross-tenant`）。
- env 注入模式（P1 遗产）：`DIMLU_P1_TENANT_ID/USER_ID`，P3 移除 env 模式（退役路径已签）。
- 深度自评：认证/隔离**已成熟**；授权模型只有「租户隔离」一层，无用户级权限。

### 明确不做
- RBAC / 角色 / 权限点（P1-SPEC §1.2 + P2-SPEC-JWT §13：只有认证，授权=租户隔离）。
- 注册端点 / 密码找回 / 用户管理 UI / MFA / IP 限流 / access 黑名单 / JWT kid 环（P2-SPEC-JWT §13 全部显式不做，解除条件已登记）。
- 多人同时编辑同一草稿的合并（P1-SPEC §1.2：无 schema 级 merge 语义，只做「冲突+用户选择」）。
- **多人协作：完全没有**（无 CRDT/OT、无 presence、无评论）。draft 的 `UNIQUE(tenant_id, app_id, user_id)` 是一人一稿模型。

### 占位项
- routing-plan 中 `login` 曾为占位，P2 已转正（不再占位）。

---

## 5. 集成

### 已有能力（证据）
- transport 声明机制：schema 内 `dependencies` 声明 transport 及版本（`transport.missing`、`dependency.version`/`undeclared` 深度校验）；前端注册表 `src/data-transports.ts` + 演示实现。
- 深度自评：**部分（仅契约层）**。transport 是 schema 级一等公民且服务端可验，但**没有真实外部集成**：无外部数据源连接、无 Webhook、无消息队列、无第三方 API 对接、无 OpenAPI 对外输出。

### 明确不做
- Outbox / 消息中间件（P1-SPEC §1.2：无对外副作用需要可靠投递；RustFS 孤儿 blob 用 GC 脚本）。
- 数据源代理（§1.2）。

### 占位项
- P2-SPEC-JWT §8.3：JWT kid 环/RS256 显式否决，触发条件「第三方服务需验证 dimlu 签发 token」留痕。

---

## 6. 发布与分发

### 已有能力（证据）
- 全链状态机：Draft → Revision（不可变快照）→ Release（内容寻址 bundle）→ Pointer（唯一可变状态），禁止转换表防「顺手加一行」（P1-SPEC §5）。
- bundle 签名链路完整：HMAC-SHA256 + key_id、签名密钥轮换（accepted 双密钥、引用计数退役、启动覆盖检查）、泄露处置流程（ADR-0005 / P1-SPEC §6.4，AC-28 真 HTTP 轮换 E2E 47 步 PASS）。
- 内容寻址：`bundle_key = sha256(canonical(bundlePayload))`，`CanonicalJson` Java 唯一实现 + 前端 golden fixture 对拍。
- Redis bundle 缓存：`bundle:{tenant_id}:{bundle_key}`，HIT/回源双路径验签，坏值精确删 key 降级直读（#107a/b，P95 9.088ms 实测）。
- 列表 API：`GET /apps`、`GET /apps/{id}/releases` 分页（P2 批次 1，`{items,total,page,limit,hasMore}` 契约）。
- 蓝绿：模拟过（#65 蓝绿 Runbook 两槽健康/切流/回滚实跑），未部署生产。
- 深度自评：**已成熟（MVP 内）**。发布链是全项目契约最密、验收证据最厚的域（幂等键、乐观锁、签名轮换、fail-closed、缓存降级全部实测）。

### 明确不做
- 删除已激活 Release/bundle 的 DELETE 端点（历史不可变）。
- 因密钥轮换原地重签历史 Release（§6.4.5，审批迁移流程例外）。

### 占位项
- **历史版本回放 UI / releases 列表 UI 页 / 应用级预览：P4 占位**（routing-plan；P2 已交 API 但 UI 无消费者，缝表显式标注）。
- 蓝绿/多实例生产部署：方案在档，未上生产。

---

## 7. 数据管理

### 已有能力（证据）
- 应用目录服务端化（P2 批次 1）：复用 app 表 + version 列（ADR-0006），`GET/PATCH/DELETE /apps` + 一次性迁移编排（S1–S7 判定矩阵、per-entry tombstone、脏 id 规范化 `app-<sha256 前 8>`、并发自愈），Contract（本地目录废弃）≥7 天观察后单独发布。
- 导入导出：**导出已删**（2026-12-13 主理人拍板提前移除 Editor `dimlu-application.json` 导出与 ProjectMenu `dimlu-project-recovery.txt`，P2-SPEC §5.3 契约注记）；**导入保留**（`POST /draft/import` 幂等 + 三选一冲突 UI）。
- 备份恢复：`scripts/restore/` + AC-25 演练多次通过（最新 RPO=3.422s / RTO=14.566s，隔离栈真跑）；GC 脚本（孤儿 bundle、过期 refresh token）。
- 深度自评：**部分**。应用元数据/草稿/发布物管理成熟；**无业务数据管理**（应用运行时产生的表单数据没有存储层）；导出能力被主动砍掉是能力面的净收缩。

### 明确不做
- 数据库迁移工具（主理人拍板：表结构稳定前手动 DDL + 登记，schema.sql/seed-users.sql 模式）。
- 双写过渡（本地目录与服务端并行写）。

### 占位项
- Contract 两处待执行：本地目录 record 废弃（≥7 天）、env 认证模式移除（P3）。

---

## 8. 安全治理

### 已有能力（证据）
- 认证：JWT 双 token 全链（见域 4）。
- bundle 防伪：服务端唯一验签边界、签名与 kid 跨字段一致性断言、浏览器不持密钥（P1-SPEC §6.4.2）。
- 编译门禁双模式：structural（shape 子集）/ node（深度三类规则），fail-closed 降级实证（停 compiler→冻结/发布 503→草稿 200→重启恢复）。
- 部署 6 组件拓扑：nginx → dimlu-core + postgres + redis + rustfs + dimlu-compiler（9100 仅内网，`/internal/**` 不暴露），凭据 CSPRNG 入 gitignore 的 .env。
- 备份演练：RPO/RTO 达标（≤300s/≤1800s）。
- 依赖治理：npm 侧 0 漏洞（DOMPurify 3.5.1）、Tomcat 10.1.59 闭全部 OSV；残留 spring-web 6.2.18 两条 OSV（标注）。
- 工程门禁：38 条 E/G 门禁、P0 零命中基线多轮复跑（#103：485 纳入、P0=0）。
- 深度自评：**已成熟（内网口径）**。安全基线按「内网起步」设计；公网化所需的 IP 限流/开放注册防护全部未做（解除条件已签）。

### 明确不做
- IP 限流、MFA、验证码（内网威胁模型不需要，公网化时回签）。
- 登录页 rate limiter（账号锁定替代）。

### 占位项
- 无（残留风险均为「显式登记接受」，非占位）。

---

## 9. 开发者体验

### 已有能力（证据）
- bundle 对外分发格式：`CompiledBundle` 结构契约化（bundleVersion/irFormat/ir/schemaHash/compilerVersion/diagnostics/key_id/signature 九字段，P1-SPEC §6.4），`GET /releases/{no}/bundle` 带 Cache-Control，可被外部消费（签名防伪）。
- API 开放面：15 条 `/api/v1` 端点 + 3 条 auth 端点 + 2 条内部端点，统一 `{code,data,message,requestId}` 信封、错误码表、幂等键、乐观锁语义全部契约化（P1-SPEC §4 为唯一签发人）。
- 自定义物料扩展：materials registry 机制（`ReactMaterials` 映射 + contracts 分离），新增物料 = 在 `src/materials/` 加文件并注册；但**扩展是源码级**（改仓库重新构建），无运行时/插件式物料装载。
- 编译服务复用纪律：`dimlu-compiler/` 只 import 语义权威代码零复制（§5.4），golden 对拍机制可复用于任何第三方校验消费方。
- 深度自评：**部分**。契约工程（API/bundle/校验）是强项；物料扩展无插件机制、无 SDK、无文档站（`docs/deployment.md` 是首份交付文档，面向运维而非开发者）。

### 明确不做
- 对外 SDK/组件库：无契约、无登记（未做）。
- 运行时物料插件加载：无契约（未做）。

### 占位项
- irFormat 世代区分职责（application-plan@1）推迟到真正下沉 IR 的批次回签（P3-SPEC §2.3）。

---

## 10. 能力域 × 状态总表

| # | 能力域 | 状态 | 一句话 |
|---|--------|------|--------|
| 1 | 表单/数据建模 | **部分** | 建模/校验成熟；数据面只有演示 transport，无真实数据源 |
| 2 | 页面/UI 构建 | **已成熟** | 拖拽画布+29 物料+代码模式+多页面，证据链最全；仅移动端真机不支持 |
| 3 | 逻辑编排 | **部分** | 表达式/动作/事件/应用方法成熟且服务端可验；流程引擎未做，capability 纯占位 |
| 4 | 权限与协作 | **部分** | JWT 认证+租户隔离已成熟并已部署；无 RBAC、无多人协作（一人一稿模型） |
| 5 | 集成 | **占位级** | transport 是 schema 一等公民但全部为演示实现；无 Webhook/外部数据源/消息 |
| 6 | 发布与分发 | **已成熟** | draft→revision→release→pointer 全链+签名轮换+缓存，契约最密；回放 UI 为 P4 占位 |
| 7 | 数据管理 | **部分** | 应用目录已服务端化、备份演练达标；无业务数据存储，导出能力已主动移除 |
| 8 | 安全治理 | **已成熟（内网口径）** | 6 组件部署+门禁双模式+依赖治理；公网化所需能力全部显式不做 |
| 9 | 开发者体验 | **部分** | bundle/API 契约工程强；物料扩展仅源码级，无插件/SDK/文档站 |

最薄弱三域（按「能力缺口 × 对低代码平台定位的重要性」排序）：
1. **集成（域 5）**：transport 机制存在但没有任何真实集成——低代码平台的核心卖点之一（连数据库/连 API）为零，且数据源代理被明确列入不做清单。
2. **表单/数据建模的数据面（域 1 下半）**：应用跑起来后表单提交的数据**无处可存**——无业务数据表、无数据管理后台，闭环停在「页面渲染一致」而非「业务可用」。
3. **权限与协作（域 4 的协作半边）**：一人一稿 + 无 RBAC，团队场景（多角色审批、多人共编）完全缺位；流程引擎（审批流的骨架）也未做。

---

## 11. 架构约束提示（后续补齐能力绕不开的既有决策）

1. **语义权威唯一在 TS，Java/node 禁止复刻校验规则**（ADR-0002 + P1-SPEC §6.1 + P3-SPEC §5.4）。任何新校验能力（如数据源连通性校验、流程合法性校验）都必须走「写进 TS → node sidecar 执行」路径，不能在 Java 侧加规则；同时 `CanonicalJson` 必须保持 Java 唯一实现、node 响应禁止带 hash 字段。**补数据源/流程能力的校验面时这是硬边界。**
2. **单租户起步 + 租户隔离已铺满全库**（P1-SPEC §3.1：每表第一列 tenant_id、复合唯一索引/复合外键带租户、拦截器统一注入；P2-SPEC-JWT：username 全局唯一、种子用户 UUID 对齐）。做 RBAC/多人协作时不能另起授权模型——用户级权限必须长在 `TenantContext`（tid+sub）之上，且 draft 的 `UNIQUE(tenant_id, app_id, user_id)` 一人一稿模型是多人共编的第一改造点（改它=改乐观锁与冲突语义全链）。
3. **发布物不可变 + 内容寻址 + 签名链路**（P1-SPEC §5.4 禁止转换表、§6.4 签名契约）。任何新能力（流程、数据绑定、自定义物料）进入 bundle 即进入签名/不可变体系：不允许「发布后改内容」，增量能力必须新增 bundle 字段走 Expand→Migrate→Contract；签名密钥轮换受「引用计数为 0 才退役」约束。capability 从占位转真实 action 时，`capabilities` 字段、`gate_result` 白名单、`CompileGateContract` 常量是既定扩展点。
4. **显式失败纪律 + fail-fast 配置契约**（全 Spec 一贯）：env 名属于部署契约、缺失启动失败、禁静默降级（RustFS 探测、compile fail-closed、分页越界 400 不 clamp）。新增集成类能力（外部数据源、Webhook）天然继承「逐操作探测、不支持显式失败、不静默兜底」的模式——这是约束也是现成模板。
5. **部署足迹锁定 6 组件、无注册中心/网关/消息队列**（ADR-0003 + ADR-0009）。流程引擎（Flowable）引入会同时打破「单 JAR 控制面」与「无消息中间件」两条已拍板约束，需新 ADR；数据源代理引入会新增凭据管理与租户注入两个安全面，均不能顺手做。
6. **契约签发权集中**：REST 端点/字段/错误码/幂等语义唯一签发人是架构师（P1-SPEC 头部声明），错误码表目前 7 个（5+UNAUTHENTICATED+COMPILE_GATE_UNAVAILABLE），新增能力尽量复用而非增码（P2 批次 1 先例：零新增）。
7. **schema 单权威文件 + 版本锚定**（`application.v0.1.json`，禁止 latest、版本写死）。物料/字段扩展必须同步该文件并保持前端 AJV 与服务端 structural 校验共用同一份；schema_version 从 0.1 迁移时 irFormat/bundle 兼容矩阵要回签。

---

## 12. 与竞品矩阵交叉验证（2026-12-14，回应许清楚 §5 三条含义）

对照 `outputs/gap-analysis/competitor-matrix.md` 的三条「待架构师验证」：

**a) 流派选择先于补齐顺序 —— 同意，且架构证据显示两条路都留了门，决策真实开放**
- Dimlu 现状同时携带两派骨架：表单物料体系（`ui.form`/`ui.fieldArray`/rules）偏表单流派；transport 声明机制（schema 内 `dependencies` + `Registry['transports']`）偏 Retool 流派的声明式数据源骨架。但两派的真实实现都为零（无业务数据表、无数据源代理），所以这不是"改造"而是"从零补"，代价对比必须在决策卡里给足。
- 两条路的架构代价：**自建建模流派**=新增业务数据面（数据表 schema、租户内 CRUD API、数据后台），撞 ADR-0003「单 JAR 控制面」边界较轻，但 schema 权威文件要扩展第二类实体（应用文档之外的业务模型）；**Retool 流派**=数据源代理被 P1-SPEC §1.2 明确列入不做清单（理由：连接、租户注入、凭据管理），解除需新 ADR，且新增凭据安全面。共性前置约束：任何一条路都绕不开 TS 语义权威（校验面）、tenant_id 铺满全库（隔离面）、显式失败纪律（连接失败的错误表达）。
- 结论：这是**用户级决策**（方向/范围），架构师角色是给代价对比，不代劳。

**b) C3 逻辑编排是整体缺口 —— 同意，Dimlu 当前与 amis 同层**
- 矩阵判断成立：Dimlu 的编排 = 页面事件 + 表达式 + page actionCode + 应用方法，等价于 amis 的「事件动作+表达式」层；触发器/定时/分支/子流程全缺（流程引擎已定 Flowable 但不在任何已交付批次）。
- 两个修正/补充：①「版本回退」在应用层 Dimlu 已有数据层基础（release 不可变 + pointer 可切 + releases 列表 API），缺的是 UI 与流程定义级的版本化，缺口比矩阵表述小一格；②若做自动化/定时，**执行位置是第一架构分叉**：逻辑进 bundle → 撞「bundle 不可变+签名」约束且服务端无法执行（bundle 只在浏览器渲染）；逻辑留服务端 → 撞「语义权威在 TS」约束（Java 执行流程 = 新的权威分裂点）。Flowable 路线同时打破「无消息中间件」与「单 JAR」两条已拍板约束。轻量替代（DB 轮询调度 + 声明式步骤在服务端执行）可作为 MVP 候选，同样需 ADR。
- `capability/` 占位（CapabilityResolverPort）恰好是为流程节点类能力预留的既定扩展点，补 C3 时从这里长。

**c) 三个开源对照源码 —— 可对照，但有一条硬合规边界（矩阵未标注）**
- 许可证分级（对照 Dimlu 的 Apache-2.0 LICENSE；Budibase 已由 PM 于 2026-12-13 查官方 LICENSE 核实，见矩阵 §7）：**amis = Apache-2.0，代码可合法复用/借鉴实现**；**Budibase builder = AGPL-3.0、server = GPL-3.0、client = MPL-2.0（文件级 copyleft，保守按只读设计执行，触碰前需法务确认）、pro 包 = BSL 不碰；ToolJet = AGPL-3.0（其 MCP server 部分为 MIT 可复用）——AGPL/GPL 包只能读设计，禁止搬代码进 Dimlu**，包括"参考重写"也要注意边界。这是引入对照源码前的硬门禁。
- 同构性判断（Budibase `packages/client` ↔ Dimlu Release/bundle）：渲染层确实同构（JSON 定义→浏览器端组件树），但 Budibase client 是**带数据的**（直连内置库 CRUD API），Dimlu bundle 是纯渲染快照——差异正印证 C2/C5 缺口，对照时重点看它的数据绑定协议设计而非渲染本身。
- amis 对照价值：renderer 注册机制 Dimlu 已有等价物（materials registry + contracts 分离），真正的参照点是**schema 版本演进与兼容策略**（120+ 组件多版本共存）；且注意 amis 无服务端校验，Dimlu 的 P3 深度门禁是强项，对照时不要反向退化。

**共性核心 9 项对账（C1–C9 × 本次盘点）**：

| # | 能力 | Dimlu 现状 | 对账结论 |
|---|---|---|---|
| C1 拖拽搭建 | 已成熟 | 唯一无缺口项 |
| C2 数据模型 | 未做 | 缺口最大且是 C3/C4/C6 的**前置**（数据面不补，行级权限/数据后台/业务流程都无处落地） |
| C3 逻辑编排 | 部分（事件动作层） | 整体缺口，见 b) |
| C4 RBAC | 未做（仅租户隔离） | 用户级权限缺位；多人共编第一改造点=draft 一人一稿唯一约束 |
| C5 集成 | 占位级 | 数据源代理在不做清单，解除需 ADR；Webhook 零 |
| C6 数据后台 | 未做 | 依赖 C2 |
| C7 OpenAPI | 部分 | REST API 契约化完备（15+5 端点/错误码/幂等），缺对外 API 文档与 API-key 类鉴权（现仅 JWT 用户态）——低成本可补 |
| C8 发布分发 | 已成熟 | bundle/签名/回滚数据层齐；缺分发面（嵌入/门户/多端） |
| C9 代码逃生舱 | 部分 | Monaco 代码模式已有（强项）；缺自定义物料/组件的插件机制（现仅源码级扩展） |

**补齐顺序的架构建议（供路线评估）**：C2 是关键路径起点（流派决策后）；C7 可低成本先行；C9 自定义物料依赖 registry 机制成熟度，排 C2 之后；C3/C4/C5/C6 互有依赖，待流派定案后出专项评估。

## 13. 盘点方法说明与局限

- 本盘点以契约文档为主证据、代码路径为辅证；未逐文件核对前端实现细节（如每个物料 props 完整度），深度自评基于 QA 证据覆盖面推断。
- 「明确不做」均引自各 Spec 不做章节原文，含解除条件/触发条件的（IP 限流、kid 环、contract-only 搬移、413 透传）已在对应域标注。
- 未使用用户知识库（未提供 IMA 连接器）。
- 只读：本次未修改任何源码、契约或门禁。
