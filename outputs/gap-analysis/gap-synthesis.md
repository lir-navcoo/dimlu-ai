# Dimlu 能力差距交叉分析（对标低代码平台）

> 综合两份底稿：`competitor-matrix.md`（PM 许清楚，10 平台×9 维度）× `dimlu-capability-inventory.md`（架构师高见远，9 域现状）。2026-12-13。

## 一、交叉结果：共性核心能力 C1–C9 × Dimlu 现状

| # | 共性核心能力（9-10/10 平台具备） | Dimlu 现状 | 差距 |
|---|---|---|---|
| C1 | 可视化拖拽+组件库 | **已成熟**（29 物料+画布+多页面） | — |
| C2 | 数据模型（自建或连接） | **部分**：schema 建模校验成熟；**业务数据无处可存**（transport 全演示） | ★ 缺口（表单流派第一缺口） |
| C3 | 逻辑编排（流程/自动化：触发器+动作+条件+版本） | **部分**：表达式/动作/事件成熟且服务端可验；**无流程引擎/触发器/定时** | ★ 缺口（**跨流派**——PM：纯页面级事件只相当于 amis 框架层水位，不构成"平台"） |
| C4 | RBAC 权限（角色→应用/页面/数据） | **无**（JWT 认证成熟；一人一稿模型；无角色/协作） | ★ 缺口（跨流派） |
| C5 | 外部集成（REST/Webhook/连接器） | **占位级**（transport 是 schema 一等公民但全演示实现） | ★ 缺口（Retool 类流派第一缺口；**transport 是天然扩展点**） |
| C6 | 数据管理后台（视图/筛选/导入导出） | **部分**（目录服务端化；无业务数据视图；导出已主动移除） | 次级缺口（依赖 C2） |
| C7 | OpenAPI 开放 | **部分**（bundle/API 契约强，开放面=内部 API） | 次级缺口 |
| C8 | 应用发布与分发 | **已成熟**（全链+签名轮换+缓存） | — |
| C9 | 代码逃生舱（JS/自定义组件） | **已成熟**（Monaco 代码模式+源码级物料扩展） | — |

**结论：Dimlu 的"编辑器+发布"骨架已达平台级，但 C2/C3/C4/C5 四条共性核心全部缺位——这正是"能搭页面"与"能跑业务"之间的差距。**

## 二、流派选择（PM 发现 1：方向先于顺序）

| 流派 | 对标 | 需补齐的核心 | 与 Dimlu 现有资产的契合 |
|---|---|---|---|
| **A 国内表单流派** | 宜搭/简道云/明道云/轻流 | C2 自建数据模型（业务表/存储/查询）+ C3 流程引擎 + C4 RBAC + C6 数据后台 + 报表 | schema/物料/发布快照可复用；**需新增整个业务数据层**（现无业务数据存储） |
| **B Retool 类 IDE** | Retool/Appsmith/ToolJet | C5 外部集成（数据源连接器/查询构建）+ C7 开放 API + 查询面板 | **transport 是 schema 一等公民=天然扩展点**（demo.peopleQuery 演示已占位）；不建业务数据层 |
| **C Budibase 式混合** | Budibase | 自建表 + 外部连接双数据源 + 渐进演进 | 发布快照模式与 Budibase packages/client 同构；工程量最大但天花板最高 |

## 三、跨流派必补项（无论选哪个流派）

1. **C3 逻辑编排引擎**：触发器（数据变更/定时/Webhook）+ 动作链 + 条件分支 + 流程版本。工程量最大，PM 判定为"平台 vs 框架"分水岭。
2. **C4 RBAC 基座**：角色模型（角色→应用/页面/数据行级）长在 TenantContext(tid+sub) 上；draft 一人一稿约束是多人共编第一改造点。

## 四、架构约束（补齐时绕不开，来自架构师）

1. 语义权威唯一在 TS：新校验（数据源/流程合法性）走 TS 权威→node sidecar，Java 禁复刻。
2. 单租户+TenantContext 铺满全库：RBAC/协作长在其上；draft 唯一约束改造牵动乐观锁全链。
3. 发布物不可变+签名：新能力进 bundle 走 Expand→Migrate→Contract；capability 转真实 action 的既定扩展点=capabilities 字段+CompileGateContract 白名单。
4. 6 组件足迹无消息队列：流程引擎若需 MQ 需新 ADR 打破两条已拍板约束。

## 五、开源可直接对照（不必从零发明）

- amis：schema 渲染器注册机制（物料/组件扩展）
- Budibase：JSON 定义→SPA 运行时（与 Release/bundle 快照模式同构）
- ToolJet：工作流节点画布（C3 设计参考）

---

## 六、2026-12-28 复核（C2–C9 落地后的现况，修正上文历史快照）

> 上文为 2026-12-13 立项期差距分析（当时 C2–C9 尚未开工），**现已全部落地并真库验收**，不可再作为「缺口」引用。以本节 + `PROJECT_STATE.md` + `scripts/e2e/live-smoke.mjs` 33 条真库断言为准。

| 能力 | 2026-12-28 现况 | 契约 / 证据 |
|---|---|---|
| C2 自建数据模型 | JSONB `data_rows` + 参数化 SQL + HTTP allowlist + 加密凭据双轨 | `P4-SPEC-DATA.md`、`ADR-0011`、真库 CRUD 断言 |
| C3 逻辑编排 | Flowable 7.1.0 嵌入式 + TS→BPMN + Webhook + forEach + 图编辑器 + deadletter→failed 收敛 | `P4-SPEC-ORCHESTRATION.md`、`ADR-0016`、E2E A-2 段 |
| C4 RBAC | 租户级三角色 + 应用级 membership + 草稿共编 + 发布放宽 editor + 16 权限点单点 | `P4-SPEC-RBAC.md`、`ADR-0017`、`check-rbac-single-point.py` |
| C5 外部集成 | 连接管理面（admin only）+ AES-256-GCM 加密列 + 双钥轮换 + at-most-once 出站通知 | `P4-SPEC-INTEGRATION.md`、`ADR-0018`、E2E C5 段 |
| C6 数据后台 | 服务端流式 CSV 导出 + `X-Dimlu-Export-Total` 完整性 + 查询面板 | `P4-SPEC-CONSOLE.md`、`ADR-0019`、E2E C6 段 |
| C7 OpenAPI 含写 | 14 端点开放面 + `X-Api-Key` + 数据/连接/授权管理面 404 隐藏 + 读写分设限流 + 写审计 | `P4-SPEC-OPENAPI.md`、`ADR-0010`、E2E C7 10 条断言 |
| C9 代码逃生舱 | 构建期 npm 包扩展 + descriptor + AST policy 四道闸门 + codeHash 内容寻址 | `P4-SPEC-EXTENSIBILITY.md`、`ADR-0012/0013/0014` |

### 商业化剩余项（全部为部署/运维与浏览器兼容边界，非功能缺口）

1. **用户侧调度注册（P0-2）**：`schtasks.exe` 受安全策略拦截，RPO≤5min 待用户本机注册并复验；生产放行 NO-GO 唯一硬阻断。
2. **用户侧主密钥离线封存（D-05）**：工具 `escrow-master-key.py` 已备，需插离线介质执行并移除同域副本。
3. **CSP Trusted Types 第二期（F-07）**：源码中唯一 DOM sink `template.innerHTML`（inert 解析）需包装 TT policy，并经真实 Chrome 验 Monaco/PlateJS；一期 CSP 头已实测生效。
4. **TLS 终止**：nginx 条件 HSTS 已生效，证书由部署侧 ingress/反代提供，未内置 ACME。

**当前验证基线**：后端 308/308、前端 2744/2744、工程门禁 P0 0/38 + E 38/38 + G 21/21、真库 E2E 33/33、当前 schema 恢复演练 PASS（`outputs/restore-drill-20261228/DR-DRILL-REPORT.md`）。
