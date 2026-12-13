# P2 Spec（批次 1）：workbench 应用目录迁服务端 + GET /releases 列表分页（规格即契约）

- 日期：2026-12-12
- 状态：待主理人评审；评审通过后本文件的契约部分不可单方修改
- 作者：首席架构师 高见远
- 前置决策：`docs/specs/P1-SPEC.md`（§4.1:339 分页契约、§8.1:587 目录保留本地、`docs/decisions/ADR-0006-app-directory-reuse-app-table.md`）
- 契约归属：**本批新增端点、字段、分页与乐观锁语义由本文件签发**。后端可追加「实现注记」小节，不得改契约字段；要改先回本文件，由主理人同步前端
- 范围边界（引用 P1-SPEC:78）：本批做**数据层与 API**——目录数据迁服务端 + releases 列表 API。**不做 releases 列表 UI 页**（routing-plan 标为 P4 占位）；前端只做「目录数据源切换 + 一次性迁移」。**JWT 认证是另一 P2 项，本批不做**，沿用 P1 env 注入租户模型
- 工作树纪律：本 Spec 交付只新增/修改 docs，不改源码、门禁、测试；实现另行开工

---

## 0. 证据约定与版本锚定

### 0.1 证据约定

沿用 P1-SPEC §0.1：每条「必做」写成 `- [ ] ...（证据：<可在代码/SQL 中搜索的标识>）`。搜不到 = 证据不足，必须核实。

### 0.2 本批新增版本锚定

| 组件 | 变更 | 来源 |
|---|---|---|
| PostgreSQL 16.x | `app` 表新增 `version bigint NOT NULL DEFAULT 1`（Expand，手动 DDL，见 §2.3） | 本文件 §2 |
| 前端 | 无新依赖；目录切换只用现有 React/TS 技术栈 | `package.json` |

---

## 1. 现状盘点（只读，来自实际代码）

### 1.1 本地目录实况（`packages/editor/application-directory.ts`）

| 本地事实 | 契约含义 |
|---|---|
| `DirectoryRecord{directoryVersion:1, activeAppId, appIds[], legacyAppId?}` 存于 `dimlu.workbench.applications.v1` | 目录 = **有序 id 列表 + 每设备 activeAppId**，不是条目数据库 |
| 条目元数据（title/pageCount）**实时从项目 schema 派生**，目录 record 里不存 | 服务端列表也应实时派生，不落冗余列 |
| 顺序 = appIds 数组顺序 = 加入顺序 | 服务端用 `created_at` 排序即可覆盖 |
| 无图标、无最后打开时间、无自定义排序 | **服务端不加这些字段**（无消费者不建实现，§2.2） |
| 「至少保留一个应用」是 UI 约束（`removeApplication` 抛错） | 服务端不强制；空目录是合法服务端状态 |
| `activeAppId` 是**每设备**偏好，不是数据 | activeAppId 留本地，不迁服务端（§6.2） |

### 1.2 服务端实况（`dimlu-core/.../app/`、`db/schema.sql`）

- `app` 表已有：`app_key`（URL 身份，pattern `^[a-zA-Z][a-zA-Z0-9_.-]*$`）、`title`、`status('active'/'archived')`、`revision_seq/release_seq`、`deleted_at` 软删除、`UNIQUE(tenant_id, app_key) WHERE deleted_at IS NULL`。**目录条目需要的字段 app 表几乎全有，唯一缺乐观锁 version**。
- 已有端点：`POST /apps`（#1）、`GET /apps/{appId}`（#2）；**无列表、无 PATCH、无 DELETE**。
- 既有幂等先例：`POST /draft/import`（#11，Idempotency-Key + tombstone）——目录迁移直接复用（§5）。
- 前端已有 `AppIdentityStore`（`dimlu.workbench.app-identities.v1`，appKey→UUID 映射）——迁移身份采用直接复用。

---

## 2. 数据模型决策

### 2.1 主决策：**复用 app 表扩展，不建新表**（详见 ADR-0006）

理由（对应本次设计问题 1）：

1. 目录条目 = 应用元数据（名称/状态/归属/顺序），与 `app` 行是**同一实体的两个视图**，不是第二个实体；新表会制造「目录条目 ↔ app 行」的挂接一致性问题（孤儿条目、双写漂移）——正是 P1 §5.4 禁止「跨 app 复用」要防的错。
2. 本地目录条目字段与 app 表重叠 ≥90%；唯一缺口 `version`（乐观锁）一列补齐。
3. 软删除沿用 `deleted_at` 现有约定：目录列表过滤 `deleted_at IS NULL`，删除 = `DELETE` 端点置 `deleted_at`（§3.3）。

### 2.2 明确不加的字段（每条带「无消费者」理由）

| 不加 | 理由 |
|---|---|
| `last_opened_at` | 本地目录没有此数据（activeAppId 是每设备偏好）；迁移后无写入方。出现真实需求（P4 目录页显示最近打开）再加 |
| `sort_order` | 本地顺序=加入顺序=`created_at`；无拖拽排序消费者 |
| `icon` | 本地无图标数据；P0 规则图标统一 `lucide-react` 前端选择，不落库 |
| `page_count` 冗余列 | 实时从 draft 推导（§3.2 #12）；落列需在 draft 保存路径加第二写，违反最小改动；目录规模 < 千级，join 成本可忽略 |

### 2.3 Expand 登记（P1 无迁移工具，沿用 §8.3 手工 DDL + 登记）

```sql
-- P2 目录迁移 Expand（2026-12-12，本文件签发）：
-- 备份 → 下列 ALTER → 校验：
ALTER TABLE app ADD COLUMN IF NOT EXISTS version bigint NOT NULL DEFAULT 1;
ALTER TABLE app ADD CONSTRAINT ck_app_version CHECK (version > 0);   -- 若重跑需先判重
-- 校验：现有行数不变；SELECT count(*) FROM app WHERE version <> 1 为 0。
-- 回滚：ALTER TABLE app DROP COLUMN IF EXISTS version;（仅本地/测试）
-- 同步：db/schema.sql 的 app 表定义补 version 列与 CHECK（建表语句与存量库一致）
```

- [ ] `db/schema.sql` 的 app 表含 `version` 列 + `ck_app_version` CHECK。（证据：`app.version`、`ck_app_version`）
- [ ] 存量库按上述登记执行并校验。（证据：本节登记块）

### 2.4 归属与不变量

- 目录条目归属 = `app.tenant_id`（已有）；列表/详情/PATCH/DELETE 全部经 TenantLineInnerInterceptor 注入，业务代码不手写（E09）。
- `PATCH` 乐观锁：`version` CAS，`version = version + 1`；不匹配 409（§3.3）。
- `DELETE` 事务边界（E04：≥2 写同事务）：`UPDATE app SET deleted_at=now()` + `UPDATE deployment_pointer SET deleted_at=now() WHERE app_id=? AND deleted_at IS NULL` **同一事务**；`draft/revision/release` 行与 RustFS bundle **不删**（历史不可变，P1 §5.4）。被删 app 的 workbench 深链经 app 过滤自然 404。

---

## 3. REST API 契约（v1，唯一签发人：架构师）

### 3.1 通用约定（继承 P1 §4.1）

- 端点编号延续 P1 §4.2（12–15）。统一响应 `{code,data,message,requestId}`；**错误码沿用 §4.3 五个，本批不新增**。
- **分页契约**（P1-SPEC:339 已定）：`page` 默认 1、`≥1`；`limit` 默认 20、取值 `[1,100]`；**越界返回 400 `VALIDATION_FAILED`，不静默 clamp**（显式失败纪律）。响应统一 `{items,total,page,limit,hasMore}`，`hasMore = page * limit < total`。
- **乐观锁输入**（沿用 P1 先例）：`If-Match: "v<version>"` 与 body `expectedVersion` **二取其一**，同时出现且不一致 → 400 `VALIDATION_FAILED`。冲突统一 409 `REVISION_CONFLICT` + `data.currentVersion`（不返回 412，P1 §4.3 约定）。
- 多设备并发防覆盖决策：**沿用 If-Match/ETag 先例**，不发明新机制——app 表补 `version` 列后，PATCH 走与 draft/pointer 相同的 CAS 语义（ADR-0006 §决定 3）。

### 3.2 端点清单（4 条新增）

| # | Method / Path | 请求 | 成功 | 错误码 |
|---|---|---|---|---|
| 12 | `GET /api/v1/apps` | query `page`(default 1)、`limit`(default 20, ≤100)、`appKey`(可选，精确匹配，供迁移身份采用) | 200 `{items:[{appId,appKey,title,status,pageCount,version,createdAt,updatedAt}], total, page, limit, hasMore}` | `VALIDATION_FAILED`(400)、`INTERNAL_ERROR`(500) |
| 13 | `PATCH /api/v1/apps/{appId}` | Header `If-Match` 或 body `{title, expectedVersion}`（二取一） | 200 `{appId, appKey, title, status, version}` | `VALIDATION_FAILED`(400/422)、`NOT_FOUND`(404)、`REVISION_CONFLICT`(409)、`INTERNAL_ERROR`(500) |
| 14 | `DELETE /api/v1/apps/{appId}` | — | 200 `{appId}` | `NOT_FOUND`(404)、`INTERNAL_ERROR`(500) |
| 15 | `GET /api/v1/apps/{appId}/releases` | query `page`、`limit`（同上） | 200 `{items:[{releaseId, releaseNo, revisionNo, schemaHash, irFormat, compilerVersion, bundleSize, keyId, activated, createdAt}], total, page, limit, hasMore}` | `VALIDATION_FAILED`(400)、`NOT_FOUND`(404)、`INTERNAL_ERROR`(500) |

**语义细则**：

- #12：只返回 `deleted_at IS NULL`；排序 `created_at DESC`（等价本地加入顺序）；`pageCount` = 当前租户注入的 `user_id` 对应 draft 的 `jsonb_array_length(document->'pages')`，无草稿为 0。**已知限制（显式登记）**：多用户时 pageCount 语义 =「当前用户草稿页数」；P2 仍单用户，多用户模型进入前必须回到本文件重定义。`appKey` query 精确匹配，命中 0 条返回空列表（不是 404）。
- #13：**只改 `title`，`app_key` 不可改**（见 §1 明确不做）。CAS：`UPDATE app SET title=?, version=version+1 WHERE tenant_id=? AND id=? AND version=? AND deleted_at IS NULL`；影响行数 0 时先 `SELECT` 区分——行不存在 → 404，行存在但 version 不符 → 409 + `currentVersion`。`title` 空白 → 422。
- #14：软删除，语义见 §2.4。**幂等性声明：DELETE 不带幂等键，但重试安全**——重复删除第二次 404，不产生二次副作用。删除最后一个应用服务端放行（UI 层约束，§1.1）。
- #15：排序 `release_no DESC`；`activated` = 存在 `deleted_at IS NULL` 的 deployment_pointer 且 `release_id` 匹配（至多一条，P1 §3.7 不变量）；app 无任何 release → 200 空列表（**不是 404**；app 本身不存在/越权才是 404）。不返回 `signature`/`bundleKey`/`ir`——防伪边界在 bundle 读取端点（P1 §6.4.2），列表无消费者。

### 3.3 对既有端点的向后兼容扩展（经本文件签发，非单方修改）

| 端点 | 变更 | 兼容性 |
|---|---|---|
| `POST /api/v1/apps`（#1） | 201 响应**新增** `version` 字段 | 纯增量字段，旧客户端忽略不受影响 |
| `GET /api/v1/apps/{appId}`（#2） | 200 响应**新增** `version` 字段 | 同上 |

### 3.4 错误码映射（全部复用 P1 §4.3，零新增）

| code | 本批触发场景 |
|---|---|
| `VALIDATION_FAILED` | 400：page/limit 越界、If-Match 与 expectedVersion 同时出现不一致；422：title 空白 |
| `NOT_FOUND` | app 不存在、已软删除、不属于当前租户（越权统一 404，P1 §4.3） |
| `REVISION_CONFLICT` | PATCH 的 version CAS 不符 + `{currentVersion}` |
| `STORAGE_UNSUPPORTED` / `INTERNAL_ERROR` | 语义不变 |

---

## 4. 明确不做（每条带原因）

| 不做 | 原因 |
|---|---|
| releases 列表 UI 页 | routing-plan 标 P4 占位（P1-SPEC:78）；本批只交 API，消费者显式标注（§7 缝表） |
| JWT / 登录 | 另一 P2 项，本批沿用 env 注入租户（显式风险沿用 P1 §1.3） |
| `app_key` 修改端点 | app_key 是 URL 第一段身份，改 key = 换深链；本地「rename application id」能力不迁移，P2 目录改名只作用 title。要改 key 走「新建 app + draft/import + 切换」 |
| 自定义排序 / last_opened_at / 图标字段 | 无消费者（§2.2） |
| 双写过渡（本地目录与服务端目录并行写） | 双写 = 两权威 = 漂移；迁移判定矩阵（§5.2）已保证幂等与回滚，代价更低 |
| 服务端强制「至少一个应用」 | UI 交互约束，服务端空目录合法（§1.1） |
| 迁移工具（Flyway 等） | 主理人 P1 拍板仍有效：表结构未稳定期手动 DDL + 登记（§2.3） |

---

## 5. 迁移策略：前端编排，一次性 + 幂等重入，不做双写

### 5.1 一句话决策

**一次性按目录条目逐条迁移（服务端拉取 → 缺则 `POST /apps` 建身份 → `POST /draft/import` 导草稿），全部复用既有端点（零新增后端迁移端点），本地目录与项目数据在整个 Migrate 阶段字节不动，Contract 另行发布。**

### 5.2 迁移判定矩阵（每条本地条目独立执行，逐条 tombstone）

| 步骤 | 判定 | 动作 |
|---|---|---|
| S1 | `GET /apps?appKey=<派生 key>` 命中 | **采用**：`AppIdentityStore.remember({appKey, appId, title})`，跳到 S3（另一设备已迁移过） |
| S1 | 未命中 | `POST /apps` 建 `{appKey, title}`；201 → remember；400 `duplicate` → 回到命中分支采用（并发竞争自愈，见 §5.4） |
| S2 | 派生与规范化（§5.6）：`schema.id` 匹配 `^[a-zA-Z][a-zA-Z0-9_.-]*$` → 恒等；否则 **appKey 与文档顶层 `schema.id` 同步规范化为 `app-<sha256(schema.id) 前 8 hex>`**——迁移编排在内存中重写请求文档的 `schema.id`（仅此一字段，页面/节点/动作 id 不动），脏 id 原文不跨 API 边界，P1 结构门禁 `application.v0.1.json` 保持原样 | — |
| S3 | 服务端该 app 无草稿（`GET draft` 404）且本地有项目缓存 | 走既有 `POST /draft/import`（Idempotency-Key + `dimlu.workbench.imported.v1:<appId>` tombstone，P1 §8.1 全套语义不变） |
| S4 | 服务端草稿与本地 hash 相同 | 200 `noop`，写 tombstone |
| S5 | 服务端草稿与本地 hash 不同 | 409 `REVISION_CONFLICT` → **沿用既有三选一 UI**（用本地覆盖 / 保留服务端 / 另存为新 app），绝不自动覆盖（P1 §1.4 坑 4）。**对比一律基于规范化后 schema（§5.6）的 canonical hash**，含已导入条目的再迁移 |
| S6 | 单条成功 | 写 per-entry tombstone `dimlu.workbench.directory.imported.v1:<localId>` = `{appKey, appId, importedAt}`；本地字节不动 |
| S7 | 单条失败（网络/校验） | 该条保持本地态可重试，**不阻塞其余条目**；全部失败也不回写本地目录 |

### 5.3 触发与降级

- 触发：迁移完成后首次进入目录页，提示「上传本地 N 个应用到服务端」，用户确认后执行（对齐 #81 首次导入先例：提示 + 确认，不静默）。
- 降级：迁移未完成且服务端不可达 → 目录显示明确错误，**本地数据不丢不动**；不提供「离线新建服务端身份」路径（会产生待二次迁移的孤儿身份）。编辑器内既有草稿离线缓存路径（P1 §6.3）不受影响。
- 回退路径：数据源切换由前端装配点开关（`directoryRemote` 配置注入，同 P1 `remote` 注入模式）；关掉开关即回本地目录，本地字节未动，零数据丢失。**脏 id 条目例外（§5.6）**：迁移成功后该应用的离线缓存副本会被规范化后的服务端权威副本覆盖（缓存语义，P1 §6.3 既有）；原始目录 record 与原始项目键字节仍不动，Contract 前可查原文。
- **契约注记（2026-12-13，主理人拍板：下载功能提前移除）**：Editor 的 `dimlu-application.json` 导出与 ProjectMenu 的 `dimlu-project-recovery.txt` 恢复文件于 2026-12-13 经主理人拍板**提前移除**，早于 §5.5 Contract 的 ≥7 天观察期满（原 Contract 计划中两者属于本地模式的兜底救生索）。**影响**：本地模式回退场景弱化——本地模式失去救生索，数据恢复只能依赖服务端权威副本或迁移编排的 tombstone 幂等语义（§5.2 S1–S6、§5.4）。**观察期的其余部分不变**：§5.5 本地目录数据废弃仍按原计划执行，原始字节仍不删除。

### 5.4 并发与幂等论证

- 两设备同时迁移同一条目：两边 `POST /apps` 同 appKey → 一边 201、一边 400 duplicate → 后者走 S1 命中分支采用同一 UUID；随后 `draft/import` 一边 created、一边 noop 或 409（三选一）。**无静默覆盖、无重复应用**。
- 响应丢失重试：POST /apps 重试 → duplicate → 采用；draft/import 有 Idempotency-Key。全程自愈，无需迁移级事务。

### 5.5 本地 key 废弃时机（Expand → Migrate → Contract，沿用 P1 §8.2）

| 阶段 | 时点 | 动作 |
|---|---|---|
| Expand+Migrate | 本批 | 本地 `dimlu.workbench.applications.v1` 与各 project key **全部保留**；目录读取权威切服务端；activeAppId 语义迁到新本地偏好键 `dimlu.workbench.active-app.v1`（§6.2） |
| Contract | 观察 ≥7 天（一个完整编辑周期）且无回滚需求后，**单独一次发布** | 目录 record 写入整体 tombstone 标记、停止读取本地 appIds 列表；**原始字节仍不删除**（用户数据不丢）；执行前必须回到本文件登记 |

- [ ] Contract 条件与步骤登记在案，本轮不执行。（证据：`dimlu.workbench.directory.imported.v1`、本节）

### 5.6 脏 id 规范化语义（变更 B-2，2026-12-12 定案：方案 A，否决方案 B）

**问题**（QA P2-D）：遗留脏 `schema.id`（如 `本地 脏 id 测试!`）的应用，S2 仅派生 appKey，但 draft/import 上送的文档原样携带脏 id，被 P1 结构门禁 `application.v0.1.json` 的 id pattern 拒绝 → 422 → 该条目永久 failed、无 tombstone、无法重入，违反迁移完备性。

**方案 B（校验器放行迁移上下文）否决**，理由：(1) P1 无认证，无法鉴别谁在「迁移上下文」里，等于给结构门禁开永久后门；(2) 脏 id 一旦入库，将随 revision 快照 / bundle / export / 回放全链路扩散，破坏的不变量远不止 import 一处；(3) P1 门禁契约要为 M2 项让路，爆炸半径错配。

**定案 A 细则**：

| 项 | 规则 |
|---|---|
| 规范化函数 | `norm(id) = id 匹配 ^[a-zA-Z][a-zA-Z0-9_.-]*$ ? id : 'app-' + sha256(id) 前 8 hex`（确定性，重试/并发同值） |
| 同源不变式 | appKey 与规范化后文档 `schema.id` **同源同值**：迁移后恒有 `schema.id ≡ appKey`；tombstone 的 appKey 即文档 id，无二义 |
| 重写面 | **仅文档顶层 `schema.id`**；pages/nodes/actions 的 id 有各自 pattern 且历史上合法，一律不动 |
| hash 与幂等 | 迁移的全部对比（S4 noop 判定、S5 409 对比、再迁移）与 import 幂等键一律基于**规范化后** schema 的 canonical hash；服务端不感知规范化（收到即已是规范化文档），import 侧零改动 |
| S5 再迁移 | 已导入应用再迁移时：本地原字节重新规范化 → 与服务端草稿 hash 一致 → noop 收敛；本地有真实新编辑则 409 三选一，语义与普通条目完全一致 |
| 失败路径 | 脏 id 条目不再可能因 id pattern 失败而永久 failed；任何剩余失败仍走 S7（保持本地态可重试，不阻塞其余） |
| 已知风险 | sha256 8 hex 派生撞既有 appKey 概率可忽略；命中则走 S1 采用路径 + draft/import hash 比对拦截，条目停冲突态待用户裁决（沿用 ADR-0006 风险登记） |

- [ ] 迁移编排不得把不满足 id pattern 的文档原文送出 API 边界。（证据：`norm(id)`、§5.6）

---

## 6. 与前端的边界

### 6.1 目录数据源切换

- [ ] 目录读取走 `GET /api/v1/apps`；本地 `ApplicationDirectory.getApplications()` 路径在装配点被 `DirectoryRemoteAdapter` 替换。（证据：`DirectoryRemoteAdapter`）
- [ ] 新建 = `POST /apps` + 编辑器空 schema；改名 = `PATCH`（只 title）；删除 = `DELETE`；失败路径各自显式报错，不静默回退本地。（证据：`src/api/` 目录 client）
- [ ] `appKey → appId` 映射继续用 `AppIdentityStore`；REST 路径只传 UUID（P1 §11.2 既有约定）。（证据：`app-identities.ts`）
- [ ] PATCH 409 → 复用冲突 UI 模式，提示刷新后重试，不自动覆盖。（证据：前端 `REVISION_CONFLICT` 分支含 PATCH 路径）

### 6.2 activeAppId（每设备偏好，明确不迁服务端）

- [ ] 新本地偏好键 `dimlu.workbench.active-app.v1` 存 `{activeAppId: <服务端 UUID>}`；迁移完成时从旧目录 record 折算一次初值。（证据：`dimlu.workbench.active-app.v1`）
- [ ] 旧 `dimlu.workbench.applications.v1` 在 Migrate 阶段只读不写（除 Contract tombstone）。（证据：`directory.imported.v1`）

---

## 7. 能力缝三角（填不满即架构没落地）

| 能力 | 定义 | 实现 | 消费者 | 默认值 | 失败语义 |
|---|---|---|---|---|---|
| 目录列表 | `GET /api/v1/apps` 契约（§3.2 #12） | `AppController.list` + `AppRepository`（拦截器注入 tenant） | 前端 `DirectoryRemoteAdapter` | limit=20 | 分页越界 400；服务端不可达目录报错、本地数据不动 |
| 应用改名 | `PATCH` 契约 + `app.version` CAS | `AppService.rename` | 目录 UI | — | 409 + `currentVersion`，不静默覆盖 |
| 应用删除 | `DELETE` 契约（§2.4 事务边界） | `AppService.delete` | 目录 UI | — | 软删除；重复删 404 |
| releases 列表 | `GET /releases` 契约（§3.2 #15） | `ReleaseService.listReleases` | **P4 列表页；本轮仅 E2E 验收消费（显式标注，非孤儿）** | limit=20 | app 不存在 404；无 release 200 空列表 |
| 目录迁移 | §5.2 判定矩阵 | 前端迁移编排器（复用 #1/#11/#12） | 目录页首次引导 | 提示一次 | 单条失败不阻塞；本地字节不动 |

---

## 8. 租户与安全边界

- 沿用 P1 §1.3：无认证，`tenant_id`/`user_id` 由 `TenantInterceptor` 从 env 注入；本批全部新端点自动经拦截器，无例外路径。
- 越权：跨租户 appId 的 PATCH/DELETE/GET releases 一律 404 `NOT_FOUND`（不区分不存在与无权，P1 §4.3）。
- 无新的缝表：目录复用 app 表，无新表 → 无新归属维度；E09 越权门禁覆盖全部新端点。
- 缝表纪律核查：§7 中唯一「本轮无 UI 消费者」的是 #15 releases 列表——它是 P1-SPEC:78/339 **已签发的 P4 契约前置**，消费者与到货日期显式登记，不属于「预留接口」镀金。

---

## 9. 验收标准（EARS，每条带证据）

- [ ] **AC-P2-01**（ubiquitous）系统应提供 `GET /api/v1/apps` 分页列表，默认 `limit=20`，响应形状 `{items,total,page,limit,hasMore}`，只含 `deleted_at IS NULL` 的 app，按 `created_at DESC` 排序。（证据：`GET /api/v1/apps`、`idx_app_tenant`）
- [ ] **AC-P2-02**（unwanted）若 `page<1` 或 `limit` 不在 `[1,100]`，则系统应返回 400 `VALIDATION_FAILED`，不静默 clamp。（证据：`VALIDATION_FAILED`）
- [ ] **AC-P2-03**（ubiquitous）系统应保证列表条目 `pageCount` 等于当前用户草稿 `pages` 数组长度，无草稿为 0。（证据：`jsonb_array_length`、`pageCount`）
- [ ] **AC-P2-04**（unwanted）若 PATCH/DELETE/GET releases 的 appId 不存在、已软删除或属于其他租户，则系统应返回 404 `NOT_FOUND`，且 A 租户上下文访问 B 租户资源逐字节无泄漏。（证据：`TenantLineInnerInterceptor`）
- [ ] **AC-P2-05**（event）当 PATCH 携带与当前 `app.version` 匹配的乐观锁时，系统应更新 `title`、`version+1` 并返回新 version。（证据：`app.version`、`PATCH /api/v1/apps/{appId}`）
- [ ] **AC-P2-06**（unwanted）若 PATCH 的乐观锁与当前不符，则系统应返回 409 `REVISION_CONFLICT` + `currentVersion`，且 `title` 逐字节不变。（证据：`REVISION_CONFLICT`）
- [ ] **AC-P2-07**（unwanted）若 `If-Match` 与 `expectedVersion` 同时出现且不一致，则系统应返回 400 `VALIDATION_FAILED`。（证据：P1 §4.1 二取一规则）
- [ ] **AC-P2-08**（unwanted）若请求试图修改 `app_key`，则系统应不提供任何端点路径（无请求形状可达成）；PATCH 只接受 `title`。（证据：§4 明确不做）
- [ ] **AC-P2-09**（event）当 DELETE 成功时，系统应在同一事务内置 `app.deleted_at` 与该 app 的 `deployment_pointer.deleted_at`，此后列表不含该 app、`GET /apps/{appId}` 与 workbench 深链 404；`draft/revision/release` 行与 bundle 对象保留。（证据：`deleted_at`、E04）
- [ ] **AC-P2-10**（unwanted）若对已删除 app 重复 DELETE，则系统应返回 404，不产生二次副作用。（证据：幂等性声明 §3.2 #14）
- [ ] **AC-P2-11**（ubiquitous）系统应提供 `GET /api/v1/apps/{appId}/releases` 分页列表，`release_no DESC`，条目含 `activated` 布尔且与 deployment_pointer 一致（至多一条 true）。（证据：`GET /api/v1/apps/{appId}/releases`、`uq_pointer_app`）
- [ ] **AC-P2-12**（state）在 app 无 release 的状态下，GET releases 应返回 200 空列表 `total=0`，不返回 404。（证据：§3.2 #15）
- [ ] **AC-P2-13**（event）当迁移编排在服务端无对应 appKey 的本地条目上执行时，系统应通过 `POST /apps` + `POST /draft/import` 建立服务端身份与草稿；迁移的全部 hash 对比与幂等键一律基于**规范化后** schema（§5.6）的 canonical hash，迁移后服务端草稿 `document_hash` 与前端规范化 hash 一致。（证据：`draft/import`、`documentHash`、`norm(id)`）
- [ ] **AC-P2-19**（event）当本地条目的 `schema.id` 不满足 id pattern（遗留脏 id）时，迁移编排应在内存中将请求文档顶层 `schema.id` 与 appKey 同步规范化为 `app-<sha256(schema.id) 前 8 hex>`（仅此一字段），使该条目通过 P1 结构门禁完成迁移且可重入；脏 id 原文不跨 API 边界，服务端草稿 `schema.id ≡ appKey`，原脏 id 条目不存在永久 failed 态。（证据：`app-<sha256(schema.id)`、§5.6）
- [ ] **AC-P2-14**（unwanted）若两设备并发迁移同一本地条目，则系统应通过 appKey duplicate 采用 + draft/import 幂等收敛到同一 app，不产生重复应用、不静默覆盖任一方草稿（冲突走三选一）。（证据：`uq_app_tenant_key`、§5.4）
- [ ] **AC-P2-15**（unwanted）若迁移任一条目失败，则该条目保持本地态、其余条目继续，且本地目录与项目 localStorage 字节在 Migrate 阶段全程不变；关闭 `directoryRemote` 开关后目录回退本地且零数据丢失。（证据：`dimlu.workbench.directory.imported.v1`、`directoryRemote`）
- [ ] **AC-P2-16**（unwanted）若存在迁移 tombstone（per-entry），则系统应跳过该条目重复迁移。（证据：`dimlu.workbench.directory.imported.v1:<localId>`）
- [ ] **AC-P2-17**（ubiquitous）系统应保证所有新端点沿用 §4.3 既有错误码且不新增 code；前端 `API_ERROR_CODES` 枚举无需扩展。（证据：`ErrorCode`、`API_ERROR_CODES`）
- [ ] **AC-P2-18**（ubiquitous）所有新增源码应满足：单文件 ≤300 行、分层单向、无 emoji 图标、仅 `lucide-react`、无 `${}` SQL 拼接、无无界外部调用。（证据：G03/G04/G01/E02/E11）

---

## 10. 门禁映射（增量）

| 规则 | 落地位置 | 门禁 |
|---|---|---|
| 越权 IDOR（新端点全覆盖） | 拦截器 + AC-P2-04 | E09 |
| 多写同事务（DELETE app+pointer） | §2.4 | E04 |
| 参数边界校验（分页/二取一） | Controller 入口 | E01 |
| 无新增错误码 | `ErrorCode` 枚举 diff 为空 | E15/G-review |
| 幂等语义声明（DELETE 重试安全、import 沿用） | §3.2/§5 | E15 |
| 单文件/分层/图标 | 新增 api/application 文件 | G03/G04/G01/G08 |

---

## 11. 术语三行制

```
[术语] 目录条目复用 app 行
[人话] 应用目录不是第二张表，就是应用列表本身的另一个视图
[决定] 复用 app 表 + 补 version 列；目录列表/改名/删除都作用在 app 行上
[代价] 低：一列 DDL；避免两张表互相挂接的漂移

[术语] 每设备偏好 (activeAppId)
[人话] 「我上次打开的是哪个应用」只属于这台浏览器，不是数据
[决定] activeAppId 留本地新键 dimlu.workbench.active-app.v1，不进服务端
[代价] 低：换设备要重新选一次，换来目录数据单权威

[术语] appKey 不可改
[人话] 应用在网址里的名字一旦定了就不让改，改名只改显示名
[决定] PATCH 只收 title；换 key = 新建 app + 导草稿 + 切换
[代价] 中：真要换身份要手动搬一次，换来深链永不失效

[术语] 一次性迁移 + 重入
[人话] 本地应用逐条搬上服务器，搬一半断网也不丢不重
[决定] 逐条 tombstone + 确定性 appKey 派生 + duplicate 自愈采用；本地字节 Migrate 期不动
[代价] 低：多一个 tombstone 键，换来可随时回退
```

---

## 12. 需拍板事项（主理人 2026-12-12 已确认：骨架1 复用 app 表、骨架2 一次性+幂等重入迁移，四项取舍全按倾向签，契约就此锁定）

| # | 事项 | 选项 | 我方倾向 | 主理人裁定 |
|---|---|---|---|---|
| 1 | 分页 limit 越界处理 | A. 400 显式失败（本 Spec） B. clamp 到 100 | A：显式失败纪律，前端不该传超限值 | **A 签**：400 不 clamp |
| 2 | 删除最后一个应用 | A. 服务端放行、UI 管空态（本 Spec） B. 服务端也强制 ≥1 | A：UI 约束不进服务端契约 | **A 签**：服务端不强制，UI 约束 |
| 3 | Contract（本地目录废弃权威）时点 | A. 观察 ≥7 天后单独发布（本 Spec） B. 本批一并做 | A：P1 §8.2 先例，数据不能急删 | **A 签**：≥7 天观察后单独发布 |
| 4 | appKey 派生失败（遗留脏 schema.id） | A. `app-<sha256 前 8>`（本 Spec） B. 阻塞该条迁移并要求用户手动改名 | A：确定性 + 自愈 | **A 签**：sha256 前 8 hex 派生 |

---

## 13. 变更记录（锁定后变更须经架构师签发权 + 主理人同步前后端）

| 日期 | 变更 | 触发 / 签发 |
|---|---|---|
| 2026-12-12 | 初版签发，§12 四项拍板全签，契约锁定 | 主理人 2026-12-12 签字 |
| 2026-12-12 | 新增 §5.6 脏 id 规范化语义（方案 A：迁移期内存重写 `schema.id`，appKey 与文档 id 同源；方案 B 校验器放行否决）；§5.2 S2/S5 判定矩阵、§5.3 回退路径、AC-P2-13 同步改写；新增 AC-P2-19 | QA P2-D 判 FAIL 项 B-2；架构师高见远按契约签发权签发 |
| 2026-12-13 | §5.3 补契约注记：下载功能（Editor `dimlu-application.json` 导出 + ProjectMenu `dimlu-project-recovery.txt` 恢复文件）经主理人拍板**提前移除**，早于 §5.5 Contract ≥7 天观察期满；本地模式回退救生索消失，数据恢复依赖服务端权威副本 / 迁移编排 tombstone 幂等；观察期其余部分（本地目录数据废弃，原始字节不删）不变；不改任何契约字段 | 主理人 2026-12-13 拍板（破坏性操作已确认）；架构师高见远注记 |

---

## 13. 实现注记（后端 贝洛奇 2026-12-12；只注记实现位置，不改契约字段）

- **DDL**：`db/schema.sql` app 表定义已含 `version bigint NOT NULL DEFAULT 1` + `ck_app_version CHECK (version > 0)`（建表语句与 §2.3 存量库登记一致；登记块在索引定义之后）。
- **端点落位**：#12/#13/#14 在 `AppController`（`api → AppService → AppRepository` 单向）；#15 在 `ReleaseController`（`GET ""` 映射，`ReleaseService.listReleases`）。
- **分页**：`PageQuery.parse`（common/api）入口统一 400 不 clamp（AC-P2-02）；`PageResult{items,total,page,limit,hasMore}`，hasMore 只在 `of()` 计算一次。
- **乐观锁**：`If-Match`/`expectedVersion` 二取一校验在 `AppController.resolveExpectedVersion`（同给不一致 400、都缺 400）；CAS SQL 在 `AppMapper.casRename`（`version = version + 1`，影响行数 0 → 409 + `currentVersion`）；ETag 解析/输出唯一实现收敛到 `common/api/ETag`，draft 端点同源复用（P1 AC-02 语义不变）。
- **事务边界（E04）**：`AppService.delete` 一个事务内完成 app 软删 + `deployment_pointer` 软删；draft/revision/release/bundle 不动（§2.4）。重复删除因 `findById` 只读未删行而 404（AC-P2-10），无二次副作用。
- **pageCount**：`AppMapper.selectListPage` 用 `LEFT JOIN draft ... COALESCE(jsonb_array_length(document->'pages'),0)` 实时推导，不落冗余列（§2.2）；多用户语义限制沿 §3.2 #12 登记。
- **越权**：全部新查询仍由 `TenantLineInnerInterceptor` 注入（业务代码零手写 tenant_id），E09 门禁覆盖；已软删 app 的 GET/PATCH/DELETE/releases 统一 404。
- **错误码**：`ErrorCode` 枚举零新增（AC-P2-17）；422（title 空白）沿用 P1 `BusinessException.validation` 的 VALIDATION_FAILED+422 通道。
- **自检证据**：`mvn -o -B -ntp -f dimlu-core/pom.xml test` → 64/64 通过（46 基线零回归 + 18 新增：分页边界 400 / CAS 409 / DELETE 幂等 / appKey 过滤 / 越权 404 / 空 releases 200 / 排序 / ETag 增量）；`gates_engineering.py --root . --min-sev P0` → exit 0（P0 0 · P1 0）。
- **返工注记（B-1/F-3，QA P2-D 判 FAIL 后，2026-12-13）**：
  - B-1：`appListItemMap`/`releaseListItemMap` 对 record 改 `<constructor>` 位置式映射，`javaType` 原生列必须写 `_long`（`long` 别名解析为装箱 `Long`，撞 record 原生构造器签名的 NoSuchMethodException；MP fork 的按名匹配路径不可用）。真库复验 `outputs/p2b-rework/console-run3.log`：QA `e2e_p2d_backend.py` **VERDICT=PASS，70 项 0 FAIL**（复跑产物复制到 outputs/p2b-rework/，未覆写 QA 原证据）。
  - F-3a：`AppService.create` 去掉 @Transactional（单条 INSERT），捕获 `org.springframework.dao.DuplicateKeyException`（Spring 仅对唯一约束 23505 转译，其他异常不误吞）→ 400 duplicate 语义，编排器按 §5.2 S1 采用自愈。
  - F-3b：`draft/import` 撞 `uq_draft_owner` 在事务边界外（`DraftController`）转译为既有 409 三选一载荷（serverVersion/serverHash/localHash），权威状态经 `DraftImportService.concurrentCreateConflict` 事务外重读，绝不自动覆盖。
  - 回归单测 +4（`ConcurrencyConflictTranslationTest`）：并发 create→400 duplicate、并发 import→409 冲突载荷、非唯一约束异常原样上抛不吞。
