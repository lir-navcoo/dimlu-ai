# P4 Spec（批次 5）：C4 RBAC 权限基座——角色 × 应用级 membership × 草稿共编（规格即契约，终签版）

- 日期：2026-12-16
- 状态：**已锁定（主理人 2026-12-16 最终签字——membership 管理端点设计（防自利升级/独立审计表）+ 五项可定全按签发确认）**；锁定后本文件的契约部分不可单方修改。后端/前端可追加「实现注记」小节，不得改契约字段；要改先回本文件，由主理人同步。初版倾向论证保留在 §2/§20（代价如实登记，不藏）
- 作者：首席架构师 高见远
- 重签说明：初版草案（2026-12-15，租户级三角色 + 一人一稿维持）经用户拍板**三项裁定值相反**——#1 角色粒度 = 含应用级 membership（推翻租户级倾向）、#2 release:publish 放宽 editor（按预判的「放宽代价低」路径）、#3 draft 共编本批做（推翻维持倾向，捆绑交付）。初版否决理由（N×M 分配面运维负债 / 共编牵动乐观锁全链）已如实呈报且用户知情选择，代价全部落进本版契约并显式登记（§3.6/§19）
- 终签说明：重签版（2026-12-16 上半）将 membership 分配面倾向为种子脚本 upsert；终局拍板改为**管理端点**（用户选择需鉴权/审计设计的 REST API 分配，种子脚本「无 UI 半步」否决理由反噬自身）——端点三件套（#35–37）+ 独立审计表 + 防自利升级裁决补签于 §3.6/§3.7/§6.5，与「零新增端点」初版的冲突按 §18 修订登记
- 前置决策：`docs/specs/P2-SPEC-JWT.md`（TenantContext(tid+sub) 权限基座、users 表、seed 先例）、`docs/specs/P1-SPEC.md` §4.1/§4.3（draft 乐观锁 If-Match/expectedVersion、409 REVISION_CONFLICT+currentVersion 语义——共编冲突的既有地基）、`docs/specs/P4-SPEC-OPENAPI.md`（API Key 三态、key 不绑定用户权限、冲突仲裁显式语义 §4.5）、`docs/specs/P4-SPEC-DATA.md` §15-5（行级权限联动）、`docs/specs/P4-SPEC-ORCHESTRATION.md`（两条永久边界、FlowRunAccessService 单点先例）、`docs/decisions/ADR-0008-jwt-authentication.md`
- 上游依据：`outputs/gap-analysis/gap-synthesis.md` §三（C4 = 角色→应用/页面/数据，长在 TenantContext 上）；`competitor-matrix.md` §C4（10/10 平台具备；角色→应用级为基线水位，行级为竞争差异）；`dimlu-capability-inventory.md` §12-b/域 4（draft 唯一约束 = 多人共编第一改造点，改它 = 改乐观锁与冲突语义全链）
- 契约归属：**租户级三角色（users.role）+ 应用级 membership（`app_membership` 表）+ 生效规则（叠加语义）、权限点封闭枚举与角色矩阵、检查点单点 `RoleAuthorizer`（含 appId 感知解析）、新错误码 `FORBIDDEN`(403)、access token `role` claim、auth 响应加法扩展、**draft 与用户解耦（一 app 一共享草稿）**、共编乐观锁与冲突 UX 语义、`uq_draft_owner` → `uq_draft_app` 迁移语义、**membership 管理端点 #35–37 与 `app_membership_audit` 审计表由本文件签发**。后端可追加「实现注记」小节，不得改契约字段；要改先回本文件，由主理人同步前端
- 范围边界：本批做**角色基座 + 应用级 membership + membership 管理端点三件套 + 草稿解耦共编 + 冲突 UX 最简形态**。**不做**：页面级权限、数据行级权限、三方合并、成员管理 UI、membership 限制定目录可见性、用户自助管理 UI（§11）
- 工作树纪律：本 Spec 交付只新增/修改 docs（本文件 + ADR-0017 重签）；不改源码、门禁、测试；实现另行开工
- P0 团队规则：本文件不含 emoji；前端图标纪律沿用 C9 锁定（`lucide-react`），冲突 UX 无图标增量

---

## 0. 证据约定与版本锚定

### 0.1 证据约定

沿用 P1-SPEC §0.1 / P4 系列惯例：`- [ ] ...（证据：<可在代码/SQL/文档中搜索的标识>）`。搜不到 = 证据不足，必须核实。

### 0.2 版本锚定

| 组件 | 变更 / 约束 | 来源 |
|---|---|---|
| PostgreSQL 16.x | `users` 加 1 列（`role`，CHECK）；**新表 `app_membership`**；**新表 `app_membership_audit`**（membership 变更审计）；`draft` 索引换绑（`uq_draft_owner` → `uq_draft_app`）+ 存量多稿合并迁移；无其他 DDL | §3/§8/§12 |
| JWT（nimbus-jose-jwt 10.3） | access token payload **新增 `role` claim**（租户级角色）；签名算法/密钥/验证顺序零改动 | §6 |
| 前端 | 零新依赖；role 可见性 + 409 冲突二选一弹层（无三方合并）；**无成员管理 UI（端点先行，UI 触发条件 §11）** | §9/§8.3 |
| 错误码 | 新增 `FORBIDDEN`(403) 1 个；`REVISION_CONFLICT`(409) 语义复用不新增 | §6.3/§8.2 |
| 端点 | **+3 新增**（membership 管理 #35–37，§6.5）；#38 起编号留后续批次 | §6.5 |

---

## 1. 现状盘点（只读，来自契约与代码）

| 现状事实 | 契约含义 |
|---|---|
| `TenantContext.set(tid, sub)` 三态注入（env / Bearer / X-Api-Key，C7）；下游 SQL 隔离越权统一 404 | 角色长在 `sub`（users.id）上；membership 查询键 = (tid, appId, userId)，同在 TenantContext 射程内 |
| `users` 表无 role 列；唯一写路径 = `db/seed-users.sql`（`ON CONFLICT DO NOTHING` 幂等） | 租户级角色 = 纯加列；membership 分配面沿用部署面先例（§3.6） |
| draft 读写路径全部以 owner 为键：`DraftService`/`DraftImportService` 全部 `findByOwner(appId, TenantContext.userId())`、`casUpdate(appId, userId, ...)`；`UNIQUE(tenant_id, app_id, user_id)` | **共编改造面 = 该 owner 单键全链**（§8）：索引换绑 + service 层去 owner 参数 + `user_id` 语义重注解，共三处，乐观锁/幂等/409 机制本身零新造 |
| 409 `REVISION_CONFLICT` 已契约化：PUT draft 走 If-Match/expectedVersion 二取一（P1 §4.1），冲突返回 `currentVersion`；C7 §4.5 已给第三方「以 currentVersion 重发 = 显式覆盖自负其责」仲裁语义 | **共编冲突的服务端语义已存在**——本批只把它从「双标签页偶发」升为「多人日常路径」，前端补二选一 UX（§8.3），零新机制 |
| revision 链：`uq_revision_draft UNIQUE (tenant_id, app_id, draft_id, draft_version)`；`uq_revision_no UNIQUE (tenant_id, app_id, revision_no)` | 一 app 一共享草稿下 revision 链**零改动成立**（draft_id 唯一化后约束自动收紧） |
| 端点全景：#1–34；`#34` 是 Webhook secret 独立入站面 | 权限矩阵按端点号逐条落位（§4）；本批新增 membership 管理 #35–37（§6.5，终签版修订） |
| C7 先例：key 态 `TenantContext(tid, "ak:<keyId>")`；「绑定租户不绑定用户权限」；开放面仅 14 端点 | key 态立场不变：机器主体无角色无 membership，授权边界 = 开放面圈定本身（§7.4） |
| C2 §15-5 已签：行级权限后置，「无角色可裁」联动 | 本批角色+membership 就位后该前提消除；行级仍不做（触发条件升级 §11） |
| 两条永久边界（C3）：作者面只有 JSON 声明；无自定义代码/UEL | RBAC 是纯服务端门禁：封闭权限点 × 固定矩阵，禁止权限表达式/DSL/策略引擎（§5.2） |
| `FlowRunAccessService` 单点先例（全部引擎访问经单类、第一过滤条件强制 tenantId、AC-OR-12 机械核查） | 权限判断单点化：全项目只有 `RoleAuthorizer` 判角色（§5） |
| 前端 `LogoutButton` hasSession 先例（显隐由状态决定，env 零影响） | 权限可见性同款：可见性不是安全边界，服务端 403 强制（§9） |
| 错误码现状：无 403；越权语义只有 404（P1 §4.3） | 角色不足需新 403 语义，且与 404 精确二分（§6.3） |

---

## 2. 设计决策一览（裁定值落定；初版倾向与代价保留）

| # | 问题 | 裁定值（2026-12-16 用户拍板） | 初版倾向与否决理由（留档） |
|---|---|---|---|
| D1 | 角色粒度分级 | **含应用级 membership**（裁定值）：租户级三角色 + `app_membership` 表 + **管理端点 #35–37**（终局拍板，推翻种子脚本倾向）；页面级/行级仍后置（触发条件 §11） | 初版倾向租户级；否决理由「N×M 分配面 + 无 UI 纯 SQL 运维负债」已呈报，用户知情选择——先裁定 membership 本体，终局再裁定分配面 = 管理端点（鉴权/审计由设计吸收，§3.6/§6.5） |
| D2 | 角色集合 | admin/editor/viewer 三值封闭（租户级与 app 级同集合，两轴同值集，语义 §3.4） | 维持初版：自定义角色 = 权限点动态组合 = 过度设计，触发条件登记 |
| D3 | users 表演进 | `users.role` 单列（CHECK 三值）+ **新表 `app_membership`**（§3.2）；不做 roles 表 | membership 表以复合唯一键 + 复合外键落 E09 纪律，不另起授权模型 |
| D4 | 权限模型形态 | 封闭权限点枚举 × 固定矩阵，硬编码于 `RoleAuthorizer` 单点；无表达式/策略引擎/配置驱动矩阵 | 维持初版（两条永久边界同源纪律；配置驱动 = 矩阵权威分裂） |
| D5 | draft 共编 | **本批做**（裁定值）：draft 与用户解耦，一 app 一共享草稿（§8）；初版「独立批次体量、捆绑互相拖死」论证留档 §20，捆绑体量代价如实落账 §19 | 初版倾向维持；触发条件三选一未走完即被裁定，按裁定执行 |
| D6 | 双模式 RBAC 语义 | env 直通全权限 / jwt 强制矩阵；不新增 rbac.mode 开关 | 维持初版（Expand 逐字节纪律；env 无角色语义可选） |
| D7 | membership 生效规则 | **单调取大** `max(tenantRole, appRole)`（裁定确认，deny 不存在） | 重签版倾向被采纳落定：权限审计单规则、无「租户管理员被自己 app 降权」混淆；代价 = 无法按 app 收权（收权 = 摘 membership 行或降租户级） |
| D8 | 冲突 UX 形态 | **409 后二选一**：覆盖（以 currentVersion 重发）/ 让步（加载服务端最新）（裁定确认）；三方合并、静默 last-write-wins 永不做 | 重签版倾向被知情确认采纳落定：MVP 最简且复用既有仲裁路径；三方合并 = diff/merge 全新子系统，非 MVP 体量 |

---

## 3. 数据模型

### 3.1 `users.role`（租户级基础角色，加列）

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `role` | `text` | NOT NULL, `CHECK (role IN ('admin','editor','viewer'))` | 租户级角色；一人一角色；无 NULL 态 |

- 角色语义（三行制见 §16）：`admin` = 租户管理员（全部权限点 + membership 分配面权威）；`editor` = 编辑者；`viewer` = 只读 + workbench 运行时消费者。
- `users.role` 在叠加规则（§3.4）中是**下限保证**：租户级角色定义「该用户在租户内任何 app 至少是什么」。

### 3.2 `app_membership`（应用级 membership，新表）

```sql
CREATE TABLE IF NOT EXISTS app_membership (
    id           uuid        NOT NULL PRIMARY KEY,
    tenant_id    uuid        NOT NULL,
    app_id       uuid        NOT NULL,
    user_id      uuid        NOT NULL,
    role         text        NOT NULL,
    created_at   timestamptz NOT NULL DEFAULT now(),
    updated_at   timestamptz NOT NULL DEFAULT now(),
    deleted_at   timestamptz NULL,
    CONSTRAINT ck_membership_role CHECK (role IN ('admin','editor','viewer')),
    CONSTRAINT uq_membership_user_app UNIQUE (tenant_id, app_id, user_id),
    CONSTRAINT uq_membership_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT fk_membership_app FOREIGN KEY (tenant_id, app_id) REFERENCES app (tenant_id, id),
    CONSTRAINT fk_membership_user FOREIGN KEY (user_id) REFERENCES users (id)
);
CREATE INDEX IF NOT EXISTS idx_membership_user ON app_membership (tenant_id, user_id);
```

- [ ] `app_membership` 纳入 `TenantLineConfig.TENANT_TABLES`：第一列 tenant_id、复合唯一索引/复合外键以 tenant_id 打头——与全部业务表同款 E09 纪律，不另起授权模型。（证据：`TENANT_TABLES`、`uq_membership_user_app`）
- [ ] 软删除 `deleted_at` 语义：摘除 membership = 置 deleted_at（保留审计痕迹）；唯一索引带 `WHERE deleted_at IS NULL` 允许重加。（证据：`deleted_at`）
- [ ] 无端点（§6.4）：写入路径 = 部署面（§3.6）；查询路径 = `RoleAuthorizer` 单点（§5.1）。

### 3.3 DDL 登记（手动 DDL + 登记，P1 §8.3 模式；执行顺序 = §3.3 → §8.5 → 重启）

```sql
-- P4-B5 RBAC Expand v2（2026-12-16 裁定重签版签发）：
-- 备份 → 下列 DDL → §8.5 草稿合并迁移 → 校验 → 重启
ALTER TABLE users ADD COLUMN IF NOT EXISTS role text NOT NULL DEFAULT 'admin';
ALTER TABLE users DROP CONSTRAINT IF EXISTS ck_users_role;
ALTER TABLE users ADD CONSTRAINT ck_users_role CHECK (role IN ('admin','editor','viewer'));
-- 校验：SELECT DISTINCT role FROM users = {'admin'}（存量行全经 DEFAULT 承接）；既有行数不变。
-- 回滚（仅本地/测试）：DROP CONSTRAINT ck_users_role; ALTER TABLE users DROP COLUMN IF EXISTS role;
-- 同步：db/schema.sql（users 加列 + app_membership 建表 + app_membership_audit 建表 + draft 索引换绑）；db/seed-users.sql 模板加 role 列。membership 分配全走 §6.5 管理端点，无种子脚本。
```

### 3.4 生效规则（叠加语义——本批权限解析的唯一规则）

- [ ] **effective role(app, user) = max(tenantRole, membershipRole)**，序：admin > editor > viewer；`app_membership` 无行 = membershipRole 视为不存在（max 退化为租户级角色）。（证据：`effectiveRole`、§5.1）
- [ ] 单调取大细则：
  - 租户 admin → 任何 app 均为 admin（membership 无需存在）；
  - 租户 viewer + 某 app membership editor → 该 app 内 editor（可写共享草稿/业务数据），其他 app 仍 viewer；
  - **deny 不存在**：membership 永远只能升不能降；按 app 收权 = 摘 membership 行或降租户级角色，两者都是部署面操作（§3.6）。
- [ ] 生效规则适用范围：仅作用于**带 `{appId}` 的端点**（#2–#11、#13–#15、#22–#33 按 app 解析）；无 appId 端点（#1 建 app、#12 目录、#19/#21 API Key）按租户级角色判定（§4.3）。（证据：§4.3 落位表）
- [ ] 租户级三值与 app 级三值同集合：两轴一套 CHECK、一套矩阵——不做「app 级专有角色」（那就是自定义角色，触发条件 §11）。

### 3.5 `draft` 解耦（共编模型重构，§8 全链设计的存储面）

| 变更 | 内容 | 语义 |
|---|---|---|
| 唯一约束换绑 | `uq_draft_owner UNIQUE (tenant_id, app_id, user_id) WHERE deleted_at IS NULL` → **`uq_draft_app UNIQUE (tenant_id, app_id) WHERE deleted_at IS NULL`** | 一 app 一活跃共享草稿 |
| `draft.user_id` 语义重注解 | 列名不改、零 DDL 列变更；语义改为 **created_by（草稿创建者）**，不再参与任何读写键控 | 历史数据零列变更；DO 注释与 schema.sql 注释同步 |
| 合并迁移 | 存量多稿（每 user 一份）→ 每 app 保留一份（§8.5 survivor 规则，**破坏性，用户知情项 §17-4**） | 其余草稿软删可恢复 |
| version / 乐观锁 | `version`、If-Match/expectedVersion、409+currentVersion 全部不变 | 共编 = 同一行上的既有乐观锁 |

### 3.6 membership 分配面：管理端点（终局拍板落定，§6.5 三件套）

- [ ] **分配 = REST 管理端点**（终局拍板，推翻重签版种子脚本倾向）：三件套 #35–37（列表/授权 upsert/摘除），契约全文见 §6.5；鉴权、审计、幂等三件套设计是端点化的入场费，缺一不可（C7 含写开放同款论证）。（证据：`AppMembershipController`）
- [ ] **防自利升级裁决（本端点组的关键安全裁决）**：membership 管理权限点 = `user:manage`，按**租户级角色**判定（§4.3）——**app 级 effective admin 不可管理 membership**。理由：membership 是授权体系自身的写面，若按 app 域判定，app admin（本身可能是 membership 授予的）可以给自己或同伙加 admin = 授权自我繁殖；授权管理权限必须高于被管理权限，租户级 admin 是唯一权威。（证据：§4.3 解析域、AC-RBAC-29）
- [ ] **审计落位 = 独立表 `app_membership_audit`（§3.7），不进 `api_write_audit`**：C7 审计表 `api_key_id NOT NULL` 且无角色 diff 字段，塞用户态 = 改 C7 锁定契约表（跨契约代价）+ 审计语义失真；审计纪律逐字复用 C7 先例（同事务落库含被拒操作、只增不改不删、requestId 贯穿、不含请求体），另加 `old_role`/`new_role` diff 列（授权变更审计的核心价值 = 谁在何时把谁的权限从什么改成了什么）。（证据：`app_membership_audit`、§3.7）
- [ ] 运维形态（终局拍板代价如实登记）：分配 = 带 JWT 的 admin 调端点（有鉴权/审计/幂等），本批**无成员管理 UI**（端点经 openapi.yaml 文档化，可用脚本/curl）；UI 触发条件 §11。重签版「种子脚本 upsert」方案废弃，`db/seed-app-memberships.sql` 不再产出。（证据：§6.5、§11）

### 3.7 `app_membership_audit`（membership 变更审计，新表；纪律 = C7 §3.3 先例同款）

```sql
-- 审计纪律（逐字复用 C7 api_write_audit 先例）：同事务落库（含被拒操作 403/404）；不含请求体；
-- 只增不改不删（无 UPDATE/DELETE 代码路径）；requestId 与信封贯穿（E16 同源）。
-- 不进 TenantLineConfig.TENANT_TABLES：tenant_id 由写入方显式携带（对齐 C7 审计表同款豁免，E09）。
CREATE TABLE IF NOT EXISTS app_membership_audit (
    id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id      uuid        NOT NULL,
    operator_id    uuid        NOT NULL,   -- 操作者 users.id（JWT sub）
    target_user_id uuid        NOT NULL,   -- 被 操作的成员 users.id
    app_id         uuid        NOT NULL,
    action         varchar(16) NOT NULL,   -- upsert | remove
    old_role       text        NULL,       -- 变更前角色；新授权为 NULL
    new_role       text        NULL,       -- upsert 后角色；remove 为 NULL（diff 列，审计核心价值）
    request_id     varchar(64) NOT NULL,
    status_code    int         NOT NULL,   -- 2xx 成功；403/404 被拒操作也记
    created_at     timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_mem_audit_tenant_time ON app_membership_audit (tenant_id, created_at);
CREATE INDEX IF NOT EXISTS idx_mem_audit_target ON app_membership_audit (tenant_id, target_user_id, created_at);
-- 回滚（仅本地/测试）：DROP TABLE app_membership_audit;
```

- [ ] 审计与业务写入**同一事务**（E04）：membership 变更与审计行原子落库，不可抵赖；被拒操作（403 无权 / 404 目标不存在）也落审计（授权面攻击尝试可见）。（证据：`app_membership_audit`、E04）
- [ ] 表不进 `TENANT_TABLES`（对齐 C7 审计表豁免先例）：tenant_id 显式携带；读路径只允许审计查询（MVP 无审计查询端点，SQL 运维面）。（证据：§3.7 注释、§5.3）

---

## 4. 权限点清单与角色矩阵（契约核心）

### 4.1 权限点封闭枚举（16 个，不变；新增须回本文件签发）

| 权限点 | 语义 | 端点落位 | admin | editor | viewer | 解析域 |
|---|---|---|---|---|---|---|
| `app:manage` | 建/改/删应用 | #1、#13、#14 | Y | N | N | #1 租户级；#13/#14 app 域 |
| `app:read` | 目录与应用详情 | #2、#12 | Y | Y | Y | #12 租户级；#2 app 域 |
| `draft:write` | 写共享草稿（含导入） | #3、#11 | Y | Y | N | app 域 |
| `draft:read` | 读共享草稿 | #4 | Y | Y | Y | app 域 |
| `revision:create` | 提交 revision（冻结编译门禁） | #5 | Y | Y | N | app 域 |
| `release:publish` | 发布 release | #6 | Y | **Y（裁定值，初版 N）** | N | app 域 |
| `release:read` | 读 release/bundle | #7、#8、#15 | Y | Y | Y | app 域 |
| `pointer:read` | 读激活指针 | #9 | Y | Y | Y | app 域 |
| `pointer:activate` | 激活发布（切线上版本） | #10 | Y | N | N | app 域 |
| `apikey:manage` | 创建/吊销 API Key | #19、#21 | Y | N | N | 租户级 |
| `data:write` | 业务行写 | #22、#25、#26 | Y | Y | N | app 域 |
| `data:read` | 业务行/查询读 | #23、#24、#27 | Y | Y | Y | app 域 |
| `flow:run` | 手动触发流程 | #28 | Y | Y | N | app 域 |
| `flow:read` | 流程执行历史 | #29、#30 | Y | Y | Y | app 域 |
| `webhook:manage` | 流程 Webhook 及 secret | #31、#32、#33 | Y | N | N | app 域 |
| `user:manage` | 用户/角色/membership 管理 | **#35、#36、#37（终签版新增）** | Y | N | N | 租户级（防自利升级） |

### 4.2 矩阵裁决理由（重签版）

1. **`release:publish` = editor（裁定值）**：初版「先收紧后放宽」的放宽路径兑现——矩阵一行变更，代价低（预判成立）。编辑日常流 = 编辑→冻结→发布自主闭环；**`pointer:activate` 仍 admin**：发布可重试可回滚（release 不可变），切线上版本是单点切换动作，二者风险等级不同——分界随裁定一并落定，如需连激活一起放宽须回本文件重签。
2. **`revision:create` 给 editor**：维持初版论证（编辑工作流半程，编译门禁在 revision 侧兜质量）。
3. **`webhook:manage`/`apikey:manage` 收 admin**：维持初版论证（secret 治理与 API Key 同级，editor 可建 webhook = 可自铸入站凭证）。
4. **membership 无专属权限点、管理收 `user:manage` 租户级（终签版修订）**：membership 的读 = `RoleAuthorizer` 内部点查（§5.1）；写 = 管理端点 #35–37（§6.5），权限点 = `user:manage` **按租户级角色判定**——不按 app 域判定：app 级 admin（可能本身是 membership 授予的）可管理 membership = 授权自我繁殖（自利升级）；租户级 admin 是唯一分配权威。不设 `membership:manage` 权限点——挂在 `user:manage` 语义下，避免权限点与分配面两套权威。

### 4.3 检查点落位（逐端点，可机械核查）

- [ ] 全部 29 个用户态端点逐一挂接 `RoleAuthorizer.require(权限点[, appId])`；解析域 = §4.1 逐行对应：**带 `{appId}` 路径参数的端点按 effective role（§3.4）判定；#1/#12/#19/#21 与 #35–37（membership 管理，防自利升级）按租户级角色判定**。（证据：`RoleAuthorizer.require`）
- [ ] `#34`（Webhook 入站）不挂角色检查：认证域是 `X-Hook-Secret`，主体非用户。（证据：§4.1 排除行）
- [ ] key 态不进 `RoleAuthorizer`：授权边界 = C7 开放面圈定，逐字节不变（§7.4）。（证据：§7.4）
- [ ] `#12` 目录（租户级判定）的行为**零变化**：membership 不限制目录可见性（裁定确认 §17-5）——viewer 仍见全部 app；`app:read` 在 #2/#12 均 Y，任何角色可读任何 app 详情。（证据：§4.1 `app:read` 行）

---

## 5. 检查点单点：RoleAuthorizer

### 5.1 单点契约

- [ ] `RoleAuthorizer` 两形态：`require(PermissionPoint)`（租户级）与 `require(PermissionPoint, UUID appId)`（effective role）；不满足抛 `ForbiddenException` → 403 `FORBIDDEN{permission}`。（证据：`RoleAuthorizer`、`ForbiddenException`）
- [ ] effective role 解析实现：租户级 role 取自 claim（零查库，§6.1）；membership 一次索引点查 `SELECT role FROM app_membership WHERE tenant_id=? AND app_id=? AND user_id=? AND deleted_at IS NULL`（uq 索引命中，**每请求至多一次**，不做跨请求缓存——无失效负担，代价 ≈ 1 索引点查）。（证据：`effectiveRole`）
- [ ] Controller 调用形态限定为权限点常量（+路径 appId）；控制器内禁止自行读角色/比较角色字符串/直查 membership。（证据：§5.3 门禁）
- [ ] 非用户态分派（env 直通、key 态、auth 端点、#34）收敛在 `RoleAuthorizer` 内部。（证据：§7）

### 5.2 形态边界（两条永久边界的 RBAC 延伸）

- 权限 = 封闭枚举 × 固定矩阵 × §3.4 单调取大规则。**禁止**：权限表达式字符串、SpEL/Casbin/策略引擎、运行时可变矩阵、按资源实例（页面/数据行）动态判定。
- 判定输入只有三个：`role`（claim）、membership（一次点查）、`PermissionPoint` 常量。不读请求体、不读资源状态做权限判定。

### 5.3 机械核查（门禁增量）

- [ ] 角色字面量（admin/editor/viewer）与 `PermissionPoint` 引用只允许出现在 `RoleAuthorizer` 及其枚举定义单文件；Controller/Service 出现即 P1 违规。（证据：gates 新规则）
- [ ] `app_membership` 的**读**只允许出现在 `RoleAuthorizer` 单点（写只允许出现在部署面 SQL）——membership 查询逃逸出单点 = 权限逻辑分叉，与 E09 越权同级违规。（证据：`app_membership` 引用面核查）
- [ ] 例外白名单：`UserDo`/`AppMembershipDo`/`AppMembershipAuditDo`（存储）、`JwtCodec`（claim 写入）、auth 响应装配（claim 透传）、`MembershipService`（经 `user:manage` 端点写 membership 与审计行——写面单点，读面仍只在 RoleAuthorizer）。（证据：白名单登记）

---

## 6. API 契约扩展（本批唯一签发人：架构师）

### 6.1 access token 加 `role` claim

```json
{ "sub": "<users.id>", "tid": "<users.tenant_id>", "role": "admin|editor|viewer", "iss": "dimlu", "aud": "dimlu-api", "iat": ..., "exp": ... }
```

- claim 只承载**租户级角色**；app 级 effective role 由 `RoleAuthorizer` 现算（membership 升降**即时生效**——易变值不进 token；15 分钟陈旧窗口只覆盖租户级降权）。（证据：§3.4、§5.1）
- 验证顺序第六步：`role` claim 存在且 ∈ 三值，否则 401 `reason:invalid_token`（**缺 role 的旧 token = 无效 token**，不降级为 viewer——签名有效但语义不全的 token 不许进系统）。（证据：`role` claim）
- refresh 时以 users 行重签（租户级变更 15 分钟内生效下界）。

### 6.2 auth 端点响应加法扩展（对 P2-SPEC-JWT §4.2 #16/#17 加法）

- login/refresh 响应增 `"role"` 字段（租户级，与 claim 同值）。**不含 membership 明细**（N×M 面不进会话响应；前端按 §9 显隐只用租户级 role + 403 反馈）。（证据：`user.role`）
- 契约流程：本扩展由本文件签发（加法向后兼容），P2-SPEC-JWT §17 变更记录由主理人同步登记；既有字段零改动。

### 6.3 新错误码 `FORBIDDEN`（403）

| code | HTTP | 语义 | 必带 `data` |
|---|---|---|---|
| `FORBIDDEN` | 403 | 已认证用户态请求，但 effective role 不含所需权限点（含 membership 不足） | `{permission: "<权限点>"}` |

- **与 404 二分**：跨租户 → 404 逐字节无泄漏（TenantLine 层不变）；租户内角色/membership 不足 → 403。403 体不含角色名/membership 状态，只含权限点。（证据：§6.3）
- membership 不足与角色不足**共用 403 一码一形态**（不区分「缺租户角色」与「缺 app membership」——区分即向主体泄露 membership 存在性，无必要）。（证据：`FORBIDDEN` 单形态）

### 6.4 端点总量：**+3**（终签版修订，推翻重签版「零新增」）

- [ ] membership 管理端点三件套 #35–37（契约 §6.5）；#38 起编号留后续批次。（证据：§6.5）
- 修订登记：重签版 §6.4 曾签「零新增」；终局拍板分配面 = 管理端点后修订（§18）。`user:manage` 权限点获得 API 面（仅 #35–37）；用户开户仍无端点（users 只能经种子脚本开通，§3.3——**开通面与管理面分治**：能进系统的用户仍由部署面控制，端点只管已有用户在 app 内的角色）。

### 6.5 membership 管理端点契约（终签版新增，#35–37）

| # | Method / Path | 认证与授权 | 请求 | 成功 | 错误码 |
|---|---|---|---|---|---|
| 35 | `GET /api/v1/apps/{appId}/members` | 用户态 Bearer；`user:manage` **租户级**判定（admin only） | query `page`、`limit`(≤100) | 200 分页 `{items:[{userId, role, createdAt, updatedAt}], total, page, limit, hasMore}` | `VALIDATION_FAILED`(400)、`FORBIDDEN`(403)、`NOT_FOUND`(404，跨租户 app) |
| 36 | `PUT /api/v1/apps/{appId}/members/{userId}` | 同上 | body `{role: "admin"\|"editor"\|"viewer"}` | **200** `{userId, role, createdAt, updatedAt}`（新建/变更/复活同形；同 role 重放 = 幂等 noop 返回当前态） | `VALIDATION_FAILED`(400/422，role 非法值)、`FORBIDDEN`(403)、`NOT_FOUND`(404，目标用户跨租户/不存在) |
| 37 | `DELETE /api/v1/apps/{appId}/members/{userId}` | 同上 | — | **200** `{userId}`（置 `deleted_at` 软删） | `FORBIDDEN`(403)、`NOT_FOUND`(404，不存在或已摘除——重复摘除第二次 404，对齐 AC-OA-04 先例) |

端点裁决四条（架构师定案理由，供评审否决）：

1. **PUT upsert 三合一**（新建/变更角色/复活软删行）：REST 语义下 PUT 天然幂等，一次端点覆盖分配面全部写需求，不做 POST/PATCH 双端点（角色变更 = 授权 upsert 的同一动作，拆开反增语义面）。
2. **DELETE 第二次 404**：对齐 C7 吊销先例（AC-OA-04 重复吊销第二次 404）——资源已不存在语义，不做幂等 noop（避免掩盖重复调用异常）。
3. **目标用户校验在 Controller 前**：`{userId}` 必须是本租户 users 行（跨租户/不存在统一 404 逐字节无泄漏，P1 §4.3 惯例）；membership 行软删后 PUT 同 userId = 复活（deleted_at 置 NULL + role 更新）。
4. **不限制自我操作与最后一份授权**：admin 可摘除自己的 membership/降自己的 role（自伤 = 自愿，租户级 admin 下限保证兜底）；「至少一个成员」是 UI 约束不进服务端契约（P2 §12-2 先例）。

- [ ] 三端点**不纳入 C7 开放面**：key 态 404（授权管理是人的操作面，机器主体无资格）；`/internal/**` 不涉及。（证据：`ApiKeyOpenApiGate` 惯例）
- [ ] 审计：三端点全部操作（含被拒 403/404）与 membership 变更**同一事务**落 `app_membership_audit`（§3.7）。（证据：`app_membership_audit`、E04）
- [ ] `docs/api/openapi.yaml` 增补 #35–37（含 `FORBIDDEN`/role claim/`app_membership` schema），实现批随 AC-RBAC-33 提交。（证据：`openapi.yaml`）

---

## 7. 双模式 RBAC 语义

### 7.1 mode=env：全权限直通

- [ ] env 模式 `RoleAuthorizer` 直通（不查 membership、不读 claim）；全部端点行为与批次 4 逐字节一致。env 的 sub 是常量 UUID 无真实用户行，membership 对 env 主体无意义。（证据：`dimlu.auth.mode`）
- [ ] env 模式共编退化自然成立：单用户，共享草稿 = 自己的草稿，行为与现状逐字节一致。（证据：§8.2）
- env 模式无 RBAC 语义可选（D6）：直通即 env 弃用态的一部分，弃用告警（P2 §7.2）继续覆盖；env 退役时直通分支随之消亡，无迁移负担。

### 7.2 mode=jwt：矩阵强制

- [ ] 全部 §4.3 端点强制 `require()`；无 role claim 401；不足 403。（证据：AC 清单）
- [ ] users.role / membership.role 双 CHECK 封闭 + claim 封闭校验（不信任列约束以外来源）。（证据：`ck_users_role`、`ck_membership_role`）

### 7.3 切换与升级矩阵

| 部署形态 | 升级动作 | 行为变化 |
|---|---|---|
| env 模式存量 | §3.3 DDL + §8.5 迁移 + 重启 | **权限面零变化**（直通）；draft 合并对单用户部署 = 无操作（本来就一份） |
| jwt 模式存量 | 同上 + seed 模板更新 | 存量用户全 admin → 权限零减损；draft 多稿合并（§8.5，破坏性知情项）；每人最多一次重登（claim 滚动） |

### 7.4 API Key 态立场

- key 无角色无 membership；授权边界 = C7 开放面 14 端点圈定，逐字节不变。key 态写共享草稿走同一乐观锁/409 仲裁链（C7 §4.5 已有语义），与共编天然兼容——机器主体也是「共编者」，冲突裁决语义同一。（证据：§7.4、C7 §4.5）

---

## 8. 草稿共编全链设计（裁定值落地）

### 8.1 模型：draft 与用户解耦，一 app 一共享草稿

- [ ] 唯一约束 `uq_draft_owner` → `uq_draft_app`（§3.5）；活跃草稿按 app 唯一，全部 effective-editor 共编同一行。（证据：`uq_draft_app`）
- [ ] 读路径 #4：`GET /api/v1/apps/{appId}/draft` 返回该 app 唯一活跃草稿（app 键控，不再 owner 键控）；无草稿仍 404。**任一角色（含 viewer）可读共享草稿**（矩阵 `draft:read` 三值 Y，「owner 才可读」叠加作废）。（证据：§4.1 `draft:read`）
- [ ] 写路径 #3/#11：app 键控 + 乐观锁；`draft.user_id` 仅记录创建者。（证据：§3.5）
- [ ] 服务层改造点收敛三处（实现注记级，不改契约字段）：`findByOwner` → `findByApp`、`casUpdate(appId, userId, ...)` → `casUpdate(appId, ...)`、`DraftImportService` 三处 owner 键同改。（证据：`findByApp`、`casUpdate`）

### 8.2 乐观锁多人语义（服务端零新机制）

- [ ] 并发写冲突 = 既有 409 `REVISION_CONFLICT` + `currentVersion`（P1 §4.3），语义逐字节不变；共编下其地位从「异常路径」升为「日常路径」。（证据：`REVISION_CONFLICT`、`currentVersion`）
- [ ] 幂等链不变：#11 import 仍走 Idempotency-Key（P1 §4.4），同版本幂等重放语义不变。（证据：`Idempotency-Key`）
- [ ] revision 链零 DDL 改动：单共享稿下 `uq_revision_draft` 自动收紧为 (tenant, app, draft_version) 唯一，约束更严无需改。（证据：`uq_revision_draft`）
- [ ] E04 事务边界不变：draft 写 + revision 创建的既有事务划分不动。（证据：E04）

### 8.3 冲突 UX（前端，终局拍板落定：409 二选一）

- [ ] 409 后前端二选一弹层（不做自动重试、不做静默覆盖）：
  - **覆盖**：以响应中 `currentVersion` 重发本地内容（= C7 §4.5 既有仲裁路径「显式覆盖自负其责」的前端化）；
  - **让步**：丢弃本地编辑，加载服务端最新草稿。
- [ ] 弹层文案基线：「他人已保存新版本」+ 两个动作按钮；不显示对方身份（不引入 presence/在线状态子系统）。（证据：409 二选一）
- [ ] **永不做**：三方合并、自动 last-write-wins、实时协同（OT/CRDT）——触发条件 §11。（证据：§11）
- [ ] viewer 收 403 兜底：提示「当前账号为只读角色」，不跳登录不清数据。（证据：`FORBIDDEN`）

### 8.4 RBAC × 共编合成语义（两裁定值的交叠裁决）

- [ ] 权限点**不新增**：共编不改矩阵，只改主体解析——「谁可编辑草稿」由 effective role（§3.4）决定；草稿已 app 化，membership 与草稿**同域**，合成无第二套规则。（证据：§4.1 与 §3.4）
- [ ] 合成细则：
  - 租户 viewer + app membership editor → 可写共享草稿（该 app 内），目录上其他 app 仍只读；
  - 租户 editor 无 membership → 所有 app 可编辑（max 下限 editor）；
  - 409 冲突裁决对全部 effective-editor 一致，**先到先得 + 显式覆盖**，无角色加权——「admin 的覆盖优先于 editor」不存在，避免权限与内容仲裁两套语义纠缠。
- [ ] 初版「draft:read owner 单键自然 404」脚注作废：草稿 app 化后 `draft:read` 是真授权面（viewer 也可读共享稿）。（证据：§14 AC-RBAC-05）

### 8.5 存量草稿合并迁移（破坏性，§17-4 用户知情项）

- [ ] **survivor 规则（裁定确认 §17-4）**：每 (tenant, app) 保留 `updated_at` 最新的活跃草稿为共享稿；同 app 其余活跃草稿 `deleted_at = now()` 软删（**内容可恢复**：行保留，重加 = 清 deleted_at）。（证据：§8.5、`deleted_at`）
- [ ] 迁移校验：迁移后每 app 活跃草稿数 ≤1；survivor 的 version/document_hash 逐字节不变；`SELECT tenant_id, app_id, count(*) FROM draft WHERE deleted_at IS NULL GROUP BY tenant_id, app_id` 无 >1 行。（证据：`uq_draft_app`）
- [ ] 迁移登记入 §3.3 DDL 块执行序（3.3 → 8.5 → 重启）；回滚（仅本地/测试）= 清 deleted_at 恢复 + 换回旧索引。
- [ ] **用户知情声明**：未被保留的个人草稿内容在 UI 上不可再访问（需 SQL 恢复）；这是共编裁定的直接数据代价，弹卡时随 §17-4 一并呈现。（证据：§17-4）

---

## 9. 前端触点（可见性 + 冲突 UX，非安全边界）

- [ ] `auth-token.ts` 增 role 读取（login/refresh 响应与 claim）；env 模式 role 恒空 → 全部权限 UI 零影响。（证据：`hasSession` 同款）
- [ ] 权限可见性（按**租户级 role** 显隐；app 级差异以 403/成功响应修正，前端不做 membership 预判）：

| role | 编辑器 | 目录/菜单 |
|---|---|---|
| admin | 全功能 | 全部 |
| editor | 编辑/冻结/发布可用；激活按钮隐藏 | 无 API Key/Webhook 管理入口 |
| viewer | 编辑器只读（共享稿可看不可编） | 无管理入口 |

- [ ] 可见性不是安全：前端隐藏 + 服务端 403 双保险；membership 级差异（租户 viewer 在某 app 可编辑）出现时以前端收到 403/成功响应为准修正状态——前端不维护 membership 副本。（证据：§3.4、§9）
- [ ] **无成员管理 UI（终签版登记）**：管理端点 #35–37 经 openapi.yaml 文档化供脚本/运维调用；admin 菜单本批无「成员管理」入口。UI 触发条件 §11（admin 分配操作体感负担或随 C6 数据后台一并评估）。（证据：§6.5、§11）
- [ ] 冲突弹层 = §8.3 契约（两按钮、无对方身份、无自动行为）。（证据：§8.3）
- [ ] viewer 403 兜底提示不变。（证据：§8.3 末条）

---

## 10. 与既有安全面的关系

- [ ] E08 豁免注释语义二次收窄：「认证由拦截器承担（P2 §9）；授权由 RoleAuthorizer 承担（P4-SPEC-RBAC §4.3）；mode=env 沿用 P1 §1.3 显式风险」。（证据：E08 注释改写）
- [ ] C2 §15-5 联动闭环：行级权限触发条件升级为「应用级 membership 实际投用后」（§11）。
- [ ] 两条永久边界不受影响：RBAC 不向 `ApplicationSchema` 添加权限字段、不向流程声明/谓词添加权限表达式；`extensions` 零新增命名空间。（证据：AC-RBAC-22）
- [ ] AC-OR-12 / FlowRunAccessService 不变：`flow:run`/`flow:read` 检查在其上游 Controller，引擎单点内零角色逻辑。（证据：§5.3 白名单不含 flow 包）
- [ ] P1 §4.1 #3/#4/#11 与 P1/P2 契约文本中「一人一稿」相关表述：以本文件为准（活规格澄清登记于 §18）；`uq_draft_owner` 字样引用以 §3.5 换绑为准，既有 AC 中「一人一稿」判定由 §14 新 AC 覆盖。（证据：§18）

---

## 11. 明确不做（每条带原因 + 触发条件）

| 不做 | 原因 | 触发条件（回本文件重签） |
|---|---|---|
| 页面级权限 | competitor-matrix：竞争差异非入场费；页面级权限 = 声明内嵌权限语义 = 逼近权限表达式禁区 | membership 投用且有页面级真实需求 |
| 数据行级权限 | C2 §15-5 已签后置 | 应用级 membership 实际投用后 |
| 三方合并 / 实时协同（OT/CRDT） | 全新 diff/merge 或同步子系统，非 MVP 体量；409 二选一已覆盖 MVP 冲突面 | 冲突频率实证高发且二选一 UX 被抱怨 |
| 自动 last-write-wins | 静默丢数据 | 永不做 |
| membership 管理端点 / 角色 UI 中的**成员管理 UI** | 端点 #35–37 已就位（§6.5）；UI 是呈现层增量非安全面，避免本批前端膨胀 | admin 对 curl/脚本分配体感负担，或随 C6 数据后台一并评估 |
| 用户开户端点 | **开通面与管理面分治**（§6.4）：users 只能经种子脚本开通（进人 = 部署面信任操作），端点只管已有用户在 app 内的角色 | 开放注册（随 IP 限流解除条件一并回签） |
| membership 限制目录可见性 | #12 行为零变化纪律；「看不见的 app」引入可见性 UX + 404/403 混淆 | 「app 对特定人保密」真实需求（届时 #12 语义回签） |
| 自定义角色 / app 级专有角色 | 权限点 16 个，组合空间过度设计 | 「财务只看报表不能导出」类真实组合需求 |
| 权限表达式 / DSL / 策略引擎 | 两条永久边界同源否决 | 永久不做 |
| membership deny（按 app 收权） | 单调取大保持审计单规则；收权 = 摘行/降租户级，已是完整能力 | 「保留租户 admin 但对某 app 降权」需求（届时回签叠加规则） |
| API Key scope 化 | C7 §11 已登记 | 多集成方差异化读写实证 |
| token 版本号/黑名单 | 15 分钟窗口显式接受；黑名单 = 变相 session | 降权攻击面实证 |

---

## 12. 迁移与兼容

### 12.1 存量部署升级（执行序：§3.3 DDL → §8.5 合并 → seed 模板 → 重启）

1. 备份 → users.role DDL → app_membership 建表 → app_membership_audit 建表 → draft 合并迁移 + `uq_draft_app` 换绑 → 校验（§8.5）。
2. env 部署：完成（直通零变化）。jwt 部署：重启；存量用户全 admin 权限零减损；每人最多一次重登（claim 滚动）。
3. 新部署：seed-users.sql（含 role 列）执行；membership 空表起跑合法（全租户级角色），分配经 #35–37 端点进行。

### 12.2 存量数据

- users：一列加法（DEFAULT 承接），零行变更。
- draft：**唯一的数据变更点**——多稿合并（§8.5），survivor 逐字节不变、其余软删；revision/release/data_rows/flow 零变更（revision 经 draft_id 外键天然指向 survivor）。
- app_membership / app_membership_audit：新表零存量。

### 12.3 兼容性边界（对既有契约的变更清单）

| 既有契约 | 本批变更 | 性质 |
|---|---|---|
| P2 §5.1 token payload | + `role` claim | 加法（缺失旧 token 401 = 一次重登，§7.3 登记） |
| P2 §4.2 #16/#17 响应 | + `role` 字段 | 加法，向后兼容 |
| 错误码集 | + `FORBIDDEN`(403) | 加法 |
| P1 §4.1 #4 draft 读取 | owner 键 → app 键（共享稿） | **语义变更**（单用户部署行为不变；多用户部署经 §8.5 迁移收敛） |
| P1 §4.1 #3/#11 draft 写入 | owner 键 → app 键 | 语义变更（乐观锁/幂等机制不变） |
| schema.sql `uq_draft_owner` | → `uq_draft_app` | DDL 变更（§8.5 迁移伴生） |
| 端点行为 | jwt 模式下角色不足 401→403 | 无存量破坏（存量用户全 admin） |

---

## 13. 能力缝三角

| 能力 | 定义 | 实现 | 消费者 | 默认值 | 失败语义 |
|---|---|---|---|---|---|
| 租户级角色判定 | `PermissionPoint` × 矩阵（§4.1） | `RoleAuthorizer.require(pt)` | 无 appId 端点 Controller | env 直通 | 不足 403 `FORBIDDEN{permission}` |
| app 级 effective role | §3.4 单调取大 | `RoleAuthorizer.require(pt, appId)`（membership 一次点查） | 全部带 appId 端点 Controller | 无 membership 行 = 退化租户级 | 不足 403，同形态不区分缺失原因 |
| role claim 签发/校验 | §6.1（仅租户级） | `JwtCodec` + 验证第六步 | `RoleAuthorizer`、auth 响应、前端 | TTL 900s | 缺失/非法 401 `invalid_token` |
| 角色存储 | users.role CHECK | DDL + seed-users 模板 | 登录/刷新重签 | DEFAULT 'admin'（迁移工件） | CHECK 封闭 |
| membership 存储/分配 | `app_membership` 表 + 管理端点 #35–37（§3.2/§6.5） | `MembershipService` + 审计同事务 | `RoleAuthorizer` 点查、admin 调用方 | 空表 = 全租户级 | 403 无权/404 目标不存在；审计含被拒操作 |
| membership 变更审计 | `app_membership_audit`（§3.7，C7 纪律同款） | 同事务落库（E04） | SQL 运维面（MVP 无查询端点） | — | 只增不改不删；无 UPDATE/DELETE 路径 |
| 共享草稿 | 一 app 一稿（§8.1） | `uq_draft_app` + app 键控 service | #3/#4/#11 全部调用方 | 无稿 404 | 409+currentVersion（既有） |
| 冲突 UX | 409 二选一（§8.3） | 前端弹层 | 编辑器 | 无自动行为 | 覆盖自负其责 / 让步加载最新 |
| 前端可见性 | §9 显隐规则 | `auth-token.ts` role | 编辑器/菜单 | env 恒空 | 403 兜底提示 |

---

## 14. 验收标准（EARS，33 条，每条带证据）

- [ ] **AC-RBAC-01**（ubiquitous）系统应保证 `users.role` 与 `app_membership.role` 取值封闭于 {admin,editor,viewer}（双 CHECK），存量行经 DEFAULT 'admin' 承接、users 行数不变。（证据：`ck_users_role`、`ck_membership_role`、§3.3）
- [ ] **AC-RBAC-02**（event）当 jwt 模式下租户 admin 调用 #6（发布）时，系统应正常发布（与批次 4 行为一致）。（证据：`release:publish`）
- [ ] **AC-RBAC-03**（event）当 effective editor（租户 editor 或 membership editor）调用 #6 时，系统应正常发布（裁定值：发布权放宽 editor）。（证据：§4.1 `release:publish` 行）
- [ ] **AC-RBAC-04**（unwanted）若 editor 调用 #10（激活指针）或 viewer 调用 #6/#3/#22/#28，则系统应返回 403 `FORBIDDEN` + `{permission}`，响应不含角色名与 membership 状态。（证据：`FORBIDDEN`、§6.3）
- [ ] **AC-RBAC-05**（event）当 viewer 调用 #4（读共享草稿）、#8（bundle）、#27（数据查询）或 #12（目录）时，系统应正常响应。（证据：§4.1 `draft:read`/`release:read`/`data:read`）
- [ ] **AC-RBAC-06**（event）当租户 viewer 用户持有某 app 的 membership editor 行时，该用户对**该 app** 的 #3/#22/#28 应成功；对同租户**其他 app** 的同端点应 403。（证据：§3.4 单调取大、§5.1）
- [ ] **AC-RBAC-07**（unwanted）若租户 admin 的 membership 行为 viewer，则该用户在各 app 仍应为 admin（max 语义，membership 不降权）。（证据：§3.4、§11 deny 不做）
- [ ] **AC-RBAC-08**（unwanted）若 jwt 模式下 access token 缺 `role` claim 或 role 非法值，则系统应返回 401 `reason:invalid_token`，不降级为任何角色。（证据：§6.1 第六步）
- [ ] **AC-RBAC-09**（event）当 `refresh` 成功时，系统应以 users 行当前 role 重签并在响应返回 `role` 字段。（证据：`user.role`、§6.2）
- [ ] **AC-RBAC-10**（ubiquitous）系统应保证跨租户访问仍 404 逐字节无泄漏；403 仅用于租户内角色/membership 不足，二者不混淆。（证据：AC-JWT-10 不变、§6.3 二分）
- [ ] **AC-RBAC-11**（ubiquitous）系统应保证 mode=env 下全部端点行为与 P4 批次 4 逐字节一致（`RoleAuthorizer` 直通、不查 membership、共享草稿单用户行为不变）。（证据：`dimlu.auth.mode`、§7.1）
- [ ] **AC-RBAC-12**（ubiquitous）系统应保证 key 态（X-Api-Key）行为逐字节不变：不经 `RoleAuthorizer`、开放面圈定不变、非开放端点 404 不变、写冲突走同一 409 仲裁链。（证据：§7.4、C7 §4.5）
- [ ] **AC-RBAC-13**（ubiquitous）系统应保证角色判定与 membership 读取只发生在 `RoleAuthorizer` 单点（白名单除外）；Controller/Service 不出现角色字面量与 membership 直查。（证据：§5.3 门禁）
- [ ] **AC-RBAC-14**（event）当租户 admin 调用 #36（PUT members upsert）时，系统应完成 新建/变更/复活 三形态之一并返回 `{userId, role, createdAt, updatedAt}`；同 role 幂等重放应返回 200 当前态（noop）。（证据：§6.5、`AppMembershipController`）
- [ ] **AC-RBAC-15**（unwanted）若 effective editor（含 app 级 membership admin）调用 #35/#36/#37，则系统应返回 403 `FORBIDDEN`（`user:manage` 按**租户级**判定——防自利升级，app 级 admin 无资格管理授权面）。（证据：§3.6 防升级裁决、§4.3）
- [ ] **AC-RBAC-16**（event）当 #36/#37 被调用时（含 403/404 被拒），系统应在**同一事务**落 `app_membership_audit` 行（operator/target/app/action/old_role/new_role/request_id/status_code）；审计表无 UPDATE/DELETE 代码路径。（证据：`app_membership_audit`、E04、§3.7）
- [ ] **AC-RBAC-17**（event）当 #37 摘除成员后重复调用时，系统应第二次返回 404（对齐 AC-OA-04 重复吊销先例）。（证据：§6.5 裁决 2）
- [ ] **AC-RBAC-18**（unwanted）若 #36 的 `{userId}` 指向跨租户或不存在用户，则系统应返回 404 逐字节无泄漏。（证据：§6.5 裁决 3）
- [ ] **AC-RBAC-19**（event）当两个 effective editor 并发 PUT 共享草稿（#3，同一 version 起点）时，后到者应收到 409 `REVISION_CONFLICT` + `currentVersion`；以 `currentVersion` 重发应成功（显式覆盖），以旧 version 重发应再次 409。（证据：§8.2、`REVISION_CONFLICT`、`currentVersion`）
- [ ] **AC-RBAC-20**（event）当 editor A 保存后 editor B 执行 #11 导入时，Idempotency-Key 幂等语义与单用户场景逐字节一致。（证据：`Idempotency-Key`、P1 §4.4）
- [ ] **AC-RBAC-21**（ubiquitous）系统应保证迁移后每 (tenant, app) 活跃草稿 ≤1；survivor 的 version/document_hash 逐字节不变；被合并草稿行软删可恢复。（证据：`uq_draft_app`、§8.5 校验 SQL）
- [ ] **AC-RBAC-22**（ubiquitous）系统应保证 RBAC 不向 `ApplicationSchema` 添加权限字段、不向流程声明/谓词添加权限表达式、`extensions` 零新增命名空间。（证据：§10、两条永久边界）
- [ ] **AC-RBAC-23**（ubiquitous）系统应保证 #12 目录行为零变化（membership 不限制可见性，任何角色可见全部 app）。（证据：§4.3、§11）
- [ ] **AC-RBAC-24**（event）当租户 admin 被降为 viewer（部署面 SQL）后 refresh，系统按 viewer 重签（15 分钟内生效下界）；membership 变更（升降/摘除）**即时生效**（每请求现查，无窗口）。（证据：§5.1 点查、§3.4）
- [ ] **AC-RBAC-25**（ubiquitous）系统应保证 `app_membership` 纳入 TENANT_TABLES、复合唯一/外键以 tenant_id 打头、跨租户 membership 逐字节无泄漏。（证据：`TENANT_TABLES`、E09）
- [ ] **AC-RBAC-26**（ubiquitous）系统应保证 `uq_revision_draft`/`uq_revision_no`/release 链零 DDL 变更，revision 经 draft_id 天然指向 survivor。（证据：§8.2、§12.2）
- [ ] **AC-RBAC-27**（event）当前端收到 409 时，冲突弹层应提供且仅提供「覆盖（以 currentVersion 重发）/ 让步（加载最新）」两动作，无自动重试与静默覆盖。（证据：§8.3）
- [ ] **AC-RBAC-28**（ubiquitous）前端权限显隐只消费租户级 role，不维护 membership 副本；app 级差异以 403/成功响应修正。（证据：§9）
- [ ] **AC-RBAC-29**（event）当登录成功时，响应 `user.role` 与 DB 行一致且与 claim 同值；响应**不含** membership 明细。（证据：§6.2）
- [ ] **AC-RBAC-30**（ubiquitous）所有新增源码应满足：单文件 ≤300 行、分层单向、无 emoji 图标、仅 `lucide-react`、无 `${}` SQL 拼接。（证据：G03/G04/G01/E02/E11）
- [ ] **AC-RBAC-31**（unwanted）若实现中出现权限表达式、策略引擎依赖、DB 存矩阵或 membership deny 逻辑，则门禁应判 FAIL。（证据：`PermissionPoint` 封闭、§5.2/§5.3）
- [ ] **AC-RBAC-32**（ubiquitous）系统应保证 draft 解耦后 `#34` Webhook 入站、auth 三端点、`/internal/**` 认证域零变化。（证据：§4.3 排除行、C7 §2.3）
- [ ] **AC-RBAC-33**（ubiquitous）系统应保证 `docs/api/openapi.yaml` 覆盖 #35–37（含 `FORBIDDEN` 错误码、role claim、members schema）且与本章契约字段逐字段一致。（证据：`openapi.yaml`、AC-OA-11 文档纪律同款）

---

## 15. 门禁映射（增量）

| 规则 | 落地位置 | 门禁 |
|---|---|---|
| 角色判定 + membership 读取单点化 | `RoleAuthorizer` + grep 白名单（含 membership 引用面核查） | §5.3 新规则 |
| 越权二分 | 拦截器 + RoleAuthorizer | E09 语义扩展登记 |
| membership 复合唯一/外键带租户 | `app_membership` DDL | E09/E17 |
| membership 变更审计同事务 | `app_membership_audit`（E04） | E04/E16（requestId 贯穿） |
| 端点入口校验 | #35–37 Controller（role 枚举/分页/目标用户存在性） | E01/E02 |
| draft 索引换绑迁移校验 | §8.5 校验 SQL | B 系列（迁移校验登记） |
| 幂等/事务 | 无新写端点；共编复用既有链 | E15/E04 零增量 |
| 配置 fail-fast | 无新配置项 | E18 零增量 |
| 单文件/分层/图标 | `RoleAuthorizer`、`AppMembershipDo` 等新文件 | G03/G04/G01 |

---

## 16. 术语三行制

```
[术语] 租户级三角色 + 应用级 membership
[人话] 公司里每人有个职级（admin/editor/viewer）；某个项目还可以单独给人发工作证，让他在这一个项目里权限更大
[决定] users.role 单列 + app_membership 表；生效规则 = 单调取大，membership 只能升不能降
[代价] 中：分配面无 UI，每次发证 = 改脚本跑 SQL（≤50 人可承受）；后补 UI 是加端点不是改模型

[术语] 单调取大
[人话] 两张证件取大的那张管用——公司职级和项目工作证，哪个高听哪个
[决定] effective = max(tenant, app)；deny 不存在
[代价] 低：收权 = 摘行或降职级，已覆盖全部场景；换来权限审计只有一条规则

[术语] 共享草稿
[人话] 一个应用一份正在编辑的稿子，有编辑权的人都在同一份上写
[决定] draft 与用户解耦（一 app 一稿）；user_id 只记创建者
[代价] 高：存量多份个人稿要合并（保留最新，其余软删可恢复）——本批唯一的破坏性数据操作

[术语] 409 二选一
[人话] 两个人同时改一份稿，后保存的会被拦下：要么用我的盖上去，要么看最新版再说
[决定] 复用既有 409+currentVersion；前端两按钮，无自动行为，无三方合并
[代价] 低：服务端零新机制；换来永不静默丢数据；高频冲突时体感繁琐（触发条件登记）

[术语] 权限点
[人话] 每个危险操作发一个编号牌，谁捏着哪些牌写死在一张表里
[决定] 16 个封闭枚举 × 固定矩阵，硬编码在 RoleAuthorizer 单点；无表达式无配置文件
[代价] 低：加权限点 = 加枚举行 + 矩阵列，一次评审；换来永远可机械核查

[术语] 403/404 二分
[人话] 走错公司大门是「查无此人」（404），在自己公司想进机房是「级别不够」（403）
[决定] 跨租户保持 404 防探测；租户内角色/membership 不足 403 并指名权限点
[代价] 低：错误码 +1；换来前端能区分「没登录」和「没权限」

[术语] role claim
[人话] 通行证上印着公司职级，门卫看证不查档案；项目工作证不印在通行证上，门卫现查台账
[决定] claim 只带租户级；membership 每请求现查即时生效
[代价] 低：租户级降权 ≤15 分钟延迟（显式接受）；membership 升降零延迟
```

---

## 17. 待拍板事项：**清零**（终局拍板 2026-12-16 全部落定）

| # | 事项 | 裁定值（2026-12-16 用户拍板） | 落定位置 |
|---|---|---|---|
| 1 | membership 分配方式 | **B. 管理端点**（#35–37，鉴权/审计/幂等三件套设计）——推翻重签版种子脚本倾向 | §3.6/§3.7/§6.5 |
| 2 | 叠加规则 | **A. 单调取大** max(tenant, app)，deny 不存在 | §3.4 |
| 3 | 冲突 UX 形态 | **A. 409 后二选一**（覆盖/让步），知情确认采纳架构师倾向 | §8.3 |
| 4 | 草稿合并 survivor 规则 | **A. 保留每 app updated_at 最新一份**，其余软删可恢复（破坏性已知情确认） | §8.5 |
| 5 | membership 与目录可见性 | **A. 不限制**（#12 零变化，成员制 = 能力加成非访问墙） | §4.3/§11 |
| 6 | 403/404 二分语义 | 跨租户 404 / 租户内不足 403 | §6.3 |
| 7 | role claim 仅租户级 + membership 即时生效 | claim 只带稳定值，易变值现查 | §5.1/§6.1 |
| 8 | env 直通（含共编退化） | Expand 逐字节纪律 | §7.1 |
| 9 | draft 解耦细节 | user_id→created_by 语义、casUpdate 签名、uq 换绑 | §3.5/§8.1 |
| 10 | `pointer:activate` 仍 admin | 发布/激活风险分级（裁定值 #2 的伴生分界） | §4.2-1 |

锁定说明：本批范围变更（如成员管理 UI、用户开户端点、deny 叠加、行级权限）须回本文件重签新 ADR，不得直接改契约字段。

---

## 18. 变更记录（锁定后变更须经架构师签发权 + 主理人同步前后端）

| 日期 | 变更 | 触发 / 签发 |
|---|---|---|
| 2026-12-15 | 初版契约草案签发：租户级三角色 + 一人一稿维持 + 16 权限点矩阵 + RoleAuthorizer 单点 + 403 二分 + role claim + env 直通；待拍板 3+5 项；ADR-0017 提议 | 架构师 高见远（契约草案） |
| 2026-12-16 | **裁定重签**：主理人转达用户拍板，三项与倾向全部相反——#1 含应用级 membership（`app_membership` 表 + 单调取大生效规则）、#2 `release:publish` 放宽 editor（`pointer:activate` 仍 admin）、#3 草稿共编本批做（draft 与用户解耦、一 app 一共享稿、409 二选一 UX、多稿合并迁移）。全文重签：§3.2/3.6 membership 与分配面、§3.5 draft 解耦、§4.1 矩阵重排（一行变更 + 解析域列）、§5.1 appId 感知解析、§8 共编全链（模型/乐观锁/UX/合成/迁移）、§9 前端冲突触点、§12 迁移破坏性登记、§14 AC 18→28 条、§17 待拍板重梳理（原 3 项转裁定值，新 5 项用户过目）、§19 工程量落账、§20 初版论证留档；ADR-0017 同步重签 | 用户拍板（经主理人 2026-12-16 转达）；架构师 高见远 按裁定值重签 |
| 2026-12-16 | **终签**：§17 五项用户过目全部落定（清零）——#1 membership 分配 = **管理端点**（推翻种子脚本倾向：用户选择需鉴权/审计设计的 REST API 分配）：新增 #35–37 三件套契约（§6.5：GET members / PUT upsert / DELETE 软删，`user:manage` **租户级判定防自利升级**裁决、PUT 幂等 noop / DELETE 二次 404 先例对齐、目标跨租户 404）、新增 `app_membership_audit` 审计表（§3.7：C7 纪律同款 + old_role→new_role diff 列，不触碰 C7 锁定的 api_write_audit）；「零新增端点」修订为 +3（§0.2/§6.4）；#3 冲突 UX 409 二选一知情确认采纳。§14 AC 28→33 条（增补端点鉴权/审计/幂等断言 AC-14–18 重编 + AC-33 openapi）；§17 清零表；§19 工程量更新（后端 ≈3 倍初版）；ADR-0017 修订记录同步。待主理人最终锁定卡 | 终局拍板（经主理人 2026-12-16 转达）；架构师 高见远 终签 |
| 2026-12-16 | **契约锁定**：主理人最终签字——membership 管理端点设计（防自利升级/独立审计表）+ 五项可定全按签发确认。头部状态转「已锁定」；ADR-0017 状态由「提议」转「已接受（主理人 2026-12-16 签字）」。范围变更（成员管理 UI、用户开户端点、deny 叠加、行级权限等）须回本文件重签新 ADR，不得直接改契约字段 | 主理人 2026-12-16 签字 | 契约锁定 |

---

## 19. 工程量落账（裁定叠加后的如实账目）

| 维度 | 初版（租户级 + 共编维持） | 重签版（membership + 共编全链） | 增量 |
|---|---|---|---|
| DDL | 1 列 + 1 CHECK | + `app_membership` 新表 + draft 索引换绑 | +1 表 +1 索引迁移 |
| 数据迁移 | 零 | **draft 多稿合并（破坏性）** | 新增迁移脚本 + 校验 + 回滚登记 |
| 后端改动面 | RoleAuthorizer + 拦截器分支 + JwtCodec + auth 响应（≈4 文件级） | 上述全部 + DraftService/DraftImportService owner 键移除（3 处）+ AppMembershipDo/Mapper + effective role 点查 + **membership 管理端点三件套（Controller/Service/审计装配）+ AppMembershipAuditDo/Mapper**（≈12–14 文件级） | **≈3 倍** |
| 前端改动面 | role 读取 + 显隐（2 文件级） | 上述 + 409 冲突弹层 + viewer 只读态兜底（≈4–5 文件级） | ≈2 倍 |
| 种子/部署面 | seed-users 加列 | seed-users 加列（membership 分配走端点，无种子脚本）；users **开通面** / membership **管理面**分治 | ±0 |
| 新增端点 | 0 | membership 管理 #35–37 + `app_membership_audit` 表 + openapi 增补 | +3 端点（Controller/Service/审计装配 ≈3 文件级） |
| AC | 18 条 | 33 条（含端点鉴权/审计/幂等断言 5 条） | +15 |
| 新增风险 | 无 | 草稿合并数据风险（软删缓解）+ 共编日常化后 409 频率体感 + membership 误配面（审计留痕缓解）+ 授权面 API 暴露（租户级判定防自利升级 + 审计含被拒操作缓解） | 四项，均有缓解与登记 |
| 硬冲突判定 | — | **无**：membership（app 域）× 共编（app 域草稿）同域合成，effective role 直接治理共享稿，无叠加语义冲突 | 不构成回炉理由 |

---

## 20. 初版倾向论证留档（裁定已呈报，代价不藏）

1. **租户级倾向**（被裁定推翻）：membership 的 N×M 分配面 + 无 UI 纯 SQL 运维负债真实存在（§3.6 已如实落账）；用户知情选择接受该代价换取「每个 app 独立授权」的能力前置。落账后该倾向不再构成否决理由。
2. **共编维持倾向**（被裁定推翻）：初版论证「共编 = 打开 owner 键 + 乐观锁全链 + 冲突 UX，独立批次体量，捆绑互相拖死」。重签核验结论：乐观锁/409/幂等服务端机制**已契约化且零新造**（P1 §4.1/4.3 + C7 §4.5），实际改造面 = owner 键三处 + 索引换绑 + 一次破坏性迁移 + 前端弹层——比初版估计小，捆绑成立；初版「拖死」风险的主要成分（冲突 UX 产品裁决）以 D8 倾向 + §17-3 弹卡方式解决。工程量倍数如实落账 §19。
3. **发布权收紧倾向**（被裁定推翻）：初版「先收紧后放宽」的放宽路径兑现，矩阵一行变更，代价与预判一致。

---

## 21. 实现注记（后端 贝洛奇 2026-12-16；只注记实现事实，零契约字段变更）

- [ ] **N-1 RoleAuthorizer 落位**：`common/rbac/RoleAuthorizer`（Role + PermissionPoint 双枚举嵌套同文件，满足 §5.3「单文件」机械核查）；两形态 `require(pt)` / `require(pt, appId)`；矩阵硬编码 `EnumMap<PermissionPoint, EnumSet<Role>>` 16 行。effective 解析 = 租户级角色已满足即短路（不点查 membership）；不足时经 `AppMembershipReader` 端口一次索引点查 `app_membership`（XML 显式携带 tenant_id 双保险，FlowWebhookMapper 同形先例）。每请求至多一次由「每端点恰一次 require 调用」结构保证（全项目 32 处调用点，grep 可核查）。
- [ ] **N-2 非用户态分派收敛**：env 直通 / key 态直通判定收敛在 RoleAuthorizer.mustEnforce()（§5.1）；jwt 用户态 role 缺失防御分支 = 401 invalid_token（AC-RBAC-08 同语义 fail-closed）。
- [ ] **N-3 role claim 链路**：`JwtCodec.issue(sub, tid, role, now)` 签发（非法值拒签）；verify 第六步校验 claim ∈ 三值（缺 role 旧 token = 无效 token）；`TenantContext.set(tid, sub, role, requestId)` 四参重载注入，`roleOrNull()` 唯一消费方 = RoleAuthorizer（§5.3 单点）。auth 响应：login → `user.role`；refresh → 顶层 `role`（AC-RBAC-29/09）。
- [ ] **N-4 membership 模块落位**：`membership/` 四层（api/application/domain/port/infra）。#35 列表复用 `PageQuery/PageResult`（page≥1、limit≤100 越界 400 不 clamp）；#36 upsert 三合一（活跃行变更 / 软删行复活 deleted_at=NULL+role 更新 / 新建；同 role 重放 200 noop）；#37 软删（条件更新 `WHERE deleted_at IS NULL` 不先查后改，二次 404）。目标用户校验在 Controller 前（users.findById + tenant 比对，跨租户/不存在统一 404）。
- [ ] **N-5 审计落库边界（对 §6.5「三端点全部操作」的实现解读）**：审计行落 #36/#37 的全部调用（成功同事务 + 404 被拒经 `MembershipAuditRecorder` REQUIRES_NEW 独立提交 + 403 被拒在 Controller catch 补记），对齐 AC-RBAC-16（其断言范围 = #36/#37）；#35 列表为只读操作，403 不落审计行（`target_user_id NOT NULL` 且 action 语义 = 变更动作 upsert|remove，无 target 可记——如实登记，不为凑数伪造 target）。`app_membership_audit` 无 UPDATE/DELETE 代码路径（仅 BaseMapper.insert 继承）。
- [ ] **N-6 审计表豁免**：`app_membership` 进 `TENANT_TABLES`（AC-RBAC-25）；`app_membership_audit` 不进（C7 审计表豁免先例，tenant_id 写入方显式携带，AppMembershipAuditDo 显式映射）。
- [ ] **N-7 共编改造落点**：`DraftRepository.findByOwner→findByApp`、`casUpdate(appId, ...)` 去 userId；`DraftMapper.xml` selectByApp / casUpdate WHERE 去 user_id；`DraftService.save/get`、`DraftImportService` 三处（tombstone noop 重读 / hash 冲突预查 / concurrentCreateConflict 胜者重读）、`RevisionService.create` 冻结读稿共四处 owner 键移除（§8.1 注记三处 + revision 冻结读稿第四处——同为 owner 键读写路径，一并解耦，行为同语义）；`uq_draft_owner → uq_draft_app` 换绑 + 存量合并迁移 `db/p4-b5-rbac-expand.sql`（survivor = updated_at DESC, created_at DESC, id 稳定排序；其余软删可恢复；幂等可重跑）。
- [ ] **N-8 端点编号登记**：GET /api/v1/api-keys（#20）与 GET/POST flow-webhooks 管理列表同属其权限点（apikey:manage / webhook:manage）——§4.1 落位列未逐条列出查询端点，实现按权限点语义全量覆盖（29 用户态端点逐一挂接，§4.3）。#34 入站 / auth 三端点 / /internal/** / bundle-cache/stats（诊断面，非 §4.2 端点）不挂角色检查。
- [ ] **N-9 openapi**：`docs/api/openapi.yaml` +152 行（FORBIDDEN response / RoleClaim / Member / MemberPage / #35–37 paths / login user.role / refresh role），契约字段与 §6.5 逐字段一致（AC-RBAC-33）。
