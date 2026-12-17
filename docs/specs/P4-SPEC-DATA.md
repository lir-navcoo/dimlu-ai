# P4 Spec（批次 2）：C2 数据面——自建业务表 + 外部连接双数据源（规格即契约）

- 日期：2026-12-14
- 状态：**已锁定（主理人 2026-12-14 签字；四项全按倾向签定）**；锁定后本文件的契约部分不可单方修改
- 作者：首席架构师 高见远
- 前置决策：`docs/specs/P1-SPEC.md` §4/§5（发布状态机与 bundle 签名）、`docs/specs/P3-SPEC-NODECOMPILE.md` §4/§5.4（TS 语义权威、node sidecar）、`docs/specs/P4-SPEC-OPENAPI.md`（C7 已锁定的开放面/凭据/限流）、`docs/decisions/ADR-0002-java-backend-architecture.md`、`docs/decisions/ADR-0011-dual-data-source.md`（本批配套）
- 上游依据：`outputs/gap-analysis/gap-synthesis.md`（流派 C 混合已拍板）；`outputs/gap-analysis/dimlu-capability-inventory.md` §1/§5（C2 缺口最大且是 C3/C4/C6 前置、集成占位级）
- 契约归属：**双数据源模型 `data-model.v0.1.json`、业务行 CRUD API、数据查询 API、`data_rows`/`data_connections` 两表、`data.mode` 双模式、查询执行位置（服务端）、错误码扩展与 schema/bundle 边界由本文件签发**。后端可追加「实现注记」小节，不得改契约字段；要改先回本文件，由主理人同步前端
- 范围边界：本批做**自建业务表存储/查询 + 外部连接只读查询 + 运行时服务端执行 + 双模式切换**。**不做**：动态 DDL（每模型一物理表）、外部写、行级权限/RBAC、数据后台 UI、报表、数据导入导出、把业务数据行放进 bundle（§11）
- 工作树纪律：本 Spec 交付只新增 docs（本文件 + ADR-0011）；不改源码、门禁、测试；实现另行开工
- 许可证门禁（PM 已核实入库）：Budibase（builder=AGPL/server=GPL/client=MPL）、ToolJet（AGPL，MCP 部分 MIT）——**只能读设计，禁止搬代码**；amis（Apache-2.0）可合法参照渲染/注册机制

---

## 0. 证据约定与版本锚定

### 0.1 证据约定

沿用 P1-SPEC §0.1：`- [ ] ...（证据：<可在代码/SQL/文档中搜索的标识>）`。搜不到=证据不足，必须核实。

### 0.2 版本锚定

| 组件 | 变更 / 约束 | 来源 |
|---|---|---|
| PostgreSQL 16.x | 新表 `data_rows`、`data_connections`；无既有表 DDL 变更 | 本文件 §3 |
| `data-model.v0.1.json` | **新专用 JSON Schema（draft-07）**，架构师签发，校验 `extensions['dimlu:dataModels']` 与连接声明载荷 | 本文件 §2 |
| ApplicationSchema | **不新增顶层字段、`schemaVersion` 仍 0.1.0**——走既有 `extensions` 扩展位（P1 已签发，pattern `^[a-zA-Z][a-zA-Z0-9-]*:[a-zA-Z][a-zA-Z0-9_.-]*$`） | §2.1 |
| TypeScript 语义权威 | 校验规则留 `packages/schema`/`packages/runtime`，复用 P3 node sidecar；Java 不复刻 | §5 |
| Node 编译服务 | 复用既有 `POST /internal/compile`，模型/查询引用解析新增 issue code（§5.2） | P3 §5 |
| 前端 | 双模式默认 `demo` 下零改动；`platform` 模式新增 transport adapter（调服务端查询 API） | §7 |

---

## 1. 现状盘点（只读，来自契约与代码）

| 现状事实 | 契约含义 |
|---|---|
| `ApplicationSchema` 一等公民：`dependencies.transports`、`pages[].dataSources`、`sharedDataSources`（`kind: query\|mutation`、`transport`、`input`、`initial`）；`extensions` 为已签发的扩展位（`propertyNames` 带命名空间 pattern，值为 `$defs/json`） | 模型/连接声明**走扩展位**而非改顶层 schema——零 schemaVersion 破坏、存量 draft/release/bundle 向后兼容（P1 §4.3 不可兼容变更需 v2 的教训） |
| `src/data-transports.ts` 的 `demo.peopleQuery` 是 setTimeout + 固定 3 行模拟数据；records/purchase transports 同为前端演示实现 | 业务数据无处可存；本批补服务端数据面，transport 注册表是天然接入点（不废弃演示实现——双模式并存） |
| 发布链：draft → revision → release → pointer → bundle；bundle 由 `CanonicalJson` 签名 + `key_id`，内容寻址 | **模型定义进 bundle（不可变快照）；业务数据行不进 bundle**（高频可变、体积大、签名链不可承载）——边界必须在契约写死（§6） |
| `TenantLineConfig.TENANT_TABLES` = 6 张业务表，每表第一列 `tenant_id`，复合唯一索引/外键带 tenant_id；越权统一 404 | 新两表纳入 TENANT_TABLES，第一列 tenant_id，复合索引以 tenant_id 打头（E09/E17） |
| `TenantContext` 三态（env/Bearer/API Key）已锁定（C7）；`draft.user_id`/`pointer.activated_by` 为 `uuid NOT NULL`（N-1 定案） | 数据行写归属沿用 TenantContext.userId，不做第四种主体形态 |
| P3 深度门禁三类规则 + issue 码表；`gate_result`/`compiler_version` 白名单 | 数据模型/查询引用解析新增 issue code 走同一 TS 语义权威，node sidecar 执行（§5.2） |
| C7 限流框架（Redis 双键、key 维度读写分设）、错误码 `RATE_LIMITED`(429) | 数据面**不新造限流体系**：查询行数上限 + 超时 + 分页是主保护；C7 限流不覆盖数据 API（数据 API 仅用户态，开放面 14 端点不含数据端点） |

---

## 2. 自建数据模型

### 2.1 定义形态：ApplicationSchema 扩展位 + 专用 schema（契约 C1）

- **不新增 ApplicationSchema 顶层字段**，不动 `schemaVersion=0.1.0`。模型定义写在：
  `extensions["dimlu:dataModels"]: { models: [...] }`，连接声明写在 `extensions["dimlu:connections"]: { connections: [...] }`。
- `data-model.v0.1.json`（draft-07，架构师签发）约束扩展载荷——字段类型、必填、id pattern、引用完整性；与 `application.v0.1.json` 同款双校验：前端 AJV 即时校验 + 服务端 structural 校验（同一份 schema 文件，golden 对拍防漂移）。
- 理由：①存量 draft/revision/release/bundle 零兼容负担（扩展位本就为未预见能力预留）；②模型定义随 bundle 冻结→页面与数据契约同版本；③不碰 schemaVersion 常量，避免全链回归。
- 消费者确认（能力缝纪律）：本批有真实消费者——§5 运行时查询执行 + §4 CRUD API；无孤儿能力。

### 2.2 模型/字段契约

```
data-model.v0.1.json 顶层（extensions["dimlu:dataModels"] 的载荷）：
{
  "schemaVersion": "0.1.0",
  "models": [{
    "id": "orders",                        // ^[a-zA-Z][a-zA-Z0-9_.-]*$，app 内唯一
    "title": "订单",
    "fields": [{
      "id": "amount",                       // 同 id pattern，model 内唯一
      "type": "string|number|integer|boolean|object|array|null",  // draft-07 子集
      "format": "date|datetime|email|uuid|...（可选，白名单）",
      "required": true|false,
      "enum": [...]（可选）,
      "minimum"/"maximum"/"minLength"/"maxLength"（可选，按 type 适用）
    }],
    "primary": "id"                        // 固定为平台生成的 uuid，实际字段不写
  }]
}
```

- [ ] 字段类型系统对齐 draft-07 子集（不发明新类型）；`data-model.v0.1.json` 由架构师签发，**唯一签发位置 = `dimlu-core` 资源侧**（实现批次定案，2026-12-14），服务端 structural 校验直接加载该文件。（证据：`data-model.v0.1.json`）
- **活规格澄清（不改契约字段，2026-12-14）**：「前端 AJV 即时校验共用同一份文件」在本批**无消费者**——本批没有数据模型编辑 UI（C6 才做），前端不读取也不校验扩展载荷。按能力缝纪律（无消费者不建实现），本批前端 AJV 校验**不实现、不复制 schema 文件**，避免产生第二份可漂移副本；未来 C6 编辑器需要即时校验时，再回本文件补签「前端引用同一签发文件」的同步路径（禁止复制内容）。§5.2 的深度 issue code 仍走 TS 权威（`packages/schema`/`packages/runtime`，node sidecar 执行），**该项不受本澄清影响**——Java 侧不得复刻校验规则。
- [ ] 模型 id / 字段 id 用 ApplicationSchema 既有 id pattern；重复 id 由 422 issues 拒绝。（证据：`id.duplicate` 码沿用，§5.2）
- [ ] 不在 bundle/draft 中存任何凭据或外部表结构快照（§2.4 连接声明只存引用与查询定义）。（证据：§2.4）

### 2.3 业务行物理存储：通用 JSONB 行表，不做动态 DDL（契约 C2）

```sql
-- Expand（2026-12-14，本文件签发；备份 → DDL → 校验 → 回滚预案）
CREATE TABLE IF NOT EXISTS data_rows (
  id          uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id   uuid        NOT NULL,          -- 归属维度第一列（E09）
  app_id      uuid        NOT NULL,          -- 第二隔离维度（应用内数据互不可见）
  model_id    text        NOT NULL,          -- 对应 extensions 内的 model.id
  data        jsonb       NOT NULL,          -- 仅已声明字段；服务端按 release 模型定义校验
  version     bigint      NOT NULL DEFAULT 1,
  created_at  timestamptz NOT NULL DEFAULT now(),
  updated_at  timestamptz NOT NULL DEFAULT now(),
  deleted_at  timestamptz NULL,
  CONSTRAINT ck_data_row_version CHECK (version > 0),
  CONSTRAINT fk_data_row_app FOREIGN KEY (tenant_id, app_id) REFERENCES app (tenant_id, id)
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_data_row_tenant_id ON data_rows (tenant_id, id);
CREATE INDEX        IF NOT EXISTS idx_data_rows_scope   ON data_rows (tenant_id, app_id, model_id, created_at DESC);
CREATE INDEX        IF NOT EXISTS idx_data_rows_gin     ON data_rows USING GIN (data jsonb_path_ops);
-- 校验：既有表行数不变；新表零行。回滚（仅本地/测试）：DROP TABLE data_rows;
```

- [ ] `data_rows` 纳入 `TenantLineConfig.TENANT_TABLES`，租户条件由拦截器统一注入（业务代码零手写 tenant_id，E09）。（证据：`data_rows`、`TenantLineConfig`）
- [ ] 复合索引以 tenant_id 打头（E17）；GIN 索引支撑 JSONB 字段过滤，表达式索引按真实慢查询再加（MVP 不做过早优化）。
- **否决动态 DDL（每模型一物理表）的代价登记**：模型定义随 draft 可变 → 每次发布可能要 DDL，破坏不可变/回滚/备份一致性，且无迁移工具（P1 拍板仍有效）；通用表牺牲部分索引/约束强度，换零 DDL 与 schema 演进自由。触发条件（回本文件重签）：单模型行数 > 100 万或 P95 查询 > 500ms 且 GIN 无法优化。

### 2.4 外部连接声明与凭据（契约 C3）

```sql
CREATE TABLE IF NOT EXISTS data_connections (
  id            uuid    PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id     uuid    NOT NULL,
  app_id        uuid    NOT NULL,           -- 连接归属到 app（与模型同作用域）
  name          text    NOT NULL,           -- 人类可读名
  kind          text    NOT NULL,           -- 'postgres' | 'http'
  endpoint      text    NOT NULL,           -- DB: jdbc:postgresql://host:port/db；HTTP: base URL
  credential_env text   NOT NULL,           -- 环境变量名（引用，不含值）
  created_by    uuid    NOT NULL,
  created_at    timestamptz NOT NULL DEFAULT now(),
  updated_at    timestamptz NOT NULL DEFAULT now(),
  deleted_at    timestamptz NULL,
  CONSTRAINT ck_conn_kind CHECK (kind IN ('postgres','http')),
  CONSTRAINT ck_conn_env  CHECK (credential_env ~ '^DIMLU_C2_[A-Z0-9_]+$'),
  CONSTRAINT fk_conn_app FOREIGN KEY (tenant_id, app_id) REFERENCES app (tenant_id, id)
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_conn_tenant_id ON data_connections (tenant_id, id);
CREATE UNIQUE INDEX IF NOT EXISTS uq_conn_app_name  ON data_connections (tenant_id, app_id, name) WHERE deleted_at IS NULL;
```

- **凭据治理定案：环境变量引用，不入库、不入 schema/bundle、不入日志**（契约 C4）。理由：①凭据使用需可逆，C7 API Key 的 sha256 单向模式**不适用**；②加密列方案要新增主密钥治理/轮换/re-encrypt 任务，MVP 无消费者；③env 引用与 P1/P2 既有 env 注入纪律一致。
  - 环境变量名约束 `^DIMLU_C2_[A-Z0-9_]+$`（fail-fast 校验，配置缺失在**查询时**指名字段报错并记日志，不在启动时校验——连接是数据不是启动配置）。
  - Postgres 环境变量为标准 JDBC URL 或 libpq 连接串（含凭据）；HTTP 环境变量为 `Bearer <token>` 或 `apikey` 值（由 kind 决定解析方式）。
- **查询定义**（写在 `extensions["dimlu:connections"].queries`，按 transport id 索引）：
  - 自建模型：声明式 `{kind:'model', modelId, fields?, filter?, sort?, limit}`，无 SQL。
  - 外部 Postgres：**只读参数化 SQL 模板** `{kind:'sql', connectionId, template:"SELECT ... WHERE x = :x", params:[...]}`——`:name` 占位+参数绑定，禁 `${}`/字符串拼接/多语句/DDL/DML，执行前 parser 白名单校验（E02）；违反即 422 不执行。
  - 外部 HTTP：`{kind:'http', connectionId, method:'GET', pathTemplate:'/users/:id', params:[...]}`——仅 GET；目标 host 必须在 `DIMLU_C2_HTTP_ALLOWLIST`（env，逗号分隔）内，默认空=全拒（SSRF 防护）；响应体 ≤2MB。
- [ ] schema/bundle 中不含凭据值、不含 env 值、不含数据库密码（证据：`credential_env`、§2.4）
- [ ] SQL 模板的 `:param` 绑定与 parser 白名单为服务端强制，前端/第三方无法绕过（证据：E02、§4.3）

---

## 3. 数据模型总览（ER）

```
app (tenant_id, id)  ──┬──< draft (tenant_id, app_id, user_id, document=ApplicationSchema+extensions)
                       ├──< revision/release (不可变快照，document 同源，含模型定义)
                       ├──< data_rows  (tenant_id, app_id, model_id, data jsonb, version)
                       └──< data_connections (tenant_id, app_id, kind, endpoint, credential_env)

bundle（签名、内容寻址）= canonical(release.document) → 含模型/连接/查询定义，不含凭据、不含业务数据行
```

---

## 4. REST API 契约（v1，唯一签发人：架构师）

### 4.1 通用约定

- 端点编号延续（P1 #1–11、P2 #12–15、JWT #16–18、C7 #19–21）→ 本批 **#22–27**，共 6 条。统一信封、错误码表 +1（`DATA_QUERY_INVALID`，422），分页沿用 `{items,total,page,limit,hasMore}`。
- 认证：仅 `auth.mode=jwt` 用户态（Bearer）；**不纳入 C7 开放面**（`X-Api-Key` 调用数据 API 返回 404，与 C7 §2.4 一致）；`env` 模式下数据面不可用（与 C7 同源纪律）。
- 归属：全部端点 URL 含 `{appId}`，租户由拦截器注入、app 存在性校验沿用 P1 #2（越权统一 404）。
- 模型定义来源：**当前激活 release 的 bundle.document**（pointer → release → bundle）——写入校验只认已发布模型，草稿态模型不接收业务写入（防「用未发布模型收数据」语义分裂）。

### 4.2 CRUD 端点（自建表）

| # | Method / Path | 请求 | 成功 | 错误码 |
|---|---|---|---|---|
| 22 | `POST /api/v1/apps/{appId}/data/{modelId}` | `{data:{...}}`（只含已声明字段） | 201 `{id, version, createdAt}` | `VALIDATION_FAILED`(422)、`NOT_FOUND`(404)、`DATA_QUERY_INVALID`(422，模型未发布) |
| 23 | `GET /api/v1/apps/{appId}/data/{modelId}` | query `page`、`limit`(≤100)、`filter`(JSON 白名单表达式)、`sort` | 200 `{items:[{id,data,version,createdAt,updatedAt}],total,page,limit,hasMore}` | `VALIDATION_FAILED`(400)、`DATA_QUERY_INVALID`(422)、`NOT_FOUND`(404) |
| 24 | `GET /api/v1/apps/{appId}/data/{modelId}/{rowId}` | — | 200 `{id,data,version,createdAt,updatedAt}` + `ETag:"v<version>"` | `NOT_FOUND`(404) |
| 25 | `PATCH /api/v1/apps/{appId}/data/{modelId}/{rowId}` | Header `If-Match:"v<version>"`；body `{data:{...}}` | 200 `{id,version,updatedAt}` + ETag | `REVISION_CONFLICT`(409 + `currentVersion`)、`VALIDATION_FAILED`(422)、`NOT_FOUND`(404) |
| 26 | `DELETE /api/v1/apps/{appId}/data/{modelId}/{rowId}` | — | 200 `{id}`（置 `deleted_at`） | `NOT_FOUND`(404) |

**语义细则**：
- `filter` 白名单表达式：`field:eq:值`、`field:contains:值`、`field:gt:值`（按字段 type 限定允许操作符），多条件 AND；不在白名单/字段未声明 → 400，不静默忽略（显式失败纪律）。
- `sort` 仅已声明字段，格式 `field:asc|desc`，单字段（MVP 不建复合索引）。
- **活规格澄清（不改契约字段，2026-12-17——QA 验收发现的 P1 存量缺陷补签）**：`sort` 排序语义按字段**声明 type 权威分派**（不做类型嗅探）：`number`/`integer` 字段 = `ORDER BY (data->>'field')::numeric`——jsonb `->>` 产出 text，纯文本排序是缺陷语义（QA 实测 amount desc=[null,-2.5,100.5,1] 非数值序）；`string`/`boolean` 维持 `data->>'field'` 文本序不变（boolean 文本序 'false'<'true' 与逻辑序一致）。**null 位置策略：asc/desc 一律显式 `NULLS LAST`**——不依赖 PG 默认（DESC 默认 NULLS FIRST 会把 null 排最前，即本次缺陷实测形态），统一沉底与「空值 = 缺失信息」直觉及数据后台惯例一致。cast 失败边界如实登记：number 字段经 #22/#25 写入校验（AC-DA-03）不可能出现非数值文本，`::numeric` cast 失败仅在绕过 API 的直接 DB 写入场景发生——此时排序报错属预期，不兜底不静默（显式失败纪律）。消费者：#23 列表 + #43 导出（P4-CONSOLE §4.3 复用同一 sort 路径，修复自动继承）。（证据：`::numeric`、`NULLS LAST`、`DataRowMapper.xml`）
- PATCH 乐观锁 CAS（与 P1 draft 同款），重复 DELETE 第二次 404（重试安全）。
- **幂等性声明**：#22 无幂等键，重试产生两行（业务语义为「新建」，客户端自行去重）；#25/#26 版本 CAS 与软删保证重试安全；#23/#24 读幂等。
- **返回上限**：单页 `limit ≤100`（沿用 P1 分页纪律）；`data` 字段中字符串 ≤8KB、数组/对象 ≤64KB（防 JSONB 超大行，422 超限拒绝不截断）。

### 4.3 查询端点（统一入口，自建+外部同一形状）

| # | Method / Path | 请求 | 成功 | 错误码 |
|---|---|---|---|---|
| 27 | `POST /api/v1/apps/{appId}/data/query` | `{transportId, input:{...}}`（transportId 解析到 extensions 内声明） | 200 `{rows:[...], total?, truncated:boolean, source:'model'\|'sql'\|'http'}` | `DATA_QUERY_INVALID`(422)、`NOT_FOUND`(404)、`STORAGE_UNSUPPORTED`(503，外部不可达)、`INTERNAL_ERROR`(500) |

- runtime 形状匹配现有 `Registry['transports']` 的 `execute(input, {signal}) → {rows, total}`：adapter 把 #27 包装为 transport 实现，页面运行时**零 schema 语义变更**（`dataSources`/`sharedDataSources` 声明不变）。
- 执行预算（逐层递减，E11）：Nginx 10s → Controller 8s → 查询执行 5s → 外部 DB/HTTP 3s；超时返回 503（外部）/422（模板非法），不半截返回。
- 行数上限：**最多 1000 行**，`truncated=true` 标记截断；超限不加分页查询则显式标记，不静默截断（显式失败纪律）。
- 外部 HTTP 响应体 ≤2MB（超限 413 语义映射为 422 `DATA_QUERY_INVALID`）；SSRF allowlist 空=全拒。
- **无写外部数据源端点**（§11）：`kind:'mutation'` 的 transport 在本批若指向外部连接 → 422 `DATA_QUERY_INVALID`（不给半实现）。

### 4.4 错误码扩展（1 个）

| code | HTTP | 语义 | 必带 data |
|---|---|---|---|
| `DATA_QUERY_INVALID` | 422 | 模型未发布/字段未声明/查询模板非法/SSRF  host 不在白名单/响应超限 | `{issues:[{path,code,message}]}`（沿用 P1 §4.3 issue 形状） |

issue code 复用/新增：`field.missing`、`field.path`、`field.type`（P3 既有）；新增 `dataModel.missing`、`connection.missing`、`query.template`、`query.ssrf`、`query.limit`（§5.2 归 TS 权威签发）。

---

## 5. 执行位置定案与语义权威边界

### 5.1 执行位置：服务端 Java（本批第一分叉的裁定，契约 C5）

| 方案 | 做法 | 判定 |
|---|---|---|
| **A. 服务端执行（定案）** | 数据面在 Java 后端：CRUD API + #27 统一查询，浏览器 transport adapter 调 API | **选 A**：凭据不出服务端、SQL 白名单可强制、租户/app 隔离由既有拦截器保证、bundle 不承载执行逻辑 |
| B. 逻辑进 bundle（浏览器直连） | 把查询定义+连接信息编译进 bundle，浏览器执行 | **否决**：①bundle 不可变+签名，凭据/连接信息入 bundle = 泄露 + 改凭据要重发版；②浏览器直连 DB 不可控（SSRF/注入/端口暴露）；③发布物是渲染快照不是数据代理——角色错配 |
| C. node sidecar 执行数据查询 | 复用 dimlu-compiler 跑查询 | **否决**：sidecar 职责是编译门禁（无状态、无 DB/凭据），引入数据源会扩散故障域并打破 P3 §5.1 契约 |

**结论**：**TS 语义权威与服务端执行不冲突——两者管辖不同面**：`packages/schema`/`packages/runtime` 管「schema/查询定义合法性」（编译期，node sidecar 执行），Java 管「已校验声明的执行与传输安全」（运行期，参数绑定、allowlist、超时）。Java **不复刻** validate.ts 的语义规则；执行期只做独立的注入防护（这是传输安全，不是 schema 校验的第二权威）。

### 5.2 编译期校验扩展（走 TS 权威，不新造）

- [ ] 冻结/发布时 node sidecar 对新 issue code 做引用解析：transport 声明指向的 `dataModel`/`connection` 必须存在、字段引用必须声明、SQL 模板参数与 `:param` 一致、HTTP host 必须在 allowlist；诊断 `{path,code,message}` 沿用 P3 §3.4，message 原样透传 TS 文案。（证据：`dataModel.missing`、`connection.missing`、`query.template`）
- [ ] `compile.mode=structural` 下不做深度引用解析（与 P3 双模式契约一致）；`node` 模式下启用。已知差距：structural 模式下模型/连接无效仍可发布，运行时 #27 返回 422/503——登记为双模式既有语义差异，不单独加门禁。
- [ ] Java 侧不得出现 `validate.ts` 规则的复刻实现（P1 §6.1 / P3 §5.4 红线，能力缝不变量）。（证据：代码评审 + P3 AC-14 延伸）

### 5.3 data.mode 双模式与运行时链路

- 配置项：`DIMLU_C2_DATA_MODE`，取值 `demo`（默认）| `platform`；非法值启动失败指名字段（E18）。
- `demo`：现有前端 transports（`demo.peopleQuery` 等）行为逐字节不变；数据 API 存在但不被运行时使用（不删、不调用——非孤儿：有 platform 消费者与 C7/OpenAPI 潜在外部消费者，且实现批次以双模式显式登记）。
- `platform`：运行时 `dataSources` 中 transport id 命中 `extensions['dimlu:connections']` 声明 → adapter 调 #27；未命中 → 沿用前端 registry（渐进迁移，不一次性切换）。
- 运行时读链：`/:appId/workbench` → pointer → release → bundle.document（含模型/连接声明、无凭据）→ transport adapter → #27 → 服务端按 release 快照校验 → `data_rows` / 外部执行 → 渲染。
- [ ] 两模式下既有页面渲染行为（无数据声明的页面）逐字节一致。（证据：双模式 golden 回归）

---

## 6. 生命周期与 bundle 边界（契约 C6）

| 对象 | 进 draft/revision/release/bundle？ | 理由 |
|---|---|---|
| 模型定义（`dimlu:dataModels`） | **进**，随 bundle 签名 | 页面与数据契约同版本、不可变；体积 KB 级 |
| 连接声明（`dimlu:connections`：connectionId / endpoint / query 模板 / credential_env 引用） | **进** | 渲染时 runtime 需要知道 transport 指向；只含引用，不含凭据值 |
| 凭据值 / env 实际值 | **永不进** | 泄露域隔离；改凭据不触发重发版 |
| 业务数据行（`data_rows`） | **永不进** | 高频可变、体积大（MB–GB）；bundle 是不可变发布快照，签名链不可承载；数据随 tenant/app 独立隔离 |

- 模型演进：字段增删改 = 新 draft → 新 release（新 bundle）。**禁止改字段 type/id**（破坏历史数据）；允许新增可选字段、逻辑删除字段（不物理删历史行数据）；删除模型/改 type 用新 model id 走新建（expand/migrate/contract 纪律，P1 §8.2）。
- 历史 release 的页面仍按**自己的 bundle 快照**解析模型定义（老页面读老模型），新 release 才用新模型——与 P1「workbench 看到恰好那一版」不变量一致。
- [ ] 业务数据行写入按当前 active release 的模型定义校验，草稿态模型不接收写入。（证据：§4.1、AC-DA-03）

---

## 7. 前端触点边界

- `demo` 模式：**零改动**。
- `platform` 模式：新增 transport adapter（把 `Registry['transports']` 的一个 transport 实现改为调用 #27），页面 schema/`dataSources` 声明不变；`compileValue`/`compilePageActions`/`withApplicationMethods` 全部不动（TS 语义权威零改动）。
- **不在浏览器落数据行缓存**（避免重演 C7 本地目录双写漂移）；离线写入不做（显式登记）。
- [ ] 前端 diff 限定在 transport adapter + 错误码枚举（若 `DATA_QUERY_INVALID` 需提示），无 schema/渲染器改动。（证据：git diff --stat）

---

## 8. 安全与配额

- **租户/app 双隔离**：`data_rows`/`data_connections` 均纳入 TENANT_TABLES + `app_id` 第二维度，URL 带 appId 且校验归属；越权统一 404（E09）。
- **行级权限：本批不做**（RBAC 未做，tenant+app 隔离对 MVP 足够）。触发条件：多角色共享同一 app 的数据且需按角色过滤行/列——届时回本文件补签，与 C4 RBAC 联动。
- **SQL 注入防护**：参数化 `:param` 绑定（PGPreparedStatement），禁 `${}` 拼接、禁多语句、禁 DDL/DML，parser 白名单 + 关键字扫描；违反 422 不执行（E02）。
- **SSRF 防护**：HTTP allowlist 默认空（全拒），显式配置域名/IP 后放行；禁重定向到非白名单 host；超时 3s；响应 ≤2MB。
- **查询配额**：行数上限 1000 + 分页 ≤100 + 字段体积上限（§4.2）；**不新造限流体系**（C7 限流只开放面 key 态；数据 API 仅用户态）。触发条件：数据 API 暴露给 API Key 或多租户滥用出现时回本文件补签。
- **审计**：数据面写操作沿用用户态既有日志（requestId + 主体），**不进 C7 `api_write_audit`**（那是 key 态开放面审计表，语义不同）；数据行自身有 created_at/updated_at/version 可追溯。
- [ ] 参数绑定与 allowlist 强制在服务端，前端无绕过路径。（证据：E02、§8）

---

## 9. 能力缝三角

| 能力 | 定义 | 实现 | 消费者 | 默认值 | 失败语义 |
|---|---|---|---|---|---|
| 自建表 CRUD | §4.2 六端点契约 | `DataRowController/Service/Repository` + `data_rows` | 表单物料运行时（platform 模式） | — | 越权 404；版本冲突 409；字段非法 422 |
| 统一查询 | §4.3 #27 契约 | `DataQueryService`（model/sql/http 三执行器） | transport adapter | 1000 行上限 | 模板非法 422；外部不可达 503；截断标记 true |
| 连接凭据 | §2.4 env 引用 | `data_connections.credential_env` + 服务端读取 | 查询执行器 | 无 env = 查询失败 | 查询时 fail-fast 指名字段；不入日志 |
| 编译期引用校验 | §5.2 issue code | node sidecar（TS 权威） | 冻结/发布门禁 | structural 不校验 | 422 issues；Java 无复刻 |
| 数据后台 UI | **无定义、无实现、无消费者** | — | — | — | **本批不建**（C6 后续批次） |
| 外部写 | **无定义、无实现、无消费者** | — | — | — | **本批不建**（§11 触发条件） |

## 10. 验收标准（EARS，每条带证据）

- [ ] **AC-DA-01**（ubiquitous）系统应保证 `extensions['dimlu:dataModels']` 与 `extensions['dimlu:connections']` 通过 `data-model.v0.1.json` 双端校验，且 `schemaVersion` 仍为 0.1.0、存量 draft/release/bundle 逐字节可读。（证据：`data-model.v0.1.json`）
- [ ] **AC-DA-02**（event）当 `data.mode=demo` 时，系统应保持现有 transports 与页面渲染行为逐字节不变；切换 `platform` 需显式 env + 重启，非法值启动失败指名字段。（证据：`DIMLU_C2_DATA_MODE`）
- [ ] **AC-DA-03**（unwanted）若 model 未在当前 active release 定义，或字段未在模型中声明，则系统应拒绝业务写入（422 `DATA_QUERY_INVALID`/`VALIDATION_FAILED`），草稿态模型不接收数据。（证据：§4.1、§6）
- [ ] **AC-DA-04**（event）当 key 态或用户态越权访问其他租户/其他 app 的数据行时，系统应返回 404 `NOT_FOUND` 且逐字节无泄漏。（证据：`data_rows`、E09）
- [ ] **AC-DA-05**（event）当 PATCH 数据行携带与当前 `version` 匹配的 `If-Match` 时，系统应更新 `data` 并递增 version；不符时返回 409 + `currentVersion`，不静默覆盖。（证据：`ck_data_row_version`、§4.2 #25）
- [ ] **AC-DA-06**（unwanted）若 SQL 模板含 `${}`/多语句/DDL/DML 或 HTTP host 不在 allowlist，则系统应返回 422 `DATA_QUERY_INVALID` + issue，不执行查询。（证据：E02、§8）
- [ ] **AC-DA-07**（ubiquitous）系统应保证查询执行超时逐层递减（Controller 8s → 查询 5s → 外部 3s），超 1000 行标记 `truncated=true` 不静默截断。（证据：§4.3、E11）
- [ ] **AC-DA-08**（unwanted）若连接凭据环境变量缺失，则系统应在查询时 fail-fast 指名字段、返回 503 `STORAGE_UNSUPPORTED`（外部）或 422（声明非法），日志不含凭据值。（证据：`credential_env`、§2.4）
- [ ] **AC-DA-09**（event）当结构模式与 node 模式分别冻结/发布含数据声明的 schema 时，系统应按 P3 双模式契约：structural 不校验深度引用、node 校验新 issue code 且 message 与 TS 逐字一致，Java 侧无校验规则复刻。（证据：§5.2、P3 AC-14 延伸）
- [ ] **AC-DA-10**（ubiquitous）系统应保证 bundle 含模型/连接/查询声明但不含凭据值与业务数据行；历史 release 按自身 bundle 快照解析模型。（证据：§6、bundle canonical）
- [ ] **AC-DA-11**（ubiquitous）`data_rows`/`data_connections` 应纳入 `TenantLineConfig.TENANT_TABLES`，归属列第一列 tenant_id，复合索引以 tenant_id 打头。（证据：`TenantLineConfig`、`uq_data_row_tenant_id`）
- [ ] **AC-DA-12**（unwanted）若 `X-Api-Key` 调用数据 API，则系统应返回 404（数据面不纳入 C7 开放面）。（证据：C7 §2.4、§4.1）

## 11. 明确不做（每条带原因）

| 不做 | 原因 |
|---|---|
| 动态 DDL（每模型一物理表） | 模型随 draft 可变 → DDL 破坏不可变/回滚/备份，且无迁移工具；通用 JSONB + GIN 足够 MVP。触发条件：单模型 >100 万行或 P95 >500ms 且 GIN 无解 |
| 业务数据行进 bundle/签名链 | MB–GB 高频可变 vs 不可变发布快照，角色错配；凭据更绝不可进 |
| 浏览器直连外部数据源（逻辑进 bundle） | 凭据泄露 + SSRF/注入不可控 + bundle 角色错配（§5.1 定案） |
| 外部写（mutation 指向外部连接） | 外部副作用需 outbox/幂等/对账，MVP 无消费者；返回 422 不半实现。触发条件：真实外部写集成需求 |
| 行级权限/RBAC | RBAC 未做（C4 后续批次）；tenant+app 隔离对 MVP 足够。触发条件：多角色共享 app 数据需按角色过滤 |
| 数据后台 UI / 报表 / 导入导出 | C6 后续批次；本批只交 API 与运行时消费 |
| 离线数据写入缓存 | 重演 C7 本地目录双写漂移；显式不做 |
| 凭据加密列 / secret manager | env 引用与既有纪律一致、无新主密钥治理。触发条件：用户需自助在 UI 添加连接且不能配 env |
| 新限流体系 | C7 限流只开放面 key 态，数据 API 仅用户态；行数/超时/分页是主保护 |

## 12. 门禁映射

| 规则 | 落地位置 | 门禁 |
|---|---|---|
| 越权（IDOR） | 拦截器 + appId 归属校验 | E09 |
| 参数/字段边界校验 | Controller 入口 + data-model schema | E01/E02 |
| 新错误码登记 | `ErrorCode` +1 | E15 |
| SQL 注入/SSRF | 参数绑定 + allowlist | E02 |
| 外部调用超时 | §4.3 预算表 | E11 |
| 配置 fail-fast | `DIMLU_C2_DATA_MODE`、credential_env | E18 |
| 复刻校验规则 | Java 无 TS 规则复刻 | 代码评审 / P3 AC-14 |
| 单文件 ≤300 行 | 新增 data 包文件 | G03 |

## 13. 术语三行制

```
[术语] 双数据源（流派 C）
[人话] 既能用平台自己的表存数据，也能连已有的库/接口查数据
[决定] 自建走 data_rows（通用 JSONB）；外部走 connections + 参数化 SQL/HTTP GET；服务端执行
[代价] 高：两张新表+三执行器+双模式；换来不用先把业务数据搬进平台就能用

[术语] 模型定义随 bundle，数据行不随
[人话] 页面长什么样、字段有哪些跟着发布版走；表里的业务数据天天变，不打包
[决定] 定义进 extensions 随 release 签名；行数据独立表按 tenant/app 隔离
[代价] 低：bundle 保持 KB 级；换来历史页面永远按自己的模型快照解析

[术语] 语义权威 vs 执行位置
[人话] 谁说了算（TS 校验规则）和谁干活（Java 跑查询）是两件事
[决定] 编译期校验走 TS→node sidecar；运行期执行/注入防护走 Java，两者不互相复刻
[代价] 低：不新增第二套校验规则；换来数据面不破坏 P3 的零复刻红线
```

## 14. 待拍板事项

| # | 事项 | 选项 | 倾向 | 建议过目层级 | 主理人裁定 |
|---|---|---|---|---|---|
| 1 | 自建存储形态 | A. 通用 JSONB 行表 + GIN（本 Spec） B. 每模型一动态物理表 | **A**：零 DDL、演进自由；牺牲部分索引/约束 | **用户过目**（查询上限与性能天花板是业务取舍） | **A 签** |
| 2 | 外部查询定义形式 | A. 混合（自建声明式 + 外部参数化 SQL/HTTP GET，本 Spec） B. 纯声明式（禁 SQL 模板） | **A**：连已有库必须有表达力；注入面由参数绑定+白名单封住 | **用户过目**（SQL 模板的攻击面与功能收益） | **A 签** |
| 3 | 凭据治理 | A. env 引用（本 Spec） B. 加密列 + 主密钥治理 | **A**：凭据需可逆、sha256 不适用；env 无新密钥域 | **用户过目**（运维负担 vs 自助添加连接） | **A 签** |
| 4 | `data.mode` 默认值 | A. demo（默认，存量零行为变化） B. platform | **A**：Expand→Migrate→Contract 纪律 | 架构师可定知会 | **A 签** |
| 5 | 行级权限 | A. 本批只做 tenant+app 隔离 B. 同步做行/列级权限 | **A**：RBAC 未做（C4），无角色可裁 | 架构师可定知会；与 C4 联动触发条件 | **A 签** |
| 6 | 业务数据进 bundle | A. 不进（本 Spec） B. 进 | **A**：不可变快照 vs 高频可变数据角色错配，无 B 的可行实现 | 架构师可定知会（技术不可行，非取舍） | **A 签** |

**锁定登记（2026-12-14）**：主理人四项拍板全按倾向签定——①通用 JSONB 行表、②混合查询定义（含参数化 SQL 模板）、③env 引用凭据、④三项架构师可定项；契约锁定，ADR-0011 状态改「已接受」。

## 15. 变更记录

| 日期 | 变更 | 签发 | 性质 |
|---|---|---|---|
| 2026-12-14 | 初版契约签发（双数据源、执行位置服务端定案、bundle 边界、六端点+查询端点、双模式、配套 ADR-0011） | 高见远 | 契约（待评审） |
| 2026-12-14 | **契约锁定**：主理人签字——四项全按倾向签定（通用 JSONB / 混合含 SQL 模板 / env 凭据 / 三项可定）；§14 补主理人裁定列与锁定登记；ADR-0011 状态改「已接受」 | 主理人 2026-12-14 签字 | 契约锁定 |
| 2026-12-14 | **实现澄清（不改契约字段）**：`data-model.v0.1.json` 唯一签发位置定为 `dimlu-core` 资源侧；前端 AJV 即时校验因本批无消费者（无数据模型编辑 UI）明确不实现、不复制 schema 文件，C6 需要时回签同步路径；§5.2 TS 深度 issue code 权威不变，Java 禁复刻 | 高见远（契约签发权） | 活规格澄清 |
| 2026-12-17 | **活规格澄清（QA 验收 P1 缺陷补签，不改契约字段）**：#23 sort 数字字段排序语义 = 按字段声明 type 分派——`number`/`integer` 走 `(data->>'field')::numeric` cast（jsonb `->>` 产出 text 是缺陷根源）、`string`/`boolean` 文本序不变；asc/desc 一律显式 `NULLS LAST`（不依赖 PG DESC 默认 NULLS FIRST）；cast 失败依赖写入校验前置，脏数据直写 DB 报错属预期不兜底；#43 导出 sort 自动继承 | 高见远（契约签发权） | 活规格澄清 |

---

## 16. 实现注记（后端 贝洛奇，2026-12-14；只注记实现事实，不改契约字段）

### N-1 `data-model.v0.1.json` 唯一签发位置（§2.1 架构师回签口径）

按架构师 2026-12-14 回签：schema 文件只放 `dimlu-core/src/main/resources/schema/data-model.v0.1.json`
作为唯一签发位置；本批无数据模型编辑 UI（C6 才有），前端 AJV 即时校验不实现、不复制副本。
`DataSchemaValidator` 用通用 draft-07 校验器校验声明载荷形状；语义 issue code 仍归 TS→node sidecar，
Java 不复刻 `validate.ts` 规则（§5.1/§5.2 权威边界）。

### N-2 active release 解析与 bundle 边界（§4.1/§6）

`ActiveReleaseDocumentAdapter`：pointer → release → `ReleaseService.readBundle`（沿用 P1 唯一验签边界）
→ `bundle.ir`（ApplicationSchema + extensions）。写入只认当前 active release，草稿态模型不收数据；
历史 release 按自身 bundle 快照解析。bundle 只含模型/连接/查询声明，**不含任何 data_rows 内容**；
真库冒烟 GET #8 断言 bundle 内 `dimlu:dataModels`/`dimlu:connections` 存在、`data_rows` 不存在。

### N-3 连接声明解析顺序（§2.4 契约文字的运行时落法）

契约没有连接管理 API，连接声明位于 `extensions['dimlu:connections'].connections`（随 bundle 签名不可变）；
`data_connections` 物理表同时按 §2.4 建成（运维预置连接）。运行期 `DataModelResolver.connection` 采用
「bundle 声明优先 → 物理表回退」，两种来源都不含凭据值，只提供 `credential_env` 引用名。
凭据缺失在**查询时** fail-fast（422/503 指名字段），不在启动时校验（连接是数据不是启动配置）。

### N-4 SQL 模板执行防护（§2.4/§8）

`SqlTemplateExecutor`：jsqlparser 解析 + 关键字黑名单（禁 DDL/DML）+ 禁 `${}`/多语句/尾分号归一，
仅接受单条 SELECT；`:param` 占位用扫描器跳过字符串字面量后替换为 `?`，按出现顺序
`PreparedStatement.setObject` 绑定；`setQueryTimeout(3)` + `setMaxRows(1001)`；
env 值支持标准 JDBC URL 与 libpq 串（转 JDBC 参数）。日志只记 credentialEnv 名与异常类型，
不记 URL/凭据/SQL 值（E16）。

### N-5 HTTP GET 执行防护（§2.4/§8）

`HttpQueryExecutor`：host 精确匹配 `DIMLU_C2_HTTP_ALLOWLIST`（空=全拒），`Redirect.NEVER` 防跳转绕过，
connect/request 3s，响应体 ≤2MB；pathTemplate 的 `:param` 用 URL 编码替换；
env 值以 `Bearer ` 开头走 Authorization，否则走 X-Api-Key 头（值只进请求头，不入日志）。

### N-6 真库冒烟中发现并修复的三处实现缺陷（证据留存）

1. `data` 为 jsonb，CAS UPDATE 的 `#{data}` 必须显式 `typeHandler=JsonbStringTypeHandler`（否则 500）。
2. 查询 5s 预算跑在 `CompletableFuture` 公共池，`TenantContext`/MDC 为 ThreadLocal 不自动传播——
   工作线程显式继承 tid/sub/requestId 并在 finally 清理（否则租户拦截器拒绝裸查询）。
3. #27 查询端点必须有 app 存在性校验（沿用 P1 #2），否则跨租户返回 422 而非 404（AC-DA-04）。

### N-7 双模式与开放面边界

- `data.mode=demo`（默认）存量页面/transport 逐字节不变；数据 API 仍存在但不被运行时 adapter 调用。
- `data.mode=platform` 才启用服务端 transport adapter（前端贾思敏侧实现，本批后端只提供 #27）。
- 数据 API 不纳入 C7 开放面：key 态被 ApiKeyOpenApiGate 404；`auth.mode=env` 下控制器守卫 404。

### N-8 门禁与本批自检

- `mvn -o test`：192 tests（176 基线 + 16 新增），0 failures/0 errors。
- 工程门禁 `--min-sev P0`：0 命中，exit 0。
- 真库隔离冒烟：新建两个表零行 Expand；platform 模式全链（发布声明→建行→filter 列表→ETag CAS→
  model 查询→SQL 注入 422→SSRF 422→软删→重复删 404→越权 404→bundle 边界）与 demo 模式零行为变化均通过。
- 全量 P1 47 处（C7 交付基线 44 + 新增 3 处机械误报）：`DataQueryController`/`SqlTemplateExecutor`
  被扫「列表查询无上限」（前者是 #27 rows 返回、后者是占位参数名列表）；`DataRowService`
  被扫「offset 分页缺游标」，实为契约固定的 `{items,total,page,limit,hasMore}` 分页与
  `limit+1` 截断探测。P0 全过，未删任何门禁规则。

### N-9 QA-2 验收两项 P1 定向修复（2026-12-14）

- P1-1：`DataRowService.parseFilters` 对 `gt` 操作数按 `BigDecimal` 前置解析，非数字字面量
  返回 400 `VALIDATION_FAILED` + issues，不再让 `(data->>?)::numeric` 的 PSQLException 冒泡成 500
  （§4.2 #23 错误码回归）。
- P1-2：`DataRowService.delete` 先 `findById(appId,rowId)` 并比对 `modelId`，不匹配统一 404；
  软删守卫不变（重复删仍 404、跨模型不再误删他模型行）。
- 两项各有定向单测（`DataRowApiTest.numericGtAndCrossModelDeleteRegressions`，含正常 gt/正常删回归），
  真库 8084 定向复验 2 次口径均通过（`VALIDATION_FAILED`/`NOT_FOUND`/行未被误删/正常删 200）。

### N-10 sort 数值序修复实现注记（QA F-1 P1 补签落地，贝洛奇 2026-12-17）

- 解析层：`DataRowQueryParser.Sort` 增 `numeric` 位——`parseSort` 按字段声明 type 权威分派
  （number/integer -> true；不做类型嗅探；缺省 created_at 恒 false）。#23 列表、#27 行查询、
  #43 导出共用同一 Sort 产物，修复单点生效（消费者自动继承，无第二套排序逻辑）。
- SQL 层：`DataRowMapper.xml` selectPage/streamExport 排序 `<choose>` 增 numeric 分支
  `(data->>'field')::numeric`，全部分支显式 `NULLS LAST`（含 created_at 列——NOT NULL 行为等价，
  统一形态）；次序键 `id DESC` 不变（分页稳定性）。未加 NULLIF 兜底空串——按补签口径
  cast 失败仅在绕过 API 直写 DB 时发生，报错属预期（显式失败纪律）。
- 端口层：`DataRowRepository.findPage/streamAll` 增 `sortNumeric` 参数；测试桩 FakeRows 镜像
  同语义（数值比较 + asc/desc 一律 null 沉底；非数值文本抛 IllegalStateException 镜像 cast 失败）。
- 自检：`mvn -o test` 300/300（298 基线零回归 + 新增 2：#23 数值序/NULLS LAST/string 不回归、
  #43 导出继承数值序）；真库隔离冒烟 QA 实测集 {100.5,-2.5,null,1}：desc=[100.5,1,-2.5,null 沉底]
  （缺陷形态 [null,-2.5,100.5,1] 已修）、asc 数值序、name:desc 文本序不变；判别用例 999 vs 1000
  desc=[1000,999]（文本序则相反）——cast 在真库确认生效。工程门禁 delta 0（E29 34 处为
  修复前既有误报类命中，本批未新增），RBAC 单点 OK。
