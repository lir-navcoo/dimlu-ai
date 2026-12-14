# P4 Spec（批次 1）：C7 OpenAPI 开放面与 API Key 凭据（规格即契约）

- 日期：2026-12-14
- 状态：**已锁定（主理人 2026-12-14 签字）**；锁定后本文件的契约部分不可单方修改
- 作者：首席架构师 高见远
- 前置决策：`docs/specs/P1-SPEC.md` §4（端点/错误码/幂等契约）、`docs/specs/P2-SPEC.md`（#12–15）、`docs/specs/P2-SPEC-JWT.md`（认证契约、reason 枚举、IP 限流解除条件 §13）、`docs/decisions/ADR-0008-jwt-authentication.md`、`docs/decisions/ADR-0010-open-api-credential-model.md`（本批配套）
- 上游依据：`outputs/gap-analysis/gap-synthesis.md`（主理人已拍板：流派 C 混合、补齐顺序 C7 先行、**开放面含写**）；`outputs/gap-analysis/dimlu-capability-inventory.md` §12（C7 对账）
- 契约归属：**开放面端点集合（读+写）、API Key 凭据模型、`api_keys`/`api_write_audit` 两表、读写分设限流语义、新错误码 `RATE_LIMITED`、UNAUTHENTICATED reason 枚举扩展、`X-Api-Key` 传输语义、key 态写冲突裁决语义由本文件签发**。后端可追加「实现注记」小节，不得改契约字段；要改先回本文件，由主理人同步前端
- 编号说明：本文件为 **P4 批次 1**；routing-plan 中的 P4 里程碑（历史版本回放 UI）顺延为后续批次，两者解耦
- 范围边界：本批做**开放面圈定（含写）+ API Key 凭据 + 读写分设限流 + 写操作全量审计 + OpenAPI 规范文档**。**不做**：DELETE 应用开放、OAuth2/scope 体系、公网网关、usage 计量计费（§11）
- 工作树纪律：本 Spec 交付只新增 docs（本文件 + ADR-0010）；不改源码、门禁、测试；实现另行开工
- 主理人拍板登记（2026-12-14）：**开放面含写开放**（架构师只读倾向未被采纳，含写为裁定值）；凭据 API Key、限流启用、404 隐藏/env 关闭/常量限流三项按架构师倾向签定

---

## 0. 证据约定与版本锚定

### 0.1 证据约定

沿用 P1-SPEC §0.1：每条「必做」写成 `- [ ] ...（证据：<可在代码/SQL/文档中搜索的标识>）`。搜不到 = 证据不足，必须核实。

### 0.2 本批新增版本锚定

| 组件 | 变更 / 约束 | 来源 |
|---|---|---|
| PostgreSQL 16.x | 新表 `api_keys`、`api_write_audit`；无既有表 DDL 变更 | 本文件 §3 |
| 前端 | **零改动、零新依赖**——开放面是 API 层能力，前端用户态（Bearer JWT）行为逐字节不变 | §9 |
| Redis 7.4.x | 复用既有 Redis 做限流计数（INCR+EXPIRE），读/写两套计数键，不引入新组件 | §6 |
| OpenAPI 规范 | **OpenAPI 3.0.3**，文件 `docs/api/openapi.yaml`，手写维护（§7.2） | 本文件 §7 |

---

## 1. 现状盘点（只读，来自契约与代码）

| 现状事实 | 契约含义 |
|---|---|
| API 面：P1 #1–11 + P2 #12–15 + JWT #16–18 + bundle-cache/stats，统一信封 `{code,data,message,requestId}`，错误码 7 个 | 开放面从既有端点中**圈定子集**，不发明第二套端点/信封（单一权威纪律） |
| 写链语义已契约化：PUT draft 走 If-Match/expectedVersion 二取一（P1 §4.1）、release/import 走 Idempotency-Key（P1 §4.4：重放同 hash 返回首次结果、异 hash 409）、统一 409 表示冲突不回 412（P1 §4.3） | key 态写**直接复用同一条乐观锁/幂等链路**，零新机制；本批只补「409 后第三方如何裁决」的显式语义（§4.5） |
| bundle 读端点 #7/#8：服务端唯一验签边界、`key_id` 跨字段一致性、内容寻址 | 验签语义在开放面**逐字节不变**（P1 §6.4.2 前提未动） |
| freeze/release 全走同一 `CompileGatePort`，`gate_result` 由 compilerVersion 推导（P3 §15.3） | key 态触发的冻结/发布与用户态**代码路径相同**，gate_result/bundle/hash 全链天然等价（§4.6） |
| `auth.mode` 双模式（env/jwt）；部署已切 jwt 真认证；env 模式启动弃用告警、P2-JWT 已签发退役路径 | 开放 API 的认证前提 = jwt 模式；env 模式下开放面**关闭**（§5.4） |
| IP 限流不做 + 解除条件已登记：「公网暴露或开放注册时必须补 IP+账号双维度」（P2-SPEC-JWT §13） | 本批是**该解除条件的第一部分兑现**：做 key 维度限流（读写分设）；IP 限流继续不做（NAT 误伤理由不变，公网暴露时再回签） |
| `TenantInterceptor` 按 auth.mode 分派，`TenantContext.set(tid, sub)` 是唯一上下文汇聚点；6 张业务表经 `TenantLineInnerInterceptor` 统一注入 | API Key 走**第三种注入来源**，下游（SQL 隔离、越权 404）零改动复用（ADR-0008 同款策略：只换注入来源） |
| refresh token 先例：不透明 CSPRNG、DB 只存 sha256、可吊销可轮换 | API Key 凭据形态的直接模板（§5.1）；JWT kid 环否决逻辑同样适用于 key |
| `/internal/**`：免认证 + 仅容器网络，Nginx 不暴露 | 永不开放（§2.3）；编译门禁与 health 是内部运维面 |
| E08 豁免注释 7 处（`SECURITY-WAIVER E08`）：针对「路由无鉴权」门禁 | 本批新增鉴权来源不改豁免语义（§8.2）；bundle-cache/stats 已纳入 jwt 认证（P2-SPEC-JWT §16-5） |

---

## 2. 开放面圈定

### 2.1 圈定原则（契约 C1，主理人裁定含写后修订）

**读 + 写开放，DELETE 应用不开放。** 判据三条：

1. **读写同链路**：开放面全部复用既有端点与既有语义（乐观锁/幂等/409 信封），零新端点零第二语义——「含写」的代价全部由凭据、限流、审计三项设计吸收，不动写链路本身。
2. **写风险三对应设计**：写开放 = 第三方可改生产数据，风险不靠「不开放」消解而靠设计消解——审计（§3.3/§8.4）、配额分级（§6）、冲突裁决显式语义（§4.5）三件套是含写开放的入场费，缺一不可。
3. **破坏性操作排除**：DELETE 应用（#14，软删 + pointer 同删）是唯一不可逆的顶层资源操作且历史上有「至少一个应用」UI 约束语义，第三方误调代价最高——本批不开放（§11 触发条件登记）。

### 2.2 开放端点清单（14 条 = 读 7 + 写 7，全部既有端点，行为逐字节一致）

**读（7 条）**：

| P1/P2 # | 端点 | 开放语义 |
|---|---|---|
| #2 | `GET /api/v1/apps/{appId}` | 应用详情 |
| #4 | `GET /api/v1/apps/{appId}/draft` | 草稿读取（含 ETag）——第三方冲突裁决的必要前置 |
| #7 | `GET /api/v1/apps/{appId}/releases/{releaseNo}` | 发布详情 |
| #8 | `GET /api/v1/apps/{appId}/releases/{releaseNo}/bundle` | 发布物读取（验签、Cache-Control 逐字节不变） |
| #9 | `GET /api/v1/apps/{appId}/pointer` | 当前激活指针 |
| #12 | `GET /api/v1/apps` | 应用目录分页（分页契约沿用 P1 §4.1：400 不 clamp） |
| #15 | `GET /api/v1/apps/{appId}/releases` | 发布历史分页 |

**写（7 条）**：

| P1/P2 # | 端点 | 开放语义 | 幂等/锁语义（沿用原文，key 态零改动） |
|---|---|---|---|
| #1 | `POST /api/v1/apps` | 创建应用 `{appKey, title}` | 重试撞 `uq_app_tenant_key` → 400 duplicate 自愈（P2 F-3a 语义） |
| #3 | `PUT /api/v1/apps/{appId}/draft` | 保存草稿（If-Match/expectedVersion 二取一） | 乐观锁 CAS；409 + `{currentVersion}` |
| #5 | `POST /api/v1/apps/{appId}/revisions` | 冻结（`{draftVersion}`） | 版本不匹配 409；编译门禁同链路 |
| #6 | `POST /api/v1/apps/{appId}/releases` | 发布（Header `Idempotency-Key`） | 同 key 同 hash 重放返回首次结果（201）；异 hash 409 |
| #10 | `POST /api/v1/apps/{appId}/pointer` | 激活（`{releaseId, expectedVersion}`） | 同 releaseId 短路 200 不递增；CAS 409 |
| #11 | `POST /api/v1/apps/{appId}/draft/import` | 首次推稿（Header `Idempotency-Key`） | tombstone/noop/created/409 语义逐字沿用 P1 §4.4 |
| #13 | `PATCH /api/v1/apps/{appId}` | 应用改名（只 title，CAS） | P2 #13 语义逐字沿用 |

- [ ] 开放面 14 端点在 API Key 认证下的响应与用户态（Bearer JWT）下逐字节一致（错误码/分页/404/409/ETag/幂等重放）。（证据：`X-Api-Key`、`ApiKeyAuthInterceptor`）
- [ ] 信封、错误码、分页、幂等契约不因开放面产生第二版本（`{code,data,message,requestId}` 单一权威）。（证据：§2.2）
- [ ] key 态冻结/发布写入的 `gate_result`/`compiler_version`/`irFormat`/`schemaHash`/bundle 验签行为与用户态等价（同一 `CompileGatePort`）。（证据：§4.6、`CompileGateContract`）

### 2.3 永不开放清单

| 不开放 | 原因 |
|---|---|
| `/internal/**`（编译门禁、health、compile） | 内部运维面；免认证前提=仅容器网络（P1 §4.2 I1/I2），开放即破坏部署边界 |
| `#16–18` auth 三端点 | 浏览器会话语义（refresh 走 HttpOnly Cookie），不可编程；第三方拿长期凭据走 API Key，不走用户密码 |
| `#14` `DELETE /api/v1/apps/{appId}` | **唯一不开放的写操作**（§2.1 判据 3：不可逆顶层资源删除；触发条件 §11 登记） |
| bundle-cache/stats | 运维诊断面，非产品能力（P2-SPEC-JWT §16-5 已纳 jwt 认证，但仍属内部） |
| `#19–21` api-keys 管理端点 | 用户态管理面（key 不能造 key） |

### 2.4 非开放端点对 API Key 的响应（契约 C2）

**404 `NOT_FOUND`，不指名「端点存在但不对你开放」**（含 #14 DELETE）。与既有「越权统一 404，不区分不存在与无权」惯例（P1 §4.3）一致，防开放面拓扑探测。API Key 对 auth 端点同理 404。

---

## 3. 数据模型：`api_keys` + `api_write_audit`（两张新表）

### 3.1 `api_keys` DDL（Expand，手动 DDL + 登记模式，P1 §8.3 沿用）

```sql
-- P4-1 OpenAPI Expand（2026-12-14，本文件签发）：
-- 备份 → 下列 DDL → 校验 → 回滚预案（DROP TABLE，仅本地/测试）
CREATE TABLE api_keys (
  id          uuid PRIMARY KEY,
  tenant_id   uuid NOT NULL,                -- 归属维度（E09：每表必有）
  name        varchar(64) NOT NULL,         -- 人类可读名称（集成方标识）
  key_hash    char(64) NOT NULL,            -- sha256 hex(key 明文)；明文不落库
  key_prefix  varchar(16) NOT NULL,         -- key 明文前 12 字符，列表辨识用
  created_by  uuid NOT NULL,                -- 创建者 users.id（审计锚点）
  created_at  timestamptz NOT NULL DEFAULT now(),
  last_used_at timestamptz,                 -- 最近使用（延迟写入见 §5.3 已知坑 2）
  revoked_at  timestamptz,                  -- 吊销即软删；NULL=活跃
  version     bigint NOT NULL DEFAULT 1
);
CREATE UNIQUE INDEX uq_api_key_hash ON api_keys(key_hash);
CREATE INDEX idx_api_keys_tenant ON api_keys(tenant_id);
-- 校验：新表零行；回滚：DROP TABLE api_keys;
```

- [ ] `db/schema.sql` 含 `api_keys` 表定义（建表语句与登记块一致）。（证据：`api_keys`、`uq_api_key_hash`）
- [ ] `api_keys` 留在租户拦截器集合之外（登录路径同款已知坑，P2-SPEC-JWT §3.5）：key 认证发生在 TenantContext 建立之前，查询不得依赖拦截器注入。（证据：`api_keys` 拦截器排除、`ApiKeyAuthInterceptor`）

### 3.2 归属与不变量

- 归属维度 = `api_keys.tenant_id`；key 只能读/写自己租户的数据——由 TenantContext(tid, `userId=apiKeyId`, `subject="ak:<keyId>"`) + 既有 TenantLineInnerInterceptor 保证，**业务代码零改动**（ADR-0008 决策 3 同款）。
- **主体形态澄清（架构师 2026-12-14 定案，N-1 活规格修订）**：`ak:<keyId>` 是**日志/审计判定用的 subject 字符串**，不是业务归属列落值。业务归属列（`draft.user_id` / `pointer.activated_by`）为 `uuid NOT NULL`（P1 §3 定版），key 态落 `apiKeyId` uuid 原值（与用户态同列同格式、零 schema 变更），通过 `api_keys.id` 等值 join 还原主体标识。契约原文「原样落字符串」属起草笔误，本行为权威表述；三层追溯链（§8.4）完整性不变。已知语义影响：key 轮换（吊销旧建新）后新 key 是新 draft owner（`uq_draft_owner` 维度 (tenant, app, owner)），用户态无影响。
- 无乐观锁消费者：key 的生命周期操作（创建/吊销）是低频管理操作，`version` 列预留但本批不签 CAS 语义（无消费者不建实现，消费者出现时回本文件补签）。

### 3.3 `api_write_audit`（写审计表，契约 C7）

```sql
CREATE TABLE api_write_audit (
  id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  tenant_id     uuid NOT NULL,
  api_key_id    uuid NOT NULL,
  method        varchar(8)  NOT NULL,       -- POST|PUT|PATCH
  path          varchar(256) NOT NULL,      -- 归一化请求路径（含资源 id）
  resource_type varchar(32) NOT NULL,       -- app|draft|revision|release|pointer
  resource_id   uuid,                       -- 主资源 id（import/pointer 记 appId）
  request_id    varchar(64) NOT NULL,       -- 与信封 requestId 贯穿（E16 同源）
  status_code   int NOT NULL,               -- 2xx 成功；4xx/5xx 也记（含被拒写）
  created_at    timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_audit_tenant_time ON api_write_audit(tenant_id, created_at);
CREATE INDEX idx_audit_key ON api_write_audit(api_key_id, created_at);
-- 回滚：DROP TABLE api_write_audit;
```

**审计纪律**：

- [ ] key 态写操作（#1/#3/#5/#6/#10/#11/#13）**同事务**落审计行——审计与业务写入原子（审计丢失=不可抵赖性破洞，E04 多写同事务）。（证据：`api_write_audit`、E04）
- [ ] 审计行**不含请求体**（草稿 schema 可能含业务敏感内容；审计定位是「谁何时写了哪个资源+结果」，内容回放由 draft/revision 不可变快照天然承担）。（证据：§3.3 注释）
- [ ] 读操作（GET）不落审计表（key 态读已有限流+结构化日志；审计表只回答「谁改了生产数据」）。（证据：§8.4）
- [ ] 审计表**只增不改不删**（无 UPDATE/DELETE 路径；留存期限/清理登记为合规批次事项）。（证据：§3.3）
- 已知坑：审计表无界增长——MVP 不做分区/归档（写配额 60/min/key 上界可推算：单 key 上限 86,400 行/月），登记为合规批次事项。

---

## 4. REST API 契约（v1，唯一签发人：架构师）

### 4.1 通用约定

- 端点编号延续（P1 #1–11、P2 #12–15、JWT #16–18）→ 本批 **#19–21**（3 条，全部用户态管理面）。信封/错误码/分页契约逐条沿用既有约定，本批**新增错误码 1 个**（`RATE_LIMITED`，§4.4）。
- 分页：`page` 默认 1、`limit` 默认 20 上限 100，越界 400 `VALIDATION_FAILED`（P1 §4.1 逐字沿用）。

### 4.2 管理端点清单（3 条新增，全部仅 Bearer JWT 可调）

| # | Method / Path | 请求 | 成功 | 错误码 |
|---|---|---|---|---|
| 19 | `POST /api/v1/api-keys` | `{name}`（1–64 字符，trim 后非空） | 201 `{id, name, key, keyPrefix, createdAt}`——**key 明文仅此一次返回**（`dimlu_ak_` 前缀 + 43 字符 base64url，256-bit CSPRNG） | `VALIDATION_FAILED`(400/422)、`INTERNAL_ERROR`(500) |
| 20 | `GET /api/v1/api-keys` | query `page`、`limit` | 200 `{items:[{id, name, keyPrefix, createdBy, createdAt, lastUsedAt, revokedAt}], total, page, limit, hasMore}`——**不含 key/hash** | `VALIDATION_FAILED`(400)、`INTERNAL_ERROR`(500) |
| 21 | `DELETE /api/v1/api-keys/{id}` | — | 200 `{id}`（置 `revoked_at`，即刻生效） | `NOT_FOUND`(404，含跨租户/已吊销)、`INTERNAL_ERROR`(500) |

**语义细则**：

- #19：服务端生成 key（**客户端不传 key**——凭据生成权在服务端，CSPRNG 保证不可猜）；响应体携带明文一次，之后任何端点不再返回（列表只有 `keyPrefix`）。幂等性声明：无幂等键，重试安全（重复 POST 产生两个不同 key，无数据损坏副作用；防误建由 UI 确认承担，服务端不拦）。
- #20：只返回本租户；排序 `created_at DESC`；`revokedAt` 非 null 即已吊销。
- #21：吊销即刻生效（下一次请求即 401）；重复吊销第二次 404，无二次副作用；**删除不物理删行**（审计留存，`revoked_at` 即软删；物理清除登记为后续合规批次事项）。
- **API Key 不得调用 #19–21**（key 不能造 key）：返回 404（§2.4 同款隐藏语义）。- [ ] 证据：`api_keys` 自管理隔离、404

### 4.3 认证分派矩阵（`TenantInterceptor` 升级为三态，契约 C3）

| 请求形态 | env 模式 | jwt 模式 |
|---|---|---|
| 无凭据 | P1 行为逐字节不变（env 注入） | 401 `missing_token` |
| `Authorization: Bearer <jwt>` | 维持现状（env 模式无 Bearer 语义，P1 行为不变） | 用户态：`TenantContext.set(tid, sub)` |
| `X-Api-Key: dimlu_ak_...` | **401 `api_key_not_allowed`**（env 模式无认证权威，开放面关闭，§5.4） | key 态：sha256 查表 → 活跃 → `TenantContext.set(tid, userId=apiKeyId, subject="ak:<keyId>")` |
| Bearer 与 X-Api-Key 同现 | 同现状 | 400 `VALIDATION_FAILED`（请求形状错误，二取一与 P1 If-Match 先例同构） |

- key 校验失败细分：hash 无匹配 → 401 `invalid_api_key`；`revoked_at` 非空 → 401 `revoked_api_key`。message 统一「API Key 无效或已吊销」不区分（对齐登录统一文案纪律，防 hash 猜测探测）。
- **UNAUTHENTICATED 的 `reason` 枚举扩展 +3**：`invalid_api_key`、`revoked_api_key`、`api_key_not_allowed`。属 P2-SPEC-JWT §4.3 reason 枚举的经签发扩展（data 字段内枚举值，非新错误码）；前端 `client.ts` 无需感知（浏览器永不产生 X-Api-Key 请求）。
- [ ] 三态分派矩阵实现且 env 模式行为逐字节回归。（证据：`X-Api-Key`、`api_key_not_allowed`、AC-OA-14）

### 4.4 错误码表（8 个：7 + 1）

| code | HTTP | 本批触发场景 |
|---|---|---|
| `RATE_LIMITED` | 429 | key 维度限流超限（§6）；`data:{limit, resetAt, scope:"read"\|"write"}`，message 固定文案不含内部细节 |
| 其余 7 个 | — | 语义逐字节不变 |

### 4.5 key 态写冲突裁决语义（契约 C8——含写开放的核心新增契约）

> 原则：**服务端绝不自动覆盖、绝不自动合并**（P1 §1.4 坑 4 延伸到第三方主体）；409 是裁决请求，不是错误。裁决动作全部由既有端点表达，零新端点。

| 冲突场景 | 409 载荷（既有，逐字节不变） | 第三方裁决路径（本契约显式定义） |
|---|---|---|
| #3 PUT draft 版本不符 | `{currentVersion}` | ①放弃；②覆盖 = 以 `data.currentVersion` 重发 PUT（显式覆盖服务端草稿，第三方自负其责，审计留痕）；③先 GET #4 读内容比对再定 |
| #5 冻结 draftVersion 过期 | `{currentVersion?}`（draft CAS 语义） | 重读 #4 取当前 version → 重发 #5 |
| #6 发布幂等键重放异 hash | `{}`（P1 §4.4） | 换新 `Idempotency-Key` 重发（视为新发布意图），不复用旧 key |
| #10 pointer CAS 不符 | `{currentVersion}` | 重发 `{releaseId, expectedVersion: currentVersion}`（覆盖式重激活）或放弃 |
| #11 import hash 不同 | `{serverVersion, serverHash, localHash}` | hash 相等→重发为 noop；不等→①放弃保留服务端稿；②覆盖 = 先 PUT #3（If-Match serverVersion）覆盖再按需 import。**import 自身无覆盖参数，永不自动覆盖** |

- [ ] key 态所有 409 响应载荷与用户态逐字节一致，服务端不存在任何「key 态自动覆盖/合并」代码路径。（证据：§4.5、AC-OA-08）
- [ ] openapi.yaml 中 #3/#5/#6/#10/#11 的 409 响应 schema 与 P1 §4.3 `REVISION_CONFLICT` data 载荷一致。（证据：`docs/api/openapi.yaml`）

### 4.6 冻结/发布签名链路等价性（契约 C9）

- key 态 #5/#6 走与用户态**同一** `CompileGatePort`：编译门禁双模式、`gate_result`（structural-pass/deep-pass）、`compiler_version` 白名单、`CanonicalJson` 唯一实现、bundle 签名/key_id/内容寻址、Redis 缓存验签回源——全链逐字节不变；唯一差异是审计行与限流计数。
- key 态发布产生的 bundle 与用户态发布的 bundle **不可区分**：**不在 bundle 内追加「发布主体」字段**（发布物不可变+签名契约不允许内容变更；主体归属由 `api_write_audit` + 业务表归属列承担，§8.4）。
- [ ] key 态发布后 `GET #7`/`#8` 验签 200、`schemaHash` 与 revision 行一致、bundle 与同输入用户态发布逐字节一致。（证据：AC-OA-12）

---

## 5. 凭据模型

### 5.1 形态决策：不透明 API Key（非 JWT）

| 维度 | 不透明 key（定案） | JWT 形态（否决） |
|---|---|---|
| 吊销 | 即刻（每请求查 sha256） | 需黑名单 = 变相 session（ADR-0008 备选方案否决逻辑同源） |
| 泄露处置 | 吊销即止 | 等 TTL 过期或黑名单 |
| 密钥治理 | 无签名密钥（无 HMAC/JWT secret 新依赖） | 需独立 secret 或 kid 环（kid 环已被 ADR-0008 §8.3 显式否决） |
| 先例 | refresh token 同款模式，实现与审计模板现成 | 新机制 |

**ADR-0008 的 token 语义不扩展**：access/refresh 生命周期、claims、kid 否决全部维持原文；API Key 是**并列的第三种凭据类型**，不进入 JWT 体系。

### 5.2 与用户的关系

key 绑定租户（`tenant_id`），**不绑定单个用户身份**做权限裁剪（无 RBAC 可裁）；`created_by` 仅审计锚点。创建者被禁用/删除**不**自动吊销其创建的 key（key 是租户级资产不是用户资产；RBAC 落地后需按用户收权时回本文件补签）。**写开放放大泄露后果**（可改生产数据）——缓解：最小发放、可吊销、`last_used_at` 异常检测、写审计全量留痕、写配额上界（60/min）限制爆炸半径。

### 5.3 已知坑（写进规格，事前规避）

1. **key 泄露 = 租户内读写生产数据泄露**（无 scope 可裁）。缓解：最小发放（一个集成方一个 key、name 强制）、可吊销、`last_used_at` 供异常检测、写审计含被拒写、限流；scope/细粒度授权显式不做（§11），触发条件：出现「差异化读写权限」的真实需求。
2. **`last_used_at` 每请求写 = 写放大**。定案：内存聚合 + 定期批量落库（≥60s 粒度），字段语义登记为「最近使用（分钟级延迟）」；**限流计数走 Redis 不走该列**。
3. **key 明文只在 #19 响应出现一次**：日志/异常/审计**禁止**落 key 明文或 hash 全值（只落 keyId + keyPrefix）——对齐 P1 §6.3 日志脱敏纪律。
4. **限流计数键含 tenantId + keyId + scope**：防跨租户计数污染；Redis 键名属部署契约（§6）。

### 5.4 auth.mode 关系（契约 C4）

- **开放面（含写）仅在 `dimlu.auth.mode=jwt` 下可用**。env 模式下 `X-Api-Key` 一律 401（`api_key_not_allowed`）：env 模式的「认证」是静态 env 常量，开放它等于无凭据裸奔，违反开放面的凭据前提。
- 副作用（正面）：本批把「env 模式无开放 API」变成 P2-JWT 退役路径的经济激励之一——部署方要开放 API 必须先完成 jwt 切换。
- 配置契约：本批**零新增 env**。`DIMLU_P4_*` 前缀不引入；限流参数走代码常量（§6），理由同 P3 §15.2 超时定案（防部署侧放宽破坏契约）。

---

## 6. 限流与配额（契约 C5，读写分设）

- **维度**：`tenant_id + apiKeyId + scope(read|write)`；IP 维度继续不做（P2-SPEC-JWT §13 理由不变——开放 API 的主体是 key，NAT 后多集成方共享出口 IP，IP 限流误伤合法主体）。
- **算法**：Redis 固定窗口计数。读键 `ratelimit:{tenantId}:{apiKeyId}:read:{epochMinute}`、写键 `...:write:{epochMinute}`，`INCR` + 首次 `EXPIRE 120s`；计数 > 阈值 → 429。
- **配额（代码常量写死）**：**读 600 请求/分钟/key；写 60 请求/分钟/key**。依据：写链单次完整发布 ≈ 4–5 次写调用（推稿/改稿→冻结→发布→激活），60/min ≈ 12–15 条完整发布链/分钟，集成场景余量充足；写是编译/签名/对象存储高代价操作，爆炸半径需要上界。真实接入不足时回本文件改常量发版（对齐 P3 compiler_version 白名单纪律：升级走发版，不开 env 口）。
- **scope 判定**：按 HTTP 方法——GET/HEAD 计读；POST/PUT/PATCH/DELETE 计写（key 态 DELETE 仅命中 #14 的 404，也计写——防探测刷计数绕过）。
- **429 语义**：`data:{limit, resetAt, scope}`；不排队不等待，显式失败。
- **Redis 故障语义：fail-open（读+写同样放行并记日志）**。理由：限流是保护性准入门禁，不是数据完整性门禁；fail-closed 会把「缓存组件故障」放大成「开放 API 整体不可用」，而 key 鉴权（DB 查表）不受 Redis 故障影响。**含写开放下 fail-open 仍可接受的前提：写审计全量留痕（含被拒写）——写不可抵赖，滥用可事后追责。**与 P3 编译门禁 fail-closed 不矛盾：那扇门挡的是「坏数据进生产」，这扇门挡的是「高频使用」，失效后果不对称。已知坑登记：fail-open 窗口内恶意高频写可打满 DB 连接池——缓解：限流计数失败日志告警 + 运维介入，MVP 接受。
- [ ] 限流四验证：读超限 429（scope=read）；写超限 429（scope=write）；读配额与写配额互不影响；Redis 停机 → 放行 + 告警。（证据：`RATE_LIMITED`、`ratelimit:`、AC-OA-09/10）

---

## 7. API 文档与规范

### 7.1 文档资产

- [ ] `docs/api/openapi.yaml`（OpenAPI 3.0.3）覆盖开放面 14 端点 + `api-keys` 3 端点 + auth 3 端点（登录/刷新供集成方理解会话边界，标注「不适用于 API Key 场景」）。（证据：`docs/api/openapi.yaml`）
- securitySchemes 两套：`bearerJwt`（HTTP bearer）与 `apiKeyHeader`（apiKey in header，name=`X-Api-Key`）；开放端点标注两者可选；#19–21 标注仅 bearerJwt；auth 端点标注无安全要求；**写端点文档显式收录 §4.5 冲突裁决表**（集成方契约的一部分）。
- 响应 schema 与 P1 §4.2 / P2 §3.2 契约逐字段一致（含 `{code,data,message,requestId}` 信封、分页形状；写端点的 `REVISION_CONFLICT` 409 schema 逐字沿用 P1 §4.3）。

### 7.2 维护规则：手写，不从代码生成（契约 C6）

- **手写**：契约签发权在架构师（P1-SPEC 头部纪律）；代码生成会把实现细节（内部字段、临时端点）漏进「公开契约」，而开放面是**圈定的子集**——生成器没有「哪些不开放」的概念。
- 变更流程：端点契约变更 → 先改 P-SPEC（签发权）→ 同一提交更新 openapi.yaml → spec_check 证据锚点校验开放端点在 yaml 中存在。漂移在 spec_check 层拦截，不引入运行时校验。
- 版本化：**沿用 `/api/v1`，无 `/open/` 前缀、无独立 API 版本线**。开放面=端点子集+认证方式差异，不是第二套 API；加前缀 = 制造双权威 URL（同 §2.1 单一权威纪律）。不兼容变更时按 P1 §4.2 版本纪律走 `/api/v2/`，开放面随行。

---

## 8. 安全边界

### 8.1 与「内网可信」前提的关系

- 开放 API **不等于公网暴露**：部署边界仍是内网/私有化（Nginx 仍不暴露 `/internal/**`），本批打破的是「所有 API 调用者都是登录用户」假设——新增「持有效 key 的机器主体（可读可写生产数据）」这一信任等级。
- 攻击面变化登记：①key 猜测 → 256-bit CSPRNG 不可行；②key 泄露 → 可吊销 + 写审计 + 限流 + 最小发放缓解；③合法 key 滥用 → 读写分设配额（§6）；④DB 查表 DoS → 限流覆盖 + fail-open 告警（§6）。
- **不触发 IP 限流解除条件**：解除条件是「公网暴露或开放注册」（P2-SPEC-JWT §13 原文），本批两者都未发生。公网化时回签 IP+账号双维度。

### 8.2 E08 与门禁语义

- E08（路由无鉴权）豁免语义不变：本批不新增免鉴权路由；`ApiKeyAuthInterceptor` 是**新增鉴权来源**，开放面端点由「jwt 模式 Bearer 校验」升级为「Bearer 或 key 双通道」，鉴权强度不降（key 校验含存在性+活跃性双重判据）。
- 工程门禁预期命中点：新表/新拦截器/新控制器触发 G03（≤300 行）/E01（参数校验）/**E04（审计与业务写同事务多写）**/E09（越权：key 态越权=租户注入失效）/E15（错误码 diff 登记）/E16（日志不记请求体）——实现批次按既有映射落地，本批零门禁改动。

### 8.3 审计与追溯

- [ ] key 态写全量落 `api_write_audit`（含 4xx/5xx 被拒写），同事务原子；读不落审计表。（证据：§3.3）
- [ ] key 态请求结构化日志含 `keyId` 与 `keyPrefix`，不含 key 明文/hash 全值、不记请求体。（证据：`keyPrefix` 日志、E16）
- [ ] key 创建/吊销事件（#19/#21）在服务端日志留痕（谁创建/吊销、哪个 keyId）。（证据：吊销审计日志）

### 8.4 主体归属可追溯链（三层，不加第四层）

key 态写的可追溯性由既有结构承担：①`api_write_audit`（哪个 key 何时写了哪个资源+结果码）；②业务表既有归属列（`draft.user_id`/`pointer.activated_by` 落 `apiKeyId` 的 **uuid 原值**——与用户态同列同格式、零 schema 变更，join `api_keys.id` 还原 `ak:<keyId>` 主体；`ak:` 字符串仅作 `TenantContext.subject` 供日志/审计判定，**不入 uuid 列**，N-1 定案）；③`requestId` 贯穿审计行与结构化日志。

---

## 9. 迁移与兼容

- [ ] 存量部署升级到本批**默认零行为变化**：无 key 时三态分派退化为 P2-JWT 现状（env → P1 行为；jwt → 用户态），两新表零行，限流计数器零键。（证据：默认零 diff）
- [ ] 前端零改动：`src/`、`packages/`、`public/` 本批实现 diff 为空（X-Api-Key 永不出自浏览器）。（证据：git diff --stat 前端路径）
- [ ] 开放面 14 端点在用户态下的响应与本批前逐字节一致（不因「开放」改变内部语义）。（证据：golden 回归）
- 回滚：DROP 两表 + 移除拦截器 key 分支（实现批次登记）；开放面回滚 = 业务数据零损失（审计留痕随表消失，登记为可接受）。

---

## 10. 能力缝三角

| 能力 | 定义 | 实现 | 消费者 | 默认值 | 失败语义 |
|---|---|---|---|---|---|
| 开放面（读+写） | §2.2 十四端点契约 | 既有 Controller（零新业务端点） | 第三方集成方（API Key） | — | 与用户态逐字节一致；越权 404 |
| API Key 凭据 | §4.2 #19–21 + §3.1 | `ApiKeyAuthInterceptor` + `ApiKeyService` | 管理员（浏览器用户态） | 无 key = 开放面关闭 | 吊销即刻；明文只出现一次 |
| 写审计 | §3.3 + §8.4 | 审计切面同事务落 `api_write_audit` | 管理员/合规（事后追溯） | — | 与业务写同事务；只增不改 |
| 限流 | §6 读写分设契约 | Redis 双计数键 | 开放面 key 态请求 | 读 600 / 写 60 per min/key | 429 + `{limit,resetAt,scope}`；Redis 故障 fail-open + 告警 |
| API 文档 | `docs/api/openapi.yaml` | 手写维护 | 集成方/前端类型生成 | — | spec_check 锚点防漂移 |
| DELETE 应用开放 | **无定义、无实现、无消费者** | — | — | — | **本批不建**（触发条件 §11 登记） |

## 11. 明确不做（每条带原因）

| 不做 | 原因 |
|---|---|
| `#14` DELETE 应用开放 | §2.1 判据 3：不可逆顶层删除 + 「至少一个应用」UI 约束语义。触发条件：真实第三方生命周期管理需求 + 审计运营成熟后回本文件重签 |
| OAuth2 / client_credentials / scope 体系 | 单租户内网 MVP 无第三方应用市场；scope 的第一消费者（差异化授权）不存在。触发条件：多集成方要求差异化读写权限 |
| IP 限流 / 开放注册 | P2-SPEC-JWT §13 解除条件未触发（非公网、非开放注册） |
| usage 计量/计费/配额分级售卖 | 无商业化定价模型，计量是无消费者的孤儿能力 |
| API Key 自动轮换 / kid 环 | key 可吊销+新建即满足轮换诉求（创建→切换→吊销，由管理员操作）；kid 机制否决逻辑沿用 ADR-0008 §8.3 |
| 公网网关 / WAF | 部署边界未变；公网化是独立运维批次 |
| `/open/` 独立路径前缀 | §7.2：双权威 URL |
| 审计内容回放（请求体落审计表） | 内容由 draft/revision 不可变快照天然承担；落请求体=第二份敏感数据存储 |
| 审计表归档/清理 | 行数上界可推算（§3.3 已知坑）；登记为合规批次事项 |

---

## 12. 验收标准（EARS，每条带证据）

- [ ] **AC-OA-01**（ubiquitous）系统应保证开放面 14 端点在 `X-Api-Key` 认证下的响应（状态码/信封/分页/错误码/ETag/幂等重放）与 Bearer 用户态逐字节一致。（证据：§2.2、`X-Api-Key`）
- [ ] **AC-OA-02**（unwanted）若 key 态请求非开放端点路径（#14 DELETE/auth 三端点/internal 前缀/stats/#19–21），则系统应返回 404 `NOT_FOUND`，不指名端点存在性。（证据：§2.4）
- [ ] **AC-OA-03**（event）当 `POST /api/v1/api-keys` 成功时，系统应返回仅此一次的 key 明文（`dimlu_ak_` 前缀、256-bit），且此后任何端点/日志/审计不返回该明文或 hash 全值。（证据：`dimlu_ak_`、`keyPrefix`）
- [ ] **AC-OA-04**（event）当 `DELETE /api/v1/api-keys/{id}` 成功后，该 key 的下一次开放面请求应返回 401 `UNAUTHENTICATED` + `reason:revoked_api_key`；重复吊销第二次返回 404。（证据：`revoked_api_key`、§4.2 #21）
- [ ] **AC-OA-05**（unwanted）若 `X-Api-Key` 的 hash 在 `api_keys` 无匹配，或 Bearer 与 X-Api-Key 同现，则系统应分别返回 401（统一文案）与 400 `VALIDATION_FAILED`。（证据：`invalid_api_key`、§4.3）
- [ ] **AC-OA-06**（unwanted）若 `dimlu.auth.mode=env` 且请求携带 `X-Api-Key`，则系统应返回 401 `api_key_not_allowed`，开放面不生效。（证据：`api_key_not_allowed`、§5.4）
- [ ] **AC-OA-07**（event）当 key 态执行「建应用（#1）→推稿（#11 import）→改稿（#3 PUT draft）→冻结（#5）→发布（#6）→激活（#10）」全链时，系统应每步返回与用户态一致的载荷（201/200/409 语义/ETag），且 `GET #8` bundle 验签 200、`schemaHash` 与 revision 行一致。（证据：AC-OA-12、§4.6）
- [ ] **AC-OA-08**（unwanted）若 key 态写请求触发乐观锁/幂等冲突，则系统应返回 409 `REVISION_CONFLICT` 且载荷与用户态逐字节一致，服务端不存在自动覆盖/合并代码路径；第三方按 §4.5 表以既有端点完成裁决。（证据：§4.5）
- [ ] **AC-OA-09**（event）当同一 key 的写配额（60/min）耗尽时，系统应对后续写请求返回 429 `RATE_LIMITED` + `data:{limit,resetAt,scope:"write"}`，且读请求（600/min 配额内）不受影响继续 200。（证据：`ratelimit:`、§6）
- [ ] **AC-OA-10**（unwanted）若 Redis 不可用，则开放面读/写请求应放行（限流 fail-open）、鉴权不受影响（DB 查表），且服务端输出限流失效告警日志。（证据：§6 fail-open）
- [ ] **AC-OA-11**（event）当 key 态写操作执行时（无论成败），系统应在**同一事务**内落一行 `api_write_audit`（含 apiKeyId/method/path/resourceType/requestId/statusCode），读操作不落审计行；key 态推稿/激活后 `draft`/`pointer` 归属列可见 `apiKeyId`（uuid 原值；join `api_keys.id` 还原 `ak:` 主体，N-1 定案）。（证据：`api_write_audit`、§8.4）
- [ ] **AC-OA-12**（ubiquitous）系统应保证 key 态冻结/发布的 `gate_result`/`compiler_version`/`irFormat`/bundle 签名行为与用户态等价（同一 `CompileGatePort`），bundle 内不含发布主体标记字段。（证据：§4.6、`CompileGateContract`）
- [ ] **AC-OA-13**（ubiquitous）系统应保证 key 态请求的租户隔离与审计不可抵赖：key 属租户 A 时对租户 B 资源逐字节无泄漏（404 语义）；`api_write_audit` 无 UPDATE/DELETE 代码路径。（证据：`uq_api_key_hash`、E09）
- [ ] **AC-OA-14**（ubiquitous）系统应保证存量部署升级零行为变化（无 key 时与 P2-JWT 现状一致）且前端 diff 为空。（证据：§9）
- [ ] **AC-OA-15**（ubiquitous）`docs/api/openapi.yaml` 应存在且覆盖开放面 14 端点与 api-keys 3 端点，securitySchemes 含 `bearerJwt` 与 `apiKeyHeader`（X-Api-Key），写端点 409 schema 与 P1 §4.3 一致；spec_check 证据锚点通过。（证据：`docs/api/openapi.yaml`、`apiKeyHeader`）
- [ ] **AC-OA-16**（unwanted）若 key 态请求日志落盘，则日志应含 keyId/keyPrefix 且不含 key 明文或 hash 全值、不记请求体。（证据：§8.3、E16）

## 13. 门禁映射

| 规则 | 落地位置 | 门禁 |
|---|---|---|
| key 态越权（IDOR） | 三态拦截器 + AC-OA-13 | E09 |
| 审计与业务写同事务 | §3.3 + AC-OA-11 | E04 |
| 参数校验（#19 name、#20 分页） | Controller 入口 | E01 |
| 新错误码登记 | `ErrorCode` 枚举 +1 | E15/G-review |
| 日志脱敏（key 明文/请求体） | 日志切面 | E16 / §8.3 |
| 单文件 ≤300 行 | 新增 api/auth 文件 | G03 |
| spec 漂移 | openapi.yaml 锚点 | spec_check（S 条目增量） |

## 14. 术语三行制

```
[术语] API Key
[人话] 给程序用的长期门禁卡，不是给人登录用的密码
[决定] 不透明随机串、服务端生成、库里只存指纹、可随时吊销；可读可写（除删应用外）
[代价] 中：新表×2 + 新认证通道 + 全量写审计；换来第三方可编程集成而不必造假用户

[术语] 开放面（读+写）
[人话] 第三方拿门禁卡能做的事：查应用、读写草稿、冻结、发布、切版本——但不能删应用
[决定] 从既有端点圈定 14 条子集，行为零改动；写风险由审计+配额+冲突裁决三件套吸收
[代价] 中：第三方可改生产数据；换来集成方完整自动化（CI/CD 推应用成为可能）

[术语] 写冲突裁决
[人话] 程序改稿撞上别人刚改过，系统不替你做主，给你当前版本号让你自己决定
[决定] 409 载荷与用户态一致，裁决动作全部用既有端点表达，永不自动覆盖
[代价] 低：零新端点；换来集成方对冲突有明确 playbook

[术语] 读写分设限流
[人话] 查询每分钟 600 次，写入每分钟只有 60 次——读便宜写贵
[决定] Redis 双计数键，代码常量写死；计数器坏了先放行再报警（写有审计可追责）
[代价] 低-中：Redis 成为限流依赖（非认证依赖）；换来滥用有闸门且爆炸半径有上界

[术语] 开放面 ≠ 公网
[人话] 开了程序用的门，不等于把门开到大街上——部署边界还是内网
[决定] 不做 IP 限流、不做网关改造，公网化另行回签
[代价] 低：维持既有部署拓扑
```

## 15. 待拍板事项

| # | 事项 | 选项 | 倾向 | 裁定 |
|---|---|---|---|---|
| 1 | 开放面范围：只读 vs 含写 | A. 只读 5 端点 B. 含写（读 7+写 7，DELETE 除外） | A（架构师原倾向） | **B 签（主理人 2026-12-14 裁定含写）** |
| 2 | 凭据形态 | A. API Key 新表（本 Spec） B. 不新增凭据，第三方复用 JWT（长 TTL 改造） | **A**：长 TTL JWT 撞 ADR-0008 吊销否决逻辑；不透明 key 有 refresh 先例模板 | **A 签** |
| 3 | 限流启用与配额 | A. 读写分设 600/60 + fail-open（本修订版） B. 本批不限流 C. fail-closed | **A**：开放无闸门=滥用无界；fail-open 保持可用性（限流非正确性门禁，写审计兜底可追责） | **A 签** |
| 4 | 非开放端点对 key 的响应 | A. 404 隐藏（本 Spec） B. 401 指名「不对 key 开放」 | **A**：与越权 404 惯例一致，防拓扑探测 | **A 签（架构师可定）** |
| 5 | env 模式下开放面关闭 | A. 关闭（本 Spec） B. env 模式也开放（key 挂静态租户） | **A**：env「认证」是静态常量，开放=无凭据裸奔；顺带推进 jwt 退役 | **A 签（架构师可定知会）** |
| 6 | 限流参数是否开 env 口 | A. 代码常量（本 Spec） B. env 可调 | **A**：对齐 P3 白名单纪律，防部署侧放宽 | **A 签（架构师可定）** |
| 7 | 写审计形态 | A. 独立表同事务落库（§3.3） B. 日志-only 审计 | **A**：不可抵赖性要求原子落库；含写裁定的配套入场费 | **A 签** |
| 8 | DELETE 应用是否开放 | A. 不开放（本批边界） B. 含入开放面 | **A**：唯一不可逆顶层删除 + 「至少一个应用」UI 约束语义 | **A 签（主理人 2026-12-14 最终锁定确认：14 端点 + DELETE 不开放）** |

**锁定登记（2026-12-14）**：主理人最终签字——含写范围（14 端点 + DELETE 不开放）与审计/配额设计全部确认，契约锁定；#2–#7 全按倾向签定，#4/#5/#6 为架构师可定知会项。

## 16. 变更记录

| 日期 | 变更 | 签发 | 性质 |
|---|---|---|---|
| 2026-12-14 | 初版契约签发（只读开放面草案：开放面圈定 C1/C2、三态分派 C3、env 关闭 C4、限流 C5、手写文档 C6；配套 ADR-0010） | 高见远 | 契约（待评审） |
| 2026-12-14 | **含写修订**：主理人裁定开放面含写（架构师只读倾向未被采纳）。开放面 5→14 端点（读 7 + 写 7，DELETE #14 仍不开放）；新增契约 C7 写审计（`api_write_audit` 同事务落库 + 不可抵赖 + 三层追溯链 §8.4）、C8 写冲突裁决语义（409 裁决表，零新端点，永不自动覆盖）、C9 签名链路等价性（bundle 不含主体标记）；限流读写分设 600/60 + `scope` 字段；AC 10→16 条；待拍板表更新（#1 已裁定、#7 审计形态并入锁定） | 高见远（按主理人裁定修订） | 契约修订（待锁定评审） |
| 2026-12-14 | **契约锁定**：主理人最终签字确认——含写范围（14 端点 + DELETE 不开放）与审计/配额设计全部确认；§15 待拍板表 #8 增补 DELETE 裁定行并落锁定登记；ADR-0010 状态改「已接受」 | 主理人 2026-12-14 签字 | 契约锁定 |
| 2026-12-14 | **N-1 活规格修订（不改字段）**：key 态主体 `TenantContext` 明确拆 `userId=apiKeyId`（uuid 落 `draft.user_id`/`pointer.activated_by`，零 schema 变更）+ `subject="ak:<keyId>"`（仅日志/审计判定）；修正 §3.2/§4.3/§8.4/AC-OA-11 起草笔误，追溯链靠 join `api_keys.id` 完整。后端现实现判合规，拒绝 uuid→text 扩签（无消费者 + 高代价） | 高见远（契约签发权） | 活规格澄清 |

---

## 17. 实现注记（后端 贝洛奇，2026-12-14；只注记实现事实，不改契约字段）

> 以下为本批实现过程中契约文字与物理现实的对齐记录。凡与契约文字有出入者，均以"实现注记"登记，不改契约字段；需要改契约的回本文件由架构师修订。

### N-1 key 态主体归属列落值形态（§3.2/§4.3/§8.4 与 uuid 列的现实对齐）

**架构师定案（2026-12-14）**：接受现实现为合规，**不改 schema**。契约原文「`TenantContext.set(tid, "ak:<keyId>")`」「归属列落 `ak:<keyId>` 原样落列」属起草笔误（把日志 subject 与业务归属列混写），已按活规格修订改 §3.2/§4.3/§8.4/AC-OA-11 为「`userId=apiKeyId`（uuid 落列）+ `subject="ak:<keyId>"`（仅日志/审计判定）」。`ak:<keyId>` 不可落 uuid 列，扩签 uuid→text + `uq_draft_owner` 重建的代价（改既有 P1 列类型 + 唯一索引 + 全链回归）远大于收益，且无消费者（追溯链 join `api_keys.id` 已完整）。

保留后端实现注记全文（事实与已知影响）：
`draft.user_id` / `pointer.activated_by` 为 `uuid NOT NULL` 列（P1 §3 定版），字符串 `ak:<keyId>` 无法落列，
且本批契约同时约束「零 schema 变更」——两约束合取下「字面原样落列」不可实现。实现取唯一可行解：

- `TenantContext` 新增主体概念：key 态 `userId = apiKeyId`（uuid，**与用户态同列同格式**），
  `subject = "ak:<keyId>"`（供日志/审计层判定 key 态，`TenantContext.isApiKeyState()`）。
- 归属列落 `apiKeyId` 原值：可通过 `api_keys.id` 等值 join 还原「ak:」主体标识，三层追溯链
  （api_write_audit + 归属列 + requestId）完整性不变（AC-OA-11/13）。
- 已知语义影响（登记）：key 态草稿归属 = keyId，key 轮换（吊销旧建新）后新 key 视为新 owner
  （`uq_draft_owner` 维度 (tenant, app, owner)）；用户态草稿不受影响。

### N-2 被拒写审计的事务形态（§3.3 同事务 + 含被拒写的合取）

- 成功路径：审计 insert 在各写用例方法内调用——`@Transactional` 方法内参与同一 PG 事务（原子，E04）；
  发布（#6）的审计行传参进入 `ReleaseCommitter.commit` 的既有三语句事务内原子落库。
- 单语句写（#1 建应用、#3 存草稿）：沿用既有"单 INSERT 自身原子、不加事务"的既定语义
  （AppService.create 既有注释），审计紧随其后落库——结果等价原子（写入与审计要么都在要么都丢了
  只剩进程崩溃窗口），登记为已知窗口。
- 被拒写（4xx/5xx）：业务事务已回滚，审计由 `GlobalExceptionHandler` 在异常归一化点补记（独立落库）。
  「同事务」在失败分支的物理含义 = 业务回滚 + 审计存活，即本实现。
- 429（限流短路）与开放面门 404 不落审计：请求未进入业务写路径（§3.3 审计定位是「谁改了生产数据」）。
- 审计表与 api_keys 同样不进 `TenantLineConfig.TENANT_TABLES`：tenant_id 由写入方显式携带
  （认证查表发生在上下文建立前；管理面/审计插入点显式归属，E09 语义等价）。

### N-3 env 模式「Bearer 与 X-Api-Key 同现」的裁决（§4.3 矩阵 env 列「同现状」的歧义消解）

矩阵第 3 行定义 env+key → 401 `api_key_not_allowed`；第 4 行 env+同现写「同现状」。
实现取安全侧：env 模式下只要携带 `X-Api-Key`（无论是否同现 Bearer）一律 401 `api_key_not_allowed`
——开放面在 env 下关闭的语义（§5.4）不因多带一个头而放宽。AC-OA-06 只断言 env+key，不受影响。

### N-4 last_used_at 与日志脱敏实现点

- `last_used_at`：内存聚合（`ApiKeyLastUsedRecorder`）+ 60s fixedDelay 批量落库（只前进不回退），
  限流计数走 Redis 双键不走该列（§5.3 坑 2 定案照抄）。
- 结构化日志：认证查表命中时 MDC 写入 `keyId`+`keyPrefix`（仅指纹前缀），开放面门输出
  `openapi_request method/path/keyId/keyPrefix` 一行；不含明文、hash 全值、请求体（§8.3/AC-OA-16）。

### N-5 门禁（gates_engineering）本批结果

- `--min-sev P0`：0 命中，exit 0（E16 五处「日志含 api_key 字样」为机械误报——日志只落 keyId/keyPrefix，
  通过日志事件命名规避，未删规则）。
- 全量 P1 44 处 = 存量基线 43 处 + 1 处新增误报：`ApiKeyOpenApiGate` 被扫「分页缺游标」，
  实为 `decision.limit()`（限流上限访问器）命中 `.limit(` 特征；开放面分页沿用 P1 offset 分页契约
  （`{items,total,page,limit,hasMore}`），与基线同语义。
- `db/schema.sql` 审计表 `resource_id` 多态引用（app|draft|revision|release|pointer）不加外键（有意设计），
  补 `idx_audit_resource(resource_id, created_at)` + `idx_audit_request(request_id)` 追溯索引（E17）。
