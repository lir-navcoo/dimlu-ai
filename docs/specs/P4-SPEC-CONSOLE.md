# P4 Spec（批次 7）：C6 数据后台——应用级管理面 UI（规格即契约，草案）

- 日期：2026-12-17
- 状态：**已锁定（主理人 2026-12-17 终局签字，§12 七项全落定 + #43 补签——四项登记全兑、查询面板按倾向、导出 = 服务端导出端点 #43）；锁定后本文件的契约部分不可单方修改**。后端/前端可追加「实现注记」小节，不得改契约字段；要改先回本文件，由主理人同步
- 作者：首席架构师 高见远
- 前置决策：`docs/specs/P4-SPEC-DATA.md`（#22–27 数据 API、双模式、能力缝「数据后台 UI 本批不建」登记）、`docs/specs/P4-SPEC-RBAC.md`（#35–37、FORBIDDEN 403、前端显隐纪律 §9、409 二选一 §8.3）、`docs/specs/P4-SPEC-INTEGRATION.md`（#38–42、凭据写后不可读回、A-1/A-2 登记）、`docs/specs/P4-SPEC-ORCHESTRATION.md`（#29/#30、§3.5 运行实例跟踪触发条件登记、图编辑器 250KB 独立 chunk 先例）、`docs/specs/P4-SPEC-OPENAPI.md`
- 上游依据：`outputs/gap-analysis/competitor-matrix.md` §3-C6（数据管理后台 10/10 共性：列表视图/筛选/导入导出）、`gap-synthesis.md`（C6 次级缺口，依赖 C2）
- 契约归属：**C6 页面清单与路由落位、各页面权限显隐矩阵（前端面）、数据行编辑 CAS/409 UX 复用语义、服务端导出端点 #43 契约（形态/上限/权限/CSV 正确性——已拍板）、查询面板形态（已拍板）、前端 chunk 分割与预算、openapi.yaml #22–27 + #43 增补由本文件签发**。后端/前端可追加「实现注记」小节，不得改契约字段；要改先回本文件，由主理人同步
- 范围边界：本批做**应用级管理面 UI + 导出端点增量**（数据行管理视图 + 查询面板 + 登记兑现四项全兑 + 服务端导出端点 #43）。**后端增量仅 #43：零 DDL、零 schemaVersion 变更、零新 npm 依赖；错误码 +1、权限点 18→19（`data:export`）**。不做：平台运营后台（/admin/* 占位路由维持不做）、数据模型可视化编辑器、连接选择器（A-1 维持登记）、导入、异步导出任务（LRO）、实时运行订阅（SSE）、报表仪表盘（§11）
- 工作树纪律：本 Spec 交付只新增 docs（本文件 + ADR-0019）；不改源码、门禁、测试；实现另行开工
- P0 团队规则：本文件不含 emoji；前端图标仅 `lucide-react`（C9 锁定延续）

---

## 0. 证据约定与版本锚定

### 0.1 证据约定

沿用 P4 系列惯例：`- [ ] ...（证据：<可在代码/文档中搜索的标识>）`。搜不到 = 证据不足，必须核实。

### 0.2 版本锚定

| 组件 | 变更 / 约束 | 来源 |
|---|---|---|
| 后端 | **增量仅导出端点 #43**（主理人 2026-12-17 裁定）：`DataRowController` +1 导出方法（服务端流式）、错误码 +1（`EXPORT_LIMIT_EXCEEDED`）、权限点 18→19（`data:export`）；**零 DDL/零新表/零新权限机制** | §4.3 |
| 前端 | 新增 admin console lazy chunk（`src/admin-console/**`）；`vite.config.ts` manualChunks +1；路由表 appAdmin 段兑现 + 新增 4 条 canonical 路由；`src/api/client.ts` 增补 data/members/connections/flow-runs 调用封装 | §6/§7 |
| openapi | `docs/api/openapi.yaml` **增补 #22–27 data paths（文档债补签）+ #43（新契约）** | §1.3 |
| 依赖 | **零新依赖**：表格/弹层复用 `@base-ui/react` + 既有 `ui/primitives`；图标 `lucide-react`（锁定） | §7.3 |
| 预算 | 首屏 180KB(gz) 不变；admin console 独立 chunk ≤250KB(gz)（对齐图编辑器 AC-OR-22 先例） | §7.2 |

---

## 1. 现状盘点（只读，来自契约与代码）

### 1.1 能力链现状：API 全在，UI 全无

| 现状事实（已核实） | 契约含义 |
|---|---|
| 数据 API 全在：#22–26 行 CRUD（`DataRowController`，真库冒烟全链通过）+ #27 统一查询（model/sql/http 三执行器）；`data_rows` 纳入 TENANT_TABLES、ETag CAS、filter 白名单、limit≤100 分页 | 数据后台核心页 = **既有 API 的呈现层**；唯一后端增量 = 导出端点 #43（§4.3，主理人裁定） |
| C4 端点 #35–37（members 列表/PUT upsert/DELETE 软删）已实现无 UI；终签登记「UI 触发条件：admin 对 curl/脚本分配体感负担，或随 C6 数据后台一并评估」 | C6 即该触发条件的兑现评估批次（§2） |
| C5 端点 #38–42（connections CRUD/test）已实现无 UI；A-1 登记「#27 引用物理表连接待 C6 连接选择器触发」 | 连接管理 UI 与连接选择器是**两个东西**（§2.2）；A-1 本批不触发 |
| C3 端点 #28–34 已实现；#29/#30（flow-runs 列表/详情，ACT_HI 投影 + steps/lastError）已入 openapi；§3.5 登记「运行实例可视化跟踪：需要运行态订阅面，无消费者，C6 后续」 | 只读历史视图可用既有 #29/#30 零订阅面兑现；实时跟踪维持登记（§2.3） |
| 前端先例齐备：`ui/permissions.tsx`（useAuthRole/useViewerReadOnly/ForbiddenNotice 403 兜底）、`editor/CoEditConflictDialog.tsx`（409 二选一弹层）、`vite.config.ts:32`（图编辑器独立 chunk manualChunks 先例）、`router/routes.ts`（appAdmin.* 占位路由，shell=notFound） | 权限显隐/冲突 UX/代码分割/路由落位**零新机制**，全部复用 |
| `auth.mode=env` 下数据/成员/连接端点守卫 404（C2 N-7、C4 §7.1 直通语义例外核对） | console 页面在 env 模式显式提示降级（§5.4） |

### 1.2 触发条件登记清单（C6 的兑现评估对象）

| 登记 | 来源原文 | 登记内容 |
|---|---|---|
| R1 成员管理 UI | C4 §9/§11 | 端点 #35–37 已就位，UI 是呈现层增量非安全面；触发 = admin 分配体感负担 **或随 C6 数据后台一并评估** |
| R2 连接管理 UI | C5（隐含，API 交付无 UI）；A-1 触发条件提及「C6 连接选择器/数据后台」 | #38–42 已就位；凭据写入面/防探测裁决已锁定 |
| R3 运行实例可视化跟踪 | C3 §3.5 | 「跑流程看进度」需要运行态订阅面（SSE/轮询渲染），登记 C6 后续 |
| R4 导出 | C2 §11 | 「数据后台 UI / 报表 / 导入导出」C6 后续批次；gap-synthesis 注记「导出已主动移除」（demo 面历史行为，非 API 面） |

### 1.3 盘点发现：openapi 文档债

- **#22–27（data paths）不在 `docs/api/openapi.yaml`**：`DataRowController` 已实现并通过验收（C2 N-8），但 openapi.yaml 无对应 paths（grep `data/`、`DataRow` 零命中）。C6 前端要以 #22–27 为契约依据（类型/联调），**本批交付物含 openapi 增补 = #22–27（文档债补签，只登记已实现语义不改契约字段）+ #43（本文件 §4.3 新签发契约）**——对齐 AC-OA-11/AC-RBAC-33/AC-INT-14 文档纪律。（证据：`docs/api/openapi.yaml`、`DataRowController`）

---

## 2. 登记兑现评估（R1–R4 逐项：兑现/登记倾向 + 代价）

### 2.1 评估表（本批范围骨架的裁决依据）

| 登记 | 倾向 | 理由 | 代价（如实登记） |
|---|---|---|---|
| **R1 成员管理 UI** | **兑现** | ①C4 终签原文点名「随 C6 一并评估」，兑现即闭环登记；②UI 最小（列表 + 角色下拉 + 摘除，#35–37 三端点全在）；③授权面无 UI = C4 已登记的运维负债（「每次发证 = 改脚本跑 SQL」），C6 是管理页面集合，边际成本全路线最低 | 前端 1 页（≈4–6 文件）；防自利升级在 UI 的落法 = 显隐按租户级 admin，app 级差异以 403 修正（不维护 membership 副本，AC-RBAC-28 纪律） |
| **R2 连接管理 UI** | **兑现（已拍板，§12-2 = A 签）** | ①#38–42 五端点全在，#42 测试按钮 = 「配置错误当场暴露」的 UI 落法；②凭据写后不可读回的 UX 需要在表单层明确呈现（保存后不可查看提示 + `credentialSource` 徽标），API 裸奔时该语义只存在于文档 | 前端 1 页（≈5–7 文件）：CRUD 表单 + 凭据二选一输入 + 测试按钮（reason 五分类展示）；**不含连接选择器**（编辑器属性面板选连接 = 另一消费面，维持登记） |
| **R3 流程运行跟踪** | **兑现为只读历史视图**；实时订阅维持登记 | ①#29/#30 已入 openapi（列表含 state/triggerType/durationMs，详情含 steps/lastError），零新端点零订阅面；②手动刷新即可满足「执行历史可查」（competitor C6 维度「数据管理」的使用侧最低需求）；③A-2 过渡期口径（notifyWebhook 失败 run 停留 running）在视图中**如实呈现**（state=running + 步骤明细含失败分类），不伪造 failed 状态 | 前端 1 页（≈4–5 文件）；「跑流程看进度的实时跟踪（SSE/轮询渲染）」**维持登记不做**——触发条件不变（实时性需求实证） |
| **R4 导出** | **兑现服务端导出端点 #43（主理人 2026-12-17 裁定，推翻客户端 CSV 初版倾向——论证保留 ADR-0019 备选表）**；导入维持登记 | ①C2 §11 触发条件点名 C6；②主理人裁定全量导出一步到位（客户端 CSV 的 1000 行上限即能力天花板，被否决）；③同步流式 5 万行内完成，否决异步 LRO（任务表/轮询/清理，MVP 无消费者） | 纯呈现层定位被部分打破（如实登记）：新端点 #43 + 错误码 +1 + 权限点 18→19（`data:export`）+ 导出外泄面治理（§4.3）；设计全量落 §4.3 |

### 2.2 兑现边界（防「兑现」一词蔓延）

- R2 兑现 = **连接管理 UI**，不 = 连接选择器：编辑器/流程属性面板中引用物理表连接（A-1 登记的 schema 放宽触发条件）**不在本批**——管理 UI 无该消费者，能力缝纪律不提前建实现。
- R3 兑现 = **只读历史视图**，不 = 实时跟踪：SSE/轮询渲染的运行态订阅面维持 C3 §3.5 原登记，触发条件不变。
- R4 兑现 = **服务端导出端点 #43**（同步流式），不 = 导入、不 = 异步导出任务（LRO）：导入是「模型校验 × N 行 + 冲突策略 + 部分失败语义」的写面批次；LRO 是任务表/状态轮询/下载 URL/清理独立面，MVP 无消费者（触发条件登记 §10）。

---

## 3. 页面清单与信息架构（契约 C1）

### 3.1 路由落位（routes.ts appAdmin 段就地兑现，canonical 形态）

| 路由 id | pattern | 变更 | 页面 |
|---|---|---|---|
| `appAdmin.data`（新增） | `/:appId/admin/data` | 新增 canonical | 数据模型列表（读 active release bundle 的 `dimlu:dataModels` 声明 + 各模型行数入口） |
| `appAdmin.dataModel`（新增） | `/:appId/admin/data/:modelId` | 新增 canonical | 数据行管理视图（列表/筛选/详情/新建/编辑/删除 + 导出） |
| `appAdmin.members`（新增） | `/:appId/admin/members` | 新增 canonical | 成员管理（R1 兑现） |
| `appAdmin.connections`（新增） | `/:appId/admin/connections` | 新增 canonical | 连接管理（R2 兑现） |
| `appAdmin.flowList`（既有占位） | `/:appId/admin/flows` | shell notFound → 实页 | 流程运行历史列表（R3 兑现，#29） |
| `appAdmin.flow`（既有占位） | `/:appId/admin/flows/:flowId` | shell notFound → 实页 | 单流程 run 历史 + run 详情（#29/#30） |
| `admin.*`（平台段，既有占位） | `/admin/**` | **零改动** | 平台运营后台维持不做（§11） |

- [ ] 路由全部 canonical 形态（appId 前置），沿用 `validateAppId` guard；不新增路由模式/重定向层。（证据：`router/routes.ts`）
- [ ] console 不进运行时（workbench）首屏链路：shell 独立、lazy 加载（§7.2）。（证据：vite manualChunks）

### 3.2 页面 × 端点 × 权限落位（契约 C2——RBAC 前端面）

| 页面 | 消费端点（全既有） | 权限点（服务端权威） | 前端显隐（非安全边界） |
|---|---|---|---|
| 数据模型列表 | #7/#8（bundle 读声明，既有 release 读链） | `release:read`（三值 Y） | 全角色可见 |
| 数据行管理 | #22 建、#23 列表、#24 详情、#25 改、#26 删 | `data:read`（三值）/ `data:write`（editor+） | viewer：写操作隐藏 + 只读态文案；403 兜底修正 |
| 查询面板 | #27 | `data:read`（三值 Y） | 全角色可见（只读操作） |
| 导出（数据行页内动作） | #43（服务端流式 CSV，§4.3） | `data:export`（**editor+**，新权限点，18→19） | viewer 隐藏（`authRoleAtLeast('editor')` 同款判定）+ 403 兜底 |
| 成员管理 | #35 列表、#36 upsert、#37 摘除 | `user:manage`（**租户级** admin only，防自利升级） | `useAuthRole()==='admin'` 显隐；app 级差异以 403 修正 |
| 连接管理 | #38 列表、#39 建、#40 改、#41 删、#42 测试 | `connection:read`（三值）/ `connection:manage`（admin app 域） | 写/测试按钮 editor 视角隐藏；列表三值可见 |
| 流程运行历史 | #29 列表、#30 详情 | `flow:read`（三值 Y） | 全角色可见；「手动触发」按钮 = `flow:run`（editor+，useCanPublish 同款判定） |

- [ ] 显隐一律复用 `ui/permissions.tsx` 既有 hooks（useAuthRole/useViewerReadOnly/authRoleAtLeast）；role 未知（env）放行，403 由 `ForbiddenNotice` 统一兜底——前端不新增权限判定机制。（证据：`useAuthRole`、`ForbiddenNotice`）
- [ ] 成员页不显示 membership 明细于会话响应（C4 §6.2 纪律延伸）：列表数据全部来自 #35 请求态，不落本地缓存副本。（证据：§3.2）

---

## 4. 数据行管理视图（契约 C3——本批核心）

### 4.1 列表与筛选

- [ ] 列表消费 #23：`page/limit/sort` 直传；**筛选 = 既有 `filter` 白名单表达式的 UI 化**——按模型声明字段生成「字段 + 操作符（eq/contains/gt，按字段 type 限定）+ 值」的筛选行，多条件 AND；**不提供自由输入 filter 表达式**（白名单是服务端安全面，UI 绕过它 = 假功能；非法组合由 400 `VALIDATION_FAILED` 兜底展示 issues）。（证据：`filter` 白名单、C2 §4.2）
- [ ] 分页契约逐字沿用 `{items,total,page,limit,hasMore}`，`limit≤100`；空态/加载态/错误态三态齐备，错误展示统一信封 `message` + issues。（证据：P1 分页契约）
- [ ] **跨模型导航零请求**：模型列表来自 #8 bundle 声明（`dimlu:dataModels`），行数据切换模型 = 新 #23 请求，不做跨模型联合视图。（证据：§3.2）
- [ ] **草稿态模型不出现**：模型清单以当前 active release 为准（#22–27 写入只认已发布模型，C2 §4.1 语义）——视图如实只展示已发布模型，不做「草稿模型预览」假入口。（证据：C2 §4.1）

### 4.2 详情/新建/编辑/删除（CAS 复用）

- [ ] 详情消费 #24（含 `ETag:"v<version>"`）；编辑走 #25 `If-Match`；**409 `REVISION_CONFLICT` + `currentVersion` → 复用 C4 §8.3 二选一弹层语义**（覆盖 = 以 currentVersion 重发 / 让步 = 加载服务端最新）——数据行与共享草稿是同一乐观锁家族，冲突 UX 形态全项目唯一，不做第二种弹层。（证据：`CoEditConflictDialog`、C4 §8.3）
- [ ] 新建走 #22 `{data:{...}}`：表单按模型字段声明生成（type/required/enum/min/max），前端即时校验为**体验层**（服务端 422 为权威）；字段 JSON 形态（object/array）用既有 `CodeEditor` JSON 输入，不做结构化嵌套编辑器（触发条件登记 §11）。（证据：`CodeEditor`）
- [ ] 删除走 #26：确认弹层（显示行 id + created_at），删除后列表原位刷新；重复删 404 兜底展示。
- [ ] viewer 只读：写操作入口隐藏 + 行内只读态；403 `FORBIDDEN{permission:'data:write'}` 兜底文案复用既有（「当前账号为只读角色」）。（证据：`ForbiddenNotice`）

### 4.3 服务端 CSV 导出（R4 兑现——主理人 2026-12-17 裁定值 B：服务端导出端点，推翻客户端 CSV 初版倾向；论证保留 ADR-0019 备选表）

| # | Method / Path | 请求 | 成功 | 错误码 |
|---|---|---|---|---|
| 43 | `GET /api/v1/apps/{appId}/data/{modelId}/export` | query 可选 `filter`、`sort`（**逐字复用 #23 白名单语义**，同一 parseFilters 路径）；**无分页参数**（导出 = 全量语义，分页参数出现即 400） | 200 流式 `text/csv; charset=utf-8` + `Content-Disposition: attachment; filename="<modelId>-<yyyymmdd>.csv"` + `X-Dimlu-Export-Total`（本次导出行数头） | `EXPORT_LIMIT_EXCEEDED`(422 + `{limit,total}`)、`VALIDATION_FAILED`(400)、`DATA_QUERY_INVALID`(422，模型未发布)、`NOT_FOUND`(404) |

**语义细则**：

- **形态定案：同步流式响应（A）**——服务端 JDBC fetchSize 流式读 + `OutputStream` 直接写出，**不缓存全量文件**（无临时文件/无内存堆积）；否决异步 LRO（任务表 + 状态轮询 + 下载签名 URL + 清理任务，MVP 无消费者）。触发条件（回签 LRO）：单模型导出 >5 万行实证需求或同步超时频繁。（证据：§4.3、§10）
- **行数上限：50,000 行（独立契约值，#27 的 1000 行上限不适用导出——两能力面独立限额）**：执行前 `SELECT count(*)` 预检，超限直接 422 `EXPORT_LIMIT_EXCEEDED` `{limit,total}` **不流半截**（显式失败纪律）。50k 量级评估：动态 DDL 触发条件 = 单模型 >100 万行（C2 §2.3），50k 为其 5% 天花板余量；50k × ~百字节级 CSV ≈ 数 MB，8s 预算内余量充足，浏览器流式下载无内存压力。（证据：`EXPORT_LIMIT_EXCEEDED`）
- **超时预算（逐层递减纪律延伸）**：导出执行预算 **8s**（Controller 层，无外部依赖故高于 #27 查询的 5s）；**流式固有边界如实登记**：执行中途超时/断连 = 客户端拿到不完整文件——`X-Dimlu-Export-Total` 供下载方核对行数一致性，前端下载完成后核对、不一致即提示重试（把「流式无原子性」变成可检测，不伪装成功）。（证据：`X-Dimlu-Export-Total`）
- **过滤与排除**：`filter`/`sort` 白名单语义与 #23 逐字一致（非法组合 400，不静默忽略）；**软删行（`deleted_at` 非空）永不导出**；草稿态模型不可导出（与写入同源：只认当前 active release，404）。（证据：C2 §4.1）
- **CSV 正确性（服务端单一权威，前端零转义）**：UTF-8 BOM（Excel 兼容）；列集 = 模型声明字段（按声明序）+ `id`/`createdAt`/`updatedAt`；RFC 4180 转义（引号/逗号/换行）；**公式注入防护服务端权威**：值以 `=`/`+`/`-`/`@`/Tab 开头加 `'` 前缀转义（OWASP CSV 注入基线）；JSON 型字段序列化紧凑 JSON 字符串。（证据：§4.3）
- **权限：新权限点 `data:export`（app 域，admin Y / editor Y / viewer N，RoleAuthorizer 矩阵 18→19）**：导出是批量外泄通道（一键全表），风险等级与逐页浏览（`data:read` 三值）不同——独立权限点让授权矩阵可精确收放；复用 `data:read` 意味着 viewer 获得全表一键导出。前端显隐 `authRoleAtLeast('editor')` 同款判定 + 403 兜底（不新增判定机制）。（证据：`data:export`、AC-CN-18）
- **防滥用与审计**：数据 API 不纳入 C7 限流的既有纪律不变（仅用户态，C2 §8）；导出主防线 = 上限 50k + 预检拒绝 + 8s 超时 + 用户态；**审计落用户态日志专用字段**（requestId/主体/modelId/rowCount/耗时），**不进 C7 `api_write_audit`**（key 态表）；审计表需求（多租户合规）实证时回签。（证据：C2 §8 审计先例）
- **幂等性声明**：GET 读幂等，无幂等键需求；重复请求安全；#43 不纳入 C7 开放面（与 #22–27 同界，key 态 404）。

**错误码扩展（+1）**：

| code | HTTP | 语义 | 必带 data |
|---|---|---|---|
| `EXPORT_LIMIT_EXCEEDED` | 422 | 导出行数超上限（预检拒绝，不执行导出） | `{limit:50000, total:<预检计数>}` |

- [ ] 导出实现复用 #23 既有查询路径（索引/租户拦截器/model 校验），不新造第二套行查询逻辑。（证据：§4.3）

---

## 5. 查询面板与登录/模式边界

### 5.1 查询面板形态（契约 C4——已拍板 §12-3 = A 签）

- [ ] **倾向形态（A）**：`transportId` 下拉（枚举 active release bundle 的 `dimlu:connections` queries 声明）+ `input` 参数表单（按声明 `params` 生成，字面量输入）+ 结果表（rows 渲染）+ `truncated`/`source` 标志显式展示；`DATA_QUERY_INVALID` 422 issues 就地标注。**不做可视化查询构建器**（声明式白名单的安全语义不容 UI 重组；触发条件登记 §11）。（证据：#27 契约、C2 §4.3）
- [ ] 执行预算语义透传：超时/截断/外部不可达（503）三类失败就地展示，不伪装成功。

### 5.2 双模式与认证边界（如实降级）

- [ ] `auth.mode=env`：数据/成员/连接端点守卫 404（C2 N-7）——console 页面捕获后显式提示「数据管理面需要 jwt 用户态」，不渲染假空表。（证据：`DataRowController` env 守卫）
- [ ] `auth.mode=jwt`（主形态）：全功能。
- [ ] `data.mode=demo` caveat 如实登记：数据行 API 在 demo 模式仍可用（demo 只影响运行时 adapter 选择），但 demo 模式页面**不消费**服务端数据行——console 管理的行在 demo 页面中不显示。页面不隐藏该事实：数据页头部注记当前 `data.mode` 来源（bundle/环境探测失败则不显示，不猜）。（证据：C2 §5.3 双模式）
- [ ] key 态（X-Api-Key）不可能进入 console：浏览器会话只有用户态 Bearer；无新增认证面。

---

## 6. 成员管理 / 连接管理 / 流程历史视图细则

### 6.1 成员管理（R1）

- [ ] 列表 #35（分页）、授权 #36（角色下拉 admin/editor/viewer + upsert 语义：新建/变更/复活对用户透明）、摘除 #37（确认弹层；二次摘除 404 兜底）。（证据：C4 §6.5）
- [ ] 防自利升级的 UI 落法：页面入口按**租户级** admin 显隐；effective editor（含 app 级 membership admin）访问时 #35–37 返回 403 → ForbiddenNotice 兜底——前端不做第二套判定。（证据：C4 §3.6）
- [ ] 自我操作不限制（C4 §6.5 裁决 4 延伸）：admin 可摘除/降级自己，列表不锁定自己行——与 #36/#37 服务端语义一致，不自作聪明加前端约束掩盖服务端能力。（证据：C4 §6.5-4）

### 6.2 连接管理（R2）

- [ ] 列表 #38（`credentialSource` 徽标：env 引用 / 加密保管——**两种来源在 UI 上有区分文案但不泄露任何凭据信息**）；新建/编辑 #39/#40（凭据二选一表单：env 名输入 or 明文输入，**明文输入框旁固定文案「保存后不可查看，忘却只能重录」**——写后不可读回语义的前端落法）；同时出现互斥 422 issues 就地标注。（证据：C5 §5.2-6、§15.4）
- [ ] 测试按钮 #42：`{ok, reason?, latencyMs}` 渲染——reason 五分类（credential_missing/credential_decrypt/unreachable/allowlist_denied/timeout）给人类可读文案，**不显示 host/凭据**（服务端本就不回，前端不猜）。（证据：C5 §5.2-3）
- [ ] 删除 #41 确认弹层（引用该连接的 transport/流程步骤运行期 fail-fast 指名——C5 §5.2-2 无级联裁决，弹层文案如实告知「引用它的查询/流程将在运行时报错」，不做引用检查假承诺）。（证据：C5 §5.2-2）

### 6.3 流程运行历史（R3）

- [ ] 列表 #29（`flowId`/`status` 筛选 + 分页）；详情 #30（steps 时间线：stepId/type/state/耗时 + lastError 展示）；**手动刷新**（显式按钮 + 列表刷新时间戳），**无自动轮询无 SSE**（实时跟踪维持登记 §2.2）。（证据：#29/#30 openapi）
- [ ] A-2 过渡期口径如实呈现：run `state=running` 但步骤明细含失败分类（deadletter `exception_msg_` 投影）时，视图显示「运行中（含失败步骤明细）」而非伪造 failed——deadletter→failed 收敛落地（C3 后续批次，C5 §16.5 A-2 裁定）后视图自动恢复正确形态，前端无状态伪造逻辑。（证据：C5 §16.4 A-2/§16.5）
- [ ] 「手动触发」按钮（`flow:run`，editor+）落详情页/列表页行内，走 #28 既有端点；触发成功提示 run 已入队（异步语义，不做进度假象）。（证据：#28、C3）

---

## 7. 前端工程纪律（契约 C5）

### 7.1 代码组织

- [ ] console 代码收敛 `src/admin-console/**`：按页面分包（`data/`、`members/`、`connections/`、`runs/`），单文件 ≤300 行（G03）；入口只装配（路由懒加载点）；API 调用封装进 `src/api/client.ts` 既有层（不散落组件内 fetch）。（证据：`src/admin-console/`、G03）
- [ ] `DataPanel.tsx`（1797 行）是**编辑器数据源面板**（demo 面存量基线），与本批数据后台无关——不重构不触碰；console 新文件全部守 G03。（证据：`src/editor/DataPanel.tsx`）

### 7.2 分割与预算

- [ ] admin console 整体独立 chunk（`vite.config.ts` manualChunks +1，对齐 `src/flow-editor` + `@xyflow/react` 先例 `vite.config.ts:32`）；全部 console 路由 lazy；**不进运行时首屏 180KB(gz) 预算**，独立预算 **≤250KB(gz)**（登记进门禁，对齐 AC-OR-22 图编辑器先例）；编辑器 shell 零感知（console 不改编辑器任何文件）。（证据：`vite.config.ts:32`、AC-OR-22）

### 7.3 依赖与图标

- [ ] **零新 npm 依赖**：表格 = 既有 `ui/primitives` + 原生 table；弹层 = `@base-ui/react`（既有）；时间格式化 = 原生 Intl（不引 date-fns/dayjs）；图标仅 `lucide-react`（锁定版本，P0 规则）。（证据：package.json diff 为空）
- [ ] P0 规则：无 emoji 图标；文案无 AI 模板味（错误态给具体动作建议，不给空洞占位）。

### 7.4 状态与错误

- [ ] 统一信封 `{code,data,message}` 消费沿用 `api/client.ts` 既有封装；403/409/404 三类错误的 UI 行为全项目一致（§3.2/§4.2）；无本地数据行缓存（对齐 C2 §7「不在浏览器落数据行缓存」纪律——console 每次进页重新拉取）。（证据：`api/client.ts`）

---

## 8. 能力缝三角

| 能力 | 定义 | 实现 | 消费者 | 默认值 | 失败语义 |
|---|---|---|---|---|---|
| 数据行管理视图 | §4 契约 | `src/admin-console/data/**`（chunk） | admin/editor/viewer（data:read/write） | limit=20 首页 | 409 二选一；403 兜底；422 issues 就地 |
| 查询面板 | §5.1 契约 | `src/admin-console/data/QueryPanel` | data:read 三值 | transportId 下拉首项 | 503/422/截断显式展示 |
| CSV 导出（#43） | §4.3 契约（已拍板） | `GET .../data/{modelId}/export` 服务端流式写出 | data:export（admin/editor） | 上限 50000 行 | 超限预检 422 拒绝不流半截；中途断连由 total 头核对 |
| 成员管理 UI | §6.1 契约 | `src/admin-console/members/**` | user:manage 租户级 admin | — | 403 兜底；二次摘除 404 |
| 连接管理 UI | §6.2 契约 | `src/admin-console/connections/**` | connection:read/manage | — | 422 互斥就地；#42 reason 分类文案 |
| 流程运行历史 | §6.3 契约 | `src/admin-console/runs/**` | flow:read 三值；flow:run editor+ | 手动刷新 | A-2 过渡期口径如实呈现 |
| 实时运行跟踪（SSE/轮询） | **无定义、无实现、无消费者** | — | — | — | **维持 C3 §3.5 登记** |
| 连接选择器（A-1 放宽） | **无定义、无实现、无消费者** | — | — | — | **维持 C5 §16.5 登记** |
| 客户端 CSV 聚合导出 | **无定义、无实现、无消费者** | — | — | — | **废弃**（初版倾向，主理人裁定推翻，论证保留 ADR-0019 备选表） |
| 异步导出任务（LRO） | **无定义、无实现、无消费者** | — | — | — | **登记**（>5 万行导出实证或同步超时频繁时回签 §4.3） |

无孤儿能力：每行实现都有本批内真实消费者；每行「无定义」都带来源登记。

---

## 9. 验收标准（EARS，每条带证据）

- [ ] **AC-CN-01**（ubiquitous）系统应保证后端增量收敛为导出端点 #43：无新表/DDL/schemaVersion 变更/新 npm 依赖，新增仅 `data:export` 权限点（18→19）与 `EXPORT_LIMIT_EXCEEDED` 错误码；`docs/api/openapi.yaml` 增补 #22–27（与 `DataRowController` 既有语义逐字段一致，纯文档补签）+ #43（新契约）。（证据：git diff --stat、`openapi.yaml`）
- [ ] **AC-CN-02**（ubiquitous）系统应保证 admin console 全部路由 lazy 加载、独立 chunk ≤250KB(gz)、运行时首屏 180KB(gz) 预算与 workbench 渲染链逐字节不变。（证据：`vite.config.ts` manualChunks、构建产物分析）
- [ ] **AC-CN-03**（ubiquitous）系统应保证零新 npm 依赖、图标仅 lucide-react、无 emoji、新文件单文件 ≤300 行。（证据：package.json、G03/G01）
- [ ] **AC-CN-04**（event）当 viewer 进入数据行管理视图时，系统应隐藏全部写操作入口并呈现只读态；若直接触发写请求（程序化），服务端 403 与 ForbiddenNotice 文案兜底。（证据：`useViewerReadOnly`、§3.2）
- [ ] **AC-CN-05**（event）当数据行编辑提交遇 409 时，系统应呈现与共享草稿同款的二选一弹层（覆盖 = 以 currentVersion 重发 / 让步 = 加载最新），无自动重试无静默覆盖。（证据：C4 §8.3、§4.2）
- [ ] **AC-CN-06**（event）当筛选条件含字段未声明或操作符不匹配字段类型时，系统应展示服务端 400 issues 并保留筛选行供修正，不静默忽略。（证据：C2 §4.2 filter 白名单）
- [ ] **AC-CN-07**（event）当导出下载完成时，前端应核对 CSV 行数与 `X-Dimlu-Export-Total` 头一致；不一致时提示「导出不完整，请重试」，不静默交付截断文件。（证据：§4.3）
- [ ] **AC-CN-08**（unwanted）若非租户级 admin（含 effective editor）访问成员管理页，系统应以 403 兜底文案呈现且页面发起的 #35–37 请求全部 403（防自利升级的前端落法 = 不做第二套判定）。（证据：C4 §3.6、§6.1）
- [ ] **AC-CN-09**（event）当连接凭据以明文形态保存后，系统应保证任何列表/详情/测试响应不回显该值，且表单呈现「保存后不可查看」文案与 `credentialSource` 徽标。（证据：C5 §15.4、§6.2）
- [ ] **AC-CN-10**（event）当连接测试返回 `{ok:false, reason}` 时，系统应展示 reason 五分类的人类可读文案，不显示 host/凭据。（证据：C5 §5.2-3）
- [ ] **AC-CN-11**（event）当 run 的 state=running 且步骤明细含失败分类（A-2 过渡期）时，系统应呈现「运行中（含失败步骤明细）」，不伪造 failed 状态。（证据：§6.3、C5 §16.5）
- [ ] **AC-CN-12**（event）当 `auth.mode=env` 时，console 各页应显式提示「数据管理面需要 jwt 用户态」并停止请求循环，不渲染假空表。（证据：§5.2、C2 N-7）
- [ ] **AC-CN-13**（ubiquitous）系统应保证草稿态模型不出现在数据后台模型清单（只展示当前 active release 声明），且不提供草稿模型假入口。（证据：§4.1、C2 §4.1）
- [ ] **AC-CN-14**（ubiquitous）系统应保证成员页不维护 membership 本地副本（列表态全部来自 #35 请求），权限显隐只消费租户级 role。（证据：§3.2、AC-RBAC-28）
- [ ] **AC-CN-15**（event）当手动触发流程成功（#28 202）时，系统应提示 run 已入队（异步），不展示进度假象。（证据：§6.3）
- [ ] **AC-CN-16**（ubiquitous）系统应保证平台段 `/admin/**` 占位路由行为逐字节不变（shell notFound），C6 不触碰平台运营后台。（证据：§3.1、routes.ts）
- [ ] **AC-CN-17**（event）当导出预检计数 > 50000 时，系统应返回 422 `EXPORT_LIMIT_EXCEEDED` + `{limit,total}` 且不开始流式写出（无半截文件）。（证据：§4.3、E15）
- [ ] **AC-CN-18**（event）当 viewer 请求导出（程序化或 UI）时，系统应返回 403 `FORBIDDEN{permission:'data:export'}`；前端导出按钮按 editor+ 显隐 + ForbiddenNotice 兜底。（证据：§3.2、`data:export`）
- [ ] **AC-CN-19**（ubiquitous）系统应保证导出 CSV：UTF-8 BOM、列集 = 声明字段序 + id/createdAt/updatedAt、RFC 4180 转义、`=`/`+`/`-`/`@`/Tab 开头值加 `'` 前缀转义、软删行排除——全部服务端单一权威，前端零转义。（证据：§4.3）
- [ ] **AC-CN-20**（ubiquitous）系统应保证 #43 服务端流式写出不缓存全量文件（无临时文件），且响应携带 `X-Dimlu-Export-Total` 行数头。（证据：§4.3）
- [ ] **AC-CN-21**（event）当导出执行时，系统应记用户态日志（requestId/主体/modelId/rowCount/耗时，不含行数据内容），不写 C7 `api_write_audit`。（证据：§4.3、C2 §8）

---

## 10. 明确不做（每条带原因 + 触发条件）

| 不做 | 原因 | 触发条件（回本文件重签） |
|---|---|---|
| 平台运营后台（/admin/tenants/users/roles/audit/flags） | C6 定位 = 应用级管理面；平台段是运营域（跨租户），需独立契约与权限模型 | 多租户运营需求实证（届时新 Spec，非本文件扩签） |
| 数据模型可视化编辑器（建模 UI） | 模型声明在 draft JSON（extensions），编辑器域增量；本批只读展示 | 建模效率瓶颈实证（C5 §8「Schema 内省」触发条件同源评估） |
| 连接选择器 / A-1 schema 放宽 | #27 引用物理表连接的放宽属 C2 契约变更，本批无消费者（管理 UI 不引用） | 编辑器起草 transport 需引用物理表连接（C5 §16.5 触发条件） |
| 实时运行跟踪（SSE/轮询渲染） | 运行态订阅面 = 新后端面；手动刷新已覆盖历史可查 | 「跑流程看进度」实时性需求实证（C3 §3.5 原触发条件） |
| 导入 | 批量写面（模型校验×N + 冲突策略 + 部分失败语义），无消费者 | 批量初始化数据实证需求 |
| 异步导出任务（LRO） | 同步流式 5 万行内完成；任务表/状态轮询/下载 URL/清理是独立面，MVP 无消费者 | 单模型 >5 万行导出实证或同步超时频繁（回签 §4.3） |
| 可视化查询构建器 | #27 白名单表达式的安全语义不容 UI 重组；transportId+参数表单已覆盖 | 声明式白名单表达力不足实证（回 C2 契约评估，非 UI 事） |
| 跨模型联合视图 / 报表仪表盘 | 竞品「报表」维度是独立能力域（competitor-matrix §2-7），C6 圈定为数据管理 | 报表需求立项（独立批次） |
| membership/数据行的本地缓存 | C2 §7 双写漂移禁令；console 每进页重拉 | 永不做（缓存失效语义复杂度 > 收益） |
| 死信队列管理页 | A-2 收敛归 C3 后续批次；本批只在 run 视图如实呈现 | A-2 收敛落地后按需评估 |

---

## 11. 门禁映射

| 规则 | 落地位置 | 门禁 |
|---|---|---|
| 单文件 ≤300 行 | `src/admin-console/**` 新文件 | G03 |
| 图标纪律 | 仅 lucide-react、无 emoji | G01（P0 规则） |
| chunk 预算 | manualChunks + 构建产物体积核查 | 新登记 ≤250KB(gz)（AC-CN-02） |
| 权限显隐单点 | 复用 `ui/permissions.tsx`，console 不新增判定机制 | 代码评审（AC-RBAC-28 延伸） |
| 无本地数据缓存 | console 组件无持久化 state 跨会话 | 代码评审（C2 §7 纪律延伸） |
| openapi 文档对齐 | #22–27 + #43 增补与实现语义对拍 | AC-OA-11 同款文档纪律（AC-CN-01） |
| 新错误码登记 | `EXPORT_LIMIT_EXCEEDED` 进 ErrorCode | E15 |
| 导出权限点 | RoleAuthorizer 矩阵 18→19（`data:export`，app 域 editor+） | 代码评审（AC-CN-18） |
| CSV 注入防护 | `=`/`+`/`-`/`@`/Tab 前缀转义服务端权威 | E02 延伸 |
| 导出超时预算 | #43 执行预算 8s（Controller 层） | E11 |

## 12. 待拍板事项

| # | 事项 | 选项 | 倾向 | 建议过目层级 | 主理人裁定 |
|---|---|---|---|---|---|
| 1 | **导出兑现与否 + 上限** | A. 兑现客户端 CSV，上限 1000 行（初版倾向）：零新端点 B. 兑现服务端导出端点（#43）：全量导出 + 流式，代价 = 新端点 + 流式面 C. 维持登记不做 | **A**：C2 触发条件兑现的最小形态；1000 与 #27 上限同源 | **用户过目**（骨架项：导出能力与上限取舍） | **B 签（服务端导出端点 #43，推翻 A 倾向——2026-12-17；同步流式、上限 50000、`data:export` editor+、错误码 +1，按 §4.3 落定）** |
| 2 | **登记兑现范围档位** | A. 全兑四项（数据后台核心 + R1 成员 + R2 连接 + R3 流程历史） B. 核心数据后台 + R1 成员（R2/R3 维持登记） C. 只做核心数据后台 | **A**：四项全走既有端点，边际成本最低的收口批次 | **用户过目**（骨架项：本批范围大小） | **A 签** |
| 3 | **查询面板形态** | A. transportId 下拉 + 参数表单 + 结果表 B. 自由 JSON input 编辑器 + 结果表 | **A**：按声明生成参数表单，错误前置 | **用户过目**（骨架项：查询面板好用程度） | **A 签** |
| 4 | 数据行编辑形态 | A. 抽屉/弹层编辑（详情 = 侧栏） B. 独立详情路由页 | **A** | 架构师可定知会 | **A 签** |
| 5 | chunk 粒度 | A. console 单 chunk 250KB(gz) B. 每页一 chunk | **A** | 架构师可定知会 | **A 签** |
| 6 | CSV 列集与注入防护深度 | A. 声明字段 + id/时间戳 + 基础前缀转义（服务端权威） B. 可配置列集 + 深度防护策略 | **A** | 架构师可定知会 | **A 签** |
| 7 | run 历史自动刷新 | A. 手动刷新 B. 列表页 10s 轮询 | **A** | 架构师可定知会 | **A 签** |

**终局锁定登记（2026-12-17）**：主理人终局签字——§12 七项全落定（三项用户过目：①导出 = **B**（服务端导出端点 #43，架构师初版客户端 CSV 倾向被推翻，论证保留 ADR-0019 备选表）②兑现范围 = **A**（四项登记全兑）③查询面板 = **A**（下拉+参数表单）；四项架构师可定项全按倾向落定）+ #43 导出端点设计确认。契约锁定，ADR-0019 已为「已接受」状态；实现批次可开工（后端增量仅 #43，openapi 增补 #22–27 + #43）。

---

## 13. 术语三行制

```
[术语] 呈现层 + 导出端点增量批次
[人话] 这一批几乎不写后端代码：把已经建好的 42 个接口里「管理动作」的那部分，变成能点的界面；唯一例外是导出——服务端新加一个流式端点
[决定] 后端增量仅 #43 导出（错误码 +1、权限点 18→19）；console = 既有 API 的 UI 化
[代价] 中：导出端点引入外泄面治理（上限/权限/审计）；其余回归面仍收敛在前端，C4/C5「无 UI 半步」负债一次清账

[术语] 应用级数据后台
[人话] 每个应用自己的数据管理间——看表、筛行、改错、导出，都在应用里面
[决定] 路由 /:appId/admin/**，权限走 app 域权限点（data/connection/flow）+ 租户级 user:manage
[代价] 低：复用 C4 显隐纪律；换来平台运营后台不被顺手混进来（职责分域）

[术语] 显隐不是安全
[人话] 界面上藏了按钮不代表别人调不了接口——真正的门卫是服务端 403
[决定] 前端只按租户级 role 显隐，不预判 membership；403 统一兜底修正
[代价] 低：app 级权限差异首次操作才可见（一次 403 提示）；换来前端零权限副本、永不与后端判定漂移

[术语] 导出上限 5 万行（服务端）
[人话] 一次最多导 5 万行，超了先报总数拒绝，不给半截文件
[决定] 服务端流式 CSV（#43），预检计数超限 422；独立权限点 data:export（viewer 不可导）
[代价] 中：新端点+新权限点打破纯前端批次定位；换来全量导出一步到位、外泄面可精确收放

[术语] 写后不可查看（凭据）
[人话] 连接密码填进去保存后就再也看不见了，忘了只能重新填一个
[决定] 表单固定文案提示 + credentialSource 徽标区分来源；无任何回显路径
[代价] 低：一次体验摩擦；换来凭据泄露面减半（C5 已锁语义的 UI 落法）

[术语] 手动刷新（run 历史）
[人话] 流程跑成什么样，点一下刷新才更新——不做自动跳动的实时画面
[决定] 无 SSE/无轮询；实时跟踪维持 C3 登记，触发条件不变
[代价] 低：查看有秒级延迟；换来零新订阅面（SSE 是后端独立工程）
```

## 14. 变更记录

| 日期 | 变更 | 签发 | 性质 |
|---|---|---|---|
| 2026-12-17 | 初版契约草案签发：C6 纯呈现层批次定案（零端点/零 DDL/零新依赖）、登记兑现评估 R1–R4（倾向全兑，待拍板）、页面清单与 RBAC 前端落位、CAS/409 复用、CSV 导出客户端形态、查询面板形态、chunk 预算 ≤250KB(gz)、openapi #22–27 文档债补签、AC 16 条、待拍板 3 用户过目 + 4 可定；配套 ADR-0019 提议 | 高见远 | 契约草案（待评审） |
| 2026-12-17 | **契约修订锁定**：主理人拍板三项用户过目项——①兑现范围 = A（四项登记全兑）②查询面板 = A（下拉+参数表单）③导出 = **B（服务端导出端点 #43，推翻初版客户端 CSV 倾向）**；§4.3 全量重写（同步流式、上限 50000 预检拒绝、`data:export` editor+ 18→19、`EXPORT_LIMIT_EXCEEDED` +1、X-Dimlu-Export-Total 核对、CSV 注入服务端权威转义）、AC-CN-01/07 修订 + AC-CN-17..21 增补（共 21 条）、§8 能力缝/§10/§11 同步、ADR-0019 修订转「已接受」 | 主理人 2026-12-17 签字 | 契约锁定（第 3 项推翻签发倾向） |
| 2026-12-17 | 后端实现注记（§15）追加：#43 端点落地 + openapi #22–27/#43 补签；只注记实现事实，不改契约字段 | 贝洛奇（后端） | 实现注记 |

---

## 15. 实现注记（后端 贝洛奇，2026-12-17；只注记实现事实，不改契约字段）

### N-1 端点与文件落位（§4.3）

- 端点 #43 = `DataRowController.export(...)`（`GET /api/v1/apps/{appId}/data/{modelId}/export`），与 #22–26 同 controller；导出编排放 `DataExportService`（plan + writeCsv 两段），CSV 编码独立 `DataCsvEncoder`（纯函数，五类前缀 + RFC 4180 单测覆盖）。filter/sort 解析抽为 `DataRowQueryParser` 唯一实现，#23/#27/#43 共用同一路径（「同一 parseFilters 路径」的字面落法；`DataRowService` 私有解析迁出，行为逐字节不变，292 基线零回归）。
- 全部新文件 ≤300 行（G03 核过）；`DataRowController` 新增 export 方法后 190 行级。

### N-2 流式实现（§4.3 形态定案 A）

- 仓储端口 `DataRowRepository.streamAll(appId, modelId, filters, sortField, sortDesc, Consumer<DataRow>)`：真实实现走 MyBatis `Cursor`（`fetchSize=1000` + `FORWARD_ONLY`，谓词/排序与 `selectPage` 逐字一致，无 LIMIT/OFFSET），try-with-resources 保证关闭；测试假件为内存逐行回调。
- `writeCsv` 标注 `@Transactional(readOnly = true)`——MyBatis Cursor 绑定 SqlSession，事务内消费；此为读事务，无写边界（E04-WAIVER 注记不变）。
- 预检 count 复用既有 `rows.count(...)`（含 filter 白名单与租户拦截器）；`X-Dimlu-Export-Total` 头值 = 预检计数（预期行数），写出前已入响应头。中途超时/断连时已写行数 < 头值，由下载方检出（§4.3 流式固有边界的可检测化）。

### N-3 超时预算落法（§4.3 8s）

- Controller 层常量 `EXPORT_BUDGET_MS = 8_000` 传入 service；流内逐行 deadline 检查（nanoTime，开销可忽略），超预算即终止流（哨兵异常，try-with-resources 关闭 Cursor 资源静止），不写错误体（头已提交）、不伪装成功——审计日志 `export budget exceeded` 留痕 written/expected。SQL 层沿用既有单语句 3s 超时（application.yml `default-statement-timeout`）。

### N-4 CSV 正确性实现细则（§4.3 / AC-CN-19）

- 转义顺序固定复合：先公式防护（值以 `=`/`+`/`-`/`@`/Tab 开头加 `'` 前缀，OWASP CSV 注入基线）后 RFC 4180（含双引号/逗号/CR/LF 才包裹引号并双写内部引号，其余原样——语义等价且输出更紧凑）。注入防护对全部值生效：负数被转义为 `'-2.5` 形态是契约内的已知代价（白名单纪律，不引入按内容判定的例外路径）。
- BOM = EF BB BF 直写输出流首三字节；行分隔 CRLF；null/缺失字段 = 空串；object/array = 紧凑 JSON。列集序 = 模型声明字段序 + id/createdAt/updatedAt（表头同序）。

### N-5 权限点与错误码（18→19、+1）

- `RoleAuthorizer.PermissionPoint.DATA_EXPORT("data:export")`，矩阵 `EnumSet.of(ADMIN, EDITOR)`，app 域 `require(point, appId)` 判定（与 #22–27 同界）；枚举注释登记 19 个。`ErrorCode.EXPORT_LIMIT_EXCEEDED(422)` + `BusinessException.exportLimitExceeded(limit, total)`；check-rbac-single-point 通过（19 点仍单点，无角色字面量逃逸）。
- key 态 404 由 `ApiKeyOpenApiGate` 既有非开放面圈定自动覆盖（#43 路径未入 OPEN_ROUTES，与 #22–27 同界，零新增代码）。

### N-6 审计（AC-CN-21）

- `DataExportService.audit(...)` 用户态结构化日志：`requestId/subject/tenant/appId/modelId/rowCount/expected/durationMs`，不含任何行数据内容；不写 `api_write_audit`（key 态表，契约裁决）。超时/断连另有 warn 级日志（同样不含行内容）。

### N-7 openapi 文档债补签（AC-CN-01）

- `docs/api/openapi.yaml` 增补 #22–27 四条 data path（与 `DataRowController`/`DataQueryController` 既有语义逐字段一致）+ #43（含 8s 预算与 X-Dimlu-Export-Total 响应描述）+ `DataRow`/`DataRowPage` schema + Data Rows tag。顺手修复文件内既有 4 处 YAML 语法债（未引号标量含冒号/花括号，PyYAML 解析失败）——纯引号修复，语义零变更；修复后全文件可机读（30 paths）。

### N-8 自检与门禁结果（2026-12-17 实测）

- `mvn -o test`：298/298（292 基线零回归 + 新增 6：正常导出全链[列集/total 头/软删排除/BOM]、CSV 转义五类 + RFC 4180、超限预检拒绝不流半截[含 50,000 边界回归]、viewer 403、分页/草稿/非法 filter/env 显式失败、编码器单测）。
- 工程门禁（38 项，dimlu-core 范围）：37 项 PASS，唯一命中 = E29（34 处，全部为撇号配对 + "code" 子串伪命中；git worktree 对 HEAD 基线实测同规则 32 处命中——本批 delta 仅 +2，两处新文件已写 GATE-WAIVER 注记，速率限制不适用是 C2 §8 锁定裁决）。G03：本批新文件全部 ≤300 行（4 处命中均为存量测试文件）。G08/G15 命中来自前端范围规则与本工作树并行改动（UI 归前端，非后端 diff）。
- 真库隔离冒烟（postgres:16.16 / redis:7.4 / rustfs 1.0.7 独立实例，jwt 用户态，全链 登录→建应用→草稿→冻结→发布→激活→建行→导出）：正常导出 200（BOM/列集/`filename="orders-<yyyymmdd>.csv"`/`X-Dimlu-Export-Total` 与行数一致）；CSV 注入转义实测（`=SUM(A1:A2)`→`'=SUM(A1:A2)`、`@x;--`→`'@x;--`、`a,"q"`→RFC 4180 双引号包裹）；软删行排除；viewer 导出 403 `FORBIDDEN{permission:'data:export'}`；有效 key 态导出 404（与 #23 同界）；50,001+ 行预检 422 `EXPORT_LIMIT_EXCEEDED {limit:50000,total:50004}` 且响应为 JSON 非 CSV（无半截文件）；filter 白名单在导出上复用（`name:contains:bulk-49999` 精确出 1 行）；分页参数出现即 400；审计日志 `data_export requestId/subject/tenant/appId/modelId/rowCount/expected/durationMs` 无行内容。
