# P2 Spec（批次 2）：JWT 认证与多租户路由（规格即契约）

- 日期：2026-12-13
- 状态：待主理人评审；评审通过后本文件的契约部分不可单方修改
- 作者：首席架构师 高见远
- 前置决策：`docs/specs/P1-SPEC.md` §1.3（env 注入模型，承诺「上线多租户前补 JWT」）、`docs/specs/P2-SPEC.md`（批次 1 锁定版，§13 变更记录）、`docs/decisions/ADR-0005-signing-key-lifecycle.md`（签名密钥 kid 生命周期）、`docs/decisions/ADR-0006-app-directory-reuse-app-table.md`
- 契约归属：**本批新增端点（`/api/v1/auth/**`）、新增错误码（`UNAUTHENTICATED`）、token 生命周期与传输语义、`auth.mode` 认证模式开关由本文件签发**。后端可追加「实现注记」小节，不得改契约字段；要改先回本文件，由主理人同步前端
- 配套决策：`docs/decisions/ADR-0008-jwt-authentication.md`
- 主理人确认（2026-12-13）：§16 六项拍板全部按倾向签定，契约锁定；「不做清单」（§13：注册端点/RBAC/密码找回/IP 限流/access 黑名单/JWT kid 环/MFA 全部显式不做）已一并确认
- 范围边界：本批做**认证契约与数据模型**——登录/刷新/登出三端点 + `users`/`refresh_tokens` 两表 + 认证模式开关 + env 注入退役路径。**不做**：注册端点、角色权限（RBAC）、密码找回、用户管理 UI（§13）
- 工作树纪律：本 Spec 交付只新增 docs；不改源码、门禁、测试；实现另行开工

---

## 0. 证据约定与版本锚定

### 0.1 证据约定

沿用 P1-SPEC §0.1 / P2-SPEC §0.1：每条「必做」写成 `- [ ] ...（证据：<可在代码/SQL 中搜索的标识>）`。搜不到 = 证据不足，必须核实。

### 0.2 本批新增版本锚定

| 组件 | 变更 / 约束 | 来源 |
|---|---|---|
| JWT 库 | **nimbus-jose-jwt**（仅 HS256 签发/验证所需的最小 API 面）；具体 GA 版本开工首日写死进 `pom.xml` 并回写本表，禁止 `latest` | 本文件 §8 |
| 密码哈希 | **spring-security-crypto**（仅 `BCryptPasswordEncoder`，不引入 Spring Security 全家桶过滤器链）；版本随 Spring Boot BOM 写死 | 本文件 §2 决策 1 |
| PostgreSQL 16.x | 新增 `users`、`refresh_tokens` 两表（手动 DDL 登记，§3.4；P1「无迁移工具」拍板仍有效） | 本文件 §3 |
| 前端 | 无新依赖；`client.ts` 增加 Authorization 头注入与 401 处理 | `src/api/client.ts` |

---

## 1. 现状盘点（只读，来自实际代码）

| 现状事实 | 契约含义 |
|---|---|
| `TenantContext`（ThreadLocal，tenantId/userId/requestId）+ `TenantInterceptor`（从 `DimluProperties` env 注入，忽略请求头 X-Tenant-Id/X-User-Id） | 认证上下文的唯一汇聚点已存在，本批**只换注入来源、不改 `TenantContext` 签名** |
| `WebConfig:21` 拦截 `/api/**` + `/internal/**` | 拦截路径已全覆盖，无需改注册 |
| `TenantLineConfig.TENANT_TABLES` 固定 6 张表（app/draft/revision/release/deployment_pointer/idempotency_key），业务代码零手写 tenant_id | SQL 层隔离与本批正交，**零改动**；新表是否入集合见 §3.5 已知坑 |
| `DimluProperties.tenantId/userId` 为 `@NotNull`（缺失启动失败，AC-17） | env 模式的 fail-fast 保留；jwt 模式的配置矩阵见 §7.3 |
| `db/schema.sql` 6 张表，无 users 表；P1 user_id 是 env 常量 UUID | 用户实体是**全新数据模型决策**（§3） |
| `src/api/client.ts`：无认证头、错误码枚举 5 个、超时 8000ms | 前端改动面 = 枚举 +1（UNAUTHENTICATED）+ 头注入 + 401 处理（§6） |
| E08 豁免注释 7 处（App/Draft/Revision/Release/Pointer/StorageProbe/BundleCacheStats），措辞均为「P1 §1.3 无 token 认证」 | 认证到位后豁免语义需升级（§9） |
| `/api/v1/bundle-cache/stats` 仅 QA harness 消费（`outputs/qa-redis-hit-107b/qa107b_harness.py:177`），前端无消费者 | 归属调整候选（§7.4、§16 待拍板 5） |
| `draft.UNIQUE(tenant_id, app_id, user_id)`；存量 draft.user_id = env UUID | **存量数据归属连续性**：jwt 模式的种子用户必须复用同一 UUID（§10.2） |

---

## 2. 设计决策一览（8 问，每问选项 + 倾向 + 理由）

| # | 问题 | 选项 | 倾向与理由 |
|---|---|---|---|
| D1 | 登录方式与用户模型 | A. 用户名+密码（用户表 + 无注册端点） B. OIDC/LDAP C. 邀请注册制 | **A**。P1 内网起步、单 JAR 无外部 IdP 依赖（ADR-0003 约束）；OIDC 在多租户规模化时再引入，届时登录端点可整体替换，数据模型不动。用户表见 §3.1；**不提供注册端点**，初始用户走种子脚本（§3.4） |
| D2 | 密码哈希 | A. bcrypt cost 12（spring-security-crypto） B. Argon2id（需 BouncyCastle） | **A**。bcrypt 满足安全基线（cost ≥ 10）、零额外依赖、Java 生态最成熟；Argon2id 抗 GPU 优势对内网小用户量不构成必要性，且引入 BouncyCastle 违背最小依赖纪律。必须登记的已知坑：bcrypt 72 字节截断 → 密码长度上限 72（入口校验，§4.2）。参数锁定：cost=12（≥10 基线 + 余量），salt 由 BCryptPasswordEncoder 自动 16B 生成 |
| D3 | token 形态 | A. access JWT（15min）+ refresh 不透明 token（7d，DB 吊销） B. 单长 JWT（如 8h） C. 服务端 session（Redis） | **A**。单长 JWT 无状态 → 登出无法真正失效（安全基线「登出必须让 token 失效」直接违反）；服务端 session 引入 Redis 强依赖且把每次请求变成一次查询。双 token：access 无状态快验证（15 分钟窗口是可接受的最大残留），refresh 可吊销可轮换（§5） |
| D4 | token 传输与前端存储 | A. access 走 `Authorization: Bearer`（内存），refresh 走 HttpOnly Cookie B. 双 Cookie C. 双 token 都进 localStorage | **A**。写操作走 Bearer 头天然免疫 CSRF（跨站表单注入不了自定义头）；refresh 放 HttpOnly + SameSite=Strict Cookie，XSS 拿不到长效凭证；localStorage 存 token 被 XSS 一锅端，违反安全基线。权衡：内存 access 刷新页面即失 → 靠 refresh 静默恢复会话（§6.3），代价是每次刷新多一次 refresh 往返 |
| D5 | 多租户路由改造点 | A. 只改 `TenantInterceptor` 注入来源（JWT 解析），`TenantContext`/`TenantLineConfig`/`WebConfig` 零改动 B. 引入 Spring Security 过滤器链重写 | **A**。`TenantContext.set(tenantId, userId, requestId)` 签名不变 → 下游（TenantLineInnerInterceptor、所有 Repository、draft.user_id 写入路径）全部零改动，爆炸半径最小。Spring Security 过滤器链对单 JAR 内网产品是重型改造，且与既有拦截器双轨并存制造两个安全边界 |
| D6 | JWT 算法与密钥 | A. HS256 + 独立 `DIMLU_P2_JWT_SECRET`（≥32B CSPRNG） B. RS256 C. 复用 bundle HMAC 密钥 | **A**。签发与验证在同一 JVM（单 JAR），非对称签名解决的是「验证方不持有签发私钥」的问题——这里不存在；HS256 验证快、实现面小。**独立密钥、不与 `DIMLU_P1_SIGNING_SECRET` 共用**：泄露域隔离（泄露 JWT 密钥 ≠ 可伪造 bundle 签名），轮换节奏解耦（§8） |
| D7 | env 注入退役路径 | A. `auth.mode` 双模式开关（默认 env），P3 移除 env 模式 B. 直接切换，存量部署同步改配置 | **A**。存量单租户部署升级到本批**零动作**（默认 env 行为逐字节不变）；切 jwt 是显式操作（种子用户 + 开关），出问题可切回。直接切换把「发版」和「运维改造」绑死在同一窗口，违背 Expand→Migrate→Contract 纪律（§7） |
| D8 | 防爆破 | A. 账号维度锁定（5 次失败锁 15min，DB 字段）+ IP 维度限流不做（登记解除条件） B. IP 限流也做（需限流组件） C. 都不做 | **A**。内网起步攻击面主要是「拿到了用户名列表的内部人员尝试弱密码」，账号锁定直接命中该威胁且零新依赖（users 表两个列）；IP 限流在内网 NAT 场景还会误伤同出口多用户。解除条件显式登记（§13）：公网暴露或开放注册时，IP+账号双维度限流必须回本文件补签 |

---

## 3. 数据模型

### 3.1 `users` — 用户实体（新表）

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `id` | `uuid` | PK, default `gen_random_uuid()` | |
| `tenant_id` | `uuid` | NOT NULL | 归属；登录成功后写入 token `tid` claim |
| `username` | `text` | NOT NULL, `^[a-z0-9][a-z0-9_.-]{0,31}$` | **全局唯一**（唯一索引不含 tenant_id，§3.3） |
| `password_hash` | `text` | NOT NULL, `$2[aby]$12$...` 格式 | bcrypt cost 12；永不记日志 |
| `status` | `text` | NOT NULL DEFAULT `'active'` | `active`/`disabled`；disabled 拒绝登录与刷新 |
| `failed_attempts` | `int` | NOT NULL DEFAULT 0 | 连续失败计数，成功登录归零 |
| `locked_until` | `timestamptz` | NULL | ≥5 次连续失败 → now()+15min |
| `created_at` / `updated_at` / `deleted_at` | `timestamptz` | 通用约定（P1 §3.1） | 软删除沿用 |

- `UNIQUE (username) WHERE deleted_at IS NULL` —— **全局唯一，不含 tenant_id**
- `INDEX idx_users_tenant (tenant_id)`

### 3.2 `refresh_tokens` — 刷新凭证（新表，支撑表）

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `id` | `uuid` | PK | |
| `user_id` | `uuid` | NOT NULL, FK → `users(id)` | |
| `token_hash` | `char(64)` | NOT NULL, UNIQUE | `sha256(刷新 token 原文)`；**原文永不落库** |
| `expires_at` | `timestamptz` | NOT NULL | 签发时 now()+7d |
| `rotated_at` | `timestamptz` | NULL | 非 NULL = 已轮换吊销；再用触发重用检测（§5.4） |
| `revoked_at` | `timestamptz` | NULL | 登出 / 重用检测吊销 |
| `created_at` | `timestamptz` | NOT NULL DEFAULT now() | |

- `UNIQUE (token_hash)`
- `INDEX idx_refresh_user (user_id, expires_at)`
- `INDEX idx_refresh_expiry (expires_at)` —— 过期行由 GC 脚本清理（沿 `gc-orphan-bundles.sh` 模式，脚本进 `scripts/`）

### 3.3 归属决策：username 全局唯一（不含 tenant_id）

登录请求只有 `{username, password}`，服务端在**认证成功之前**不知道租户——若 username 按租户唯一，登录请求就必须携带租户标识，等于把租户路由推回客户端（违反 P1 §1.3「禁止请求传入」的精神）。全局唯一让服务端从用户行直接解析 tenant_id。代价：跨租户不能重名（内部产品用户量小，可接受）；未来多租户规模化时若需重名，升级路径是登录加租户段或域名解析，届时回本文件改契约，用户表结构不变。

### 3.4 DDL 登记（Expand，手动 DDL + 登记，P1 §8.3 模式）

```sql
-- P2-B2 JWT Expand（2026-12-13，本文件签发）：
-- 备份 → 下列 DDL → 校验：
CREATE TABLE IF NOT EXISTS users (...§3.1 全部列与约束...);
CREATE UNIQUE INDEX IF NOT EXISTS uq_users_username ON users (username) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_users_tenant ON users (tenant_id);
CREATE TABLE IF NOT EXISTS refresh_tokens (...§3.2 全部列与约束...);
CREATE UNIQUE INDEX IF NOT EXISTS uq_refresh_token_hash ON refresh_tokens (token_hash);
CREATE INDEX IF NOT EXISTS idx_refresh_user ON refresh_tokens (user_id, expires_at);
CREATE INDEX IF NOT EXISTS idx_refresh_expiry ON refresh_tokens (expires_at);
-- 校验：既有 6 表行数不变；\dt 多出 users/refresh_tokens。
-- 回滚（仅本地/测试）：DROP TABLE refresh_tokens; DROP TABLE users;
-- 同步：db/schema.sql 建表顺序追加 users → refresh_tokens（无 FK 依赖，置于最前或按现文件尾部追加均可，幂等不变）
```

- [ ] `db/schema.sql` 含 `users`、`refresh_tokens` 建表语句且幂等。（证据：`users`、`refresh_tokens`、`IF NOT EXISTS`）

### 3.5 已知坑（写进规格，事前规避）

1. **users / refresh_tokens 不进 `TenantLineConfig.TENANT_TABLES`**：登录与刷新发生在租户上下文建立**之前**，`TenantContext.tenantId()` 此时会抛异常；若把这两张表加入隔离集合，登录路径立刻全挂。users 行自带 tenant_id，跨租户访问用户数据的风险由「无任何按 tenant_id 查 users 的业务端点」消解（本批不存在用户管理端点，§13）。（证据：`TENANT_TABLES` 不含 users）
2. **bcrypt 72 字节截断**：超长密码静默截断后，超过 72 字节的部分不参与校验。入口校验密码长度 ≤72，超限 400 `VALIDATION_FAILED`。（证据：`password` 长度校验）
3. **refresh token 原文永不落库**：DB 只存 sha256；日志、响应体、错误信息一律不出现在原文。（证据：`token_hash`）
4. **种子用户 UUID 必须等于存量 env 值**：存量 `draft.user_id` / `deployment_pointer.activated_by` 都是 `DIMLU_P1_USER_ID` 的 UUID；种子用户若生成新 UUID，jwt 模式下这些历史行的归属用户将「不存在」。（证据：§10.2）

### 3.6 初始用户（无注册端点）

- [ ] 系统不提供任何用户注册/自建端点。（证据：无 `POST /api/v1/users`）
- [ ] 初始用户由部署者执行一次性种子脚本创建：`db/seed-users.sql` 模板（`INSERT ... ON CONFLICT DO NOTHING` 幂等，可重复执行）+ hash 生成命令文档化（如 `htpasswd -bnBC 12 "" <username>`，实现可选等价工具）。种子脚本中用户 `id` 显式取存量 `DIMLU_P1_USER_ID` 值（§3.5 坑 4）。**明文密码不入 git、不入日志**；种子脚本提交的是 hash。（证据：`db/seed-users.sql`、`ON CONFLICT`）

---

## 4. REST API 契约（v1，唯一签发人：架构师）

### 4.1 通用约定（继承 P1 §4.1 + 本批扩展）

- 统一响应 `{code,data,message,requestId}` 不变。
- **新增错误码 1 个**（P2 批次 1「错误码零新增」的约定只约束该批；本批显式签发新增）：

| code | HTTP | 语义 | 必带 `data` |
|---|---|---|---|
| `UNAUTHENTICATED` | 401 | 未认证：缺 token / 签名伪造或篡改 / 过期 / 会话已吊销；也用于登录失败（统一文案） | `{reason: missing_token\|invalid_token\|expired_token\|revoked_session\|bad_credentials}` |

- 401 响应带 `WWW-Authenticate: Bearer` 头（RFC 6750）。
- **登录失败统一文案**：`message` 恒为「账号或密码错误」，不区分用户不存在/密码错误/账号锁定（防枚举；锁定状态不外泄，服务端日志可查但不含密码）。
- 端点编号延续 P2-SPEC §3.2（16–18）。

### 4.2 端点清单（3 条新增）

| # | Method / Path | 请求 | 成功 | 错误码 |
|---|---|---|---|---|
| 16 | `POST /api/v1/auth/login` | `{username, password}`（username ≤32 匹配 §3.1 pattern；password 1–72 字符） | 200 `{accessToken, tokenType:"Bearer", expiresIn:900, user:{id, username, tenantId}}` + `Set-Cookie: dimlu_refresh=<opaque>; HttpOnly; Secure; SameSite=Strict; Path=/api/v1/auth; Max-Age=604800` | `VALIDATION_FAILED`(400)、`UNAUTHENTICATED`(401)、`INTERNAL_ERROR`(500) |
| 17 | `POST /api/v1/auth/refresh` | Cookie `dimlu_refresh`（无请求体） | 200 `{accessToken, tokenType:"Bearer", expiresIn:900}` + 新 `Set-Cookie`（轮换，旧 token 即刻吊销） | `UNAUTHENTICATED`(401：缺/无效/过期/已吊销 cookie；重用检测触发) |
| 18 | `POST /api/v1/auth/logout` | Cookie `dimlu_refresh`（可带 Bearer，非必需） | 200 `{}` + 过期化 `Set-Cookie`（`Max-Age=0`） | 200 幂等：无 cookie 也返回 200 并过期化 cookie |

**语义细则**：

- #16：成功同时完成「重置 failed_attempts」「签发 access + refresh」。`accessToken` 含 §5.1 claims。`user.tenantId` 供前端展示，前端不得用它做任何授权判断（授权只认 token claim + 服务端过滤）。
- #17：轮换 = 写新行 + 旧行置 `rotated_at`。**重用检测**：请求携带的 token_hash 命中一行且 `rotated_at IS NOT NULL OR revoked_at IS NOT NULL` → 吊销该用户**全部**未过期 refresh token（`UPDATE ... SET revoked_at=now() WHERE user_id=? AND revoked_at IS NULL AND rotated_at IS NULL AND expires_at>now()`，同一事务）→ 401 `revoked_session`。这把「refresh token 泄露 + 攻守双方竞速」收敛为「诚实客户端先到，攻击者后续所有刷新全灭」。
- #18：吊销 cookie 对应的 refresh 行（`revoked_at`）+ 过期化 cookie。access token 无状态，登出后最长残留 15 分钟（§5.5，显式登记不处理）。

### 4.3 受保护路径矩阵

| 路径 | mode=env | mode=jwt |
|---|---|---|
| `POST /api/v1/auth/login` / `refresh` / `logout` | 免认证（env 模式下前端不触发登录，端点可用但无消费者） | 免认证（登录前无凭证） |
| 其余 `/api/**`（P1 #1–11、P2 #12–15、bundle-cache/stats） | 与 P1 逐字节一致（env 注入，无 token 校验） | 必须有效 Bearer；缺失/无效 → 401 `UNAUTHENTICATED` |
| `/internal/**` | 与 P1 一致 | **不要求认证**（仅容器网络可达，Nginx 不暴露，P1 §4.2 前提不变）；requestId 照常注入 |

---

## 5. token 形态与生命周期

### 5.1 access token（JWT，无状态）

```json
// header
{"alg": "HS256", "typ": "JWT"}          // 无 kid（§8.3）
// payload
{
  "sub": "<users.id uuid>",
  "tid": "<users.tenant_id uuid>",
  "iss": "dimlu",
  "aud": "dimlu-api",
  "iat": 1730000000,
  "exp": 1730000900
}
```

- TTL **900s（15 分钟）**，不滑动。验证顺序固定：签名 → `exp` → `iss` → `aud` → `sub`/`tid` 形状（UUID）→ 全过才写 `TenantContext`；任一步失败 401 对应 reason，**不重试、不降级放行**。
- **服务端在验证时只信任 JWT 内的 `tid`/`sub`**，不从请求任何位置读取租户标识（P1 §1.3 纪律延续）。
- access token 有效期内用户被 disabled / 密码被改：**不主动失效**（无状态）；最迟 15 分钟后 refresh 阶段拦截（refresh 时校验 `users.status='active'`）。内网起步接受此窗口，登记不处理。

### 5.2 refresh token（不透明随机，DB 吊销）

- 原文 = 256-bit CSPRNG 随机数的 base64url（≥32 字节熵）；DB 只存 `sha256` 原文哈希。
- 不用 JWT：吊销、轮换、重用检测都天然是 DB 行操作，签名对一次性凭证没有增益。
- TTL 7 天（`expires_at = now() + 604800s`），每次轮换重新计时；无滑动续期、无使用上限（轮换即吊销旧值，上限无意义）。

### 5.3 登出语义（无状态 JWT 的吊销难题的答案）

| 凭证 | 登出后状态 | 机制 |
|---|---|---|
| refresh | **立即失效** | `refresh_tokens.revoked_at` |
| access | 最长残留 15 分钟 | 无状态，显式接受（§5.1）；引入 access 黑名单表/缓存 = 每请求一次查库，D3 已否决 |

### 5.4 重用检测（refresh 泄露的兜底）

见 §4.2 #17 细则。诚实客户端在轮换后永远持新 token；旧 token 再次出现 = 泄露信号，全家吊销，用户重新登录。

### 5.5 显式登记的残留风险

| 风险 | 窗口 | 处置 |
|---|---|---|
| access token 登出后残留 | ≤15min | 接受；内网起步 |
| disabled 用户已签发 access 仍可用 | ≤15min | 接受；refresh 阶段拦截 |
| JWT 密钥泄露 | 全部会话可伪造 | 轮换密钥 = 全员重登（§8.3） |

---

## 6. 传输与前端边界

### 6.1 传输

- access：`Authorization: Bearer <jwt>`，仅内存（React 模块级变量，**不进 localStorage / sessionStorage**——XSS 可读持久存储，读不到模块内存）。
- refresh：HttpOnly + Secure + SameSite=Strict + `Path=/api/v1/auth` Cookie。JS 不可读；Path 限定后普通业务请求不携带。
- **CSRF 论证**：写操作全走 Bearer 头（跨站表单注入不了自定义头，天然免疫）；仅有的 cookie 端点 #17/#18 要求 JSON 请求处理且 cookie SameSite=Strict，跨站表单（只能发 urlencoded/multipart/text-plain）既带不了自定义头也无法在 Strict 下跨站携带 cookie。

### 6.2 `client.ts` 改动面（契约级）

- [ ] `API_ERROR_CODES` 增加 `'UNAUTHENTICATED'`。（证据：`UNAUTHENTICATED`）
- [ ] 请求层注入 `Authorization` 头（token 存在时）；token 不存在时不注入（env 模式零影响）。（证据：`Authorization`）
- [ ] 收到 401 且 reason ∈ {invalid_token, expired_token, missing_token} 时：单飞（single-flight）触发一次 `POST /auth/refresh`，成功后重放原请求**至多一次**；刷新 401 → 清 token 跳 `/login`。`revoked_session` 不重试直接跳登录。（证据：单飞刷新、`/login`）
- [ ] 刷新并发去重：并发多个 401 只发一次 refresh，其余等待复用结果。（证据：single-flight）

### 6.3 401 后的 UX（路由契约）

- 登录页路由 `/login`（routing-plan 既有占位转正）；登录成功回跳 `localStorage` 记忆的 `dimlu.auth.return-to`（写入时机 = 跳登录前），无记忆值回首页。
- 登录页只依赖 `POST /auth/login`；env 模式下后端永不返回 401 → 登录页永不触发 → **存量部署前端行为不变**。

---

## 7. 多租户路由与 env 注入退役

### 7.1 改造面（一句话：只换注入来源）

`TenantInterceptor` 升级为按 `dimlu.auth.mode` 分派的认证拦截器（`env` → P1 现行为逐字节不变；`jwt` → 解析 Bearer → 校验 → `TenantContext.set(tid, sub, requestId)`）。`TenantContext` 签名、`TenantLineConfig`、`WebConfig` 注册路径、全部 Repository/Service **零改动**。

- [ ] jwt 模式下 token 的 `tid` 是 TenantContext 租户的唯一来源；请求体/query/header 中任何租户字段被忽略。（证据：`tid`、`TenantContext.set`）
- [ ] A 租户有效 token 访问 B 租户资源 → 404 `NOT_FOUND`（TenantLineInnerInterceptor 注入不变，越权语义沿 P1 §4.3）。（证据：AC-JWT-10）

### 7.2 env 注入退役路径（Expand → Migrate → Contract）

| 阶段 | 时点 | 动作 |
|---|---|---|
| Expand | 本批 | `auth.mode` 双模式，默认 `env`；存量部署升级零动作，行为逐字节不变 |
| Migrate | 部署方按需执行 | 种子用户（§3.6，UUID 对齐存量）→ 设 `auth.mode=jwt` → 重启 → 全链路回归 |
| Contract | **P3，单独发布** | 移除 `env` 模式与 `DIMLU_P1_TENANT_ID`/`DIMLU_P1_USER_ID` 配置项；env 模式自本批起启动时输出弃用告警日志 |

- [ ] env 模式启动时输出弃用告警（指名 `dimlu.auth.mode=env` 与 P3 退役计划）。（证据：弃用告警日志）

### 7.3 配置契约与 fail-fast（env 名属于部署契约）

| 变量 | mode=env | mode=jwt | 失败语义 |
|---|---|---|---|
| `dimlu.auth.mode` | 默认 `env` | 显式 `jwt` | 取值 ∉ {env, jwt} → 启动失败指名字段 |
| `DIMLU_P1_TENANT_ID` / `DIMLU_P1_USER_ID` | 必填（P1 AC-17 不变） | **禁止设置**（防双权威：env 注入与 token 双来源 = 可被攻击者降级利用的歧义态） | jwt 模式下二者存在 → 启动失败指名 |
| `DIMLU_P2_JWT_SECRET` | 忽略 | 必填，≥32 字节 CSPRNG（`openssl rand -hex 32`） | 缺失 / 熵不足 → 启动失败指名，不回显值，不生成默认值 |

- [ ] jwt 模式下同时设置 tenant/user env 时启动失败。（证据：AC-JWT-19）

### 7.4 `/internal/**` 与 bundle-cache/stats 归属

- `/internal/**`：维持「免认证 + 仅容器网络」不变（P1 §4.2 I1/I2 前提未变：Nginx 不暴露 `/internal/**`）。认证对内网运维端点的增益为零、成本是 health 探针也要带 token，不做。
- `/api/v1/bundle-cache/stats`：**倾向保留现路径、纳入 jwt 认证**（无前端消费者，仅 QA harness 消费 → harness 改为带 token；迁 `/internal` 是纯地址搬迁无安全增益）。待拍板项 §16-5。

### 7.5 启动探针的租户来源（jwt 模式；P0-P2JWT-1 定案，2026-12-13 架构师签发）

ADR-0005 决策 4 的 key_id 覆盖检查（启动 Runner）依赖租户上下文执行 release 查询：env 模式沿用 env 注入值，行为不变。jwt 模式下 `DIMLU_P1_TENANT_ID`/`USER_ID` 禁止设置（§7.3 防双权威），探针租户来源定案为**从 `users` 表解析、按租户迭代**：

- **迭代范围**：`SELECT DISTINCT tenant_id FROM users WHERE deleted_at IS NULL AND status='active'`（users 不在 `TENANT_TABLES`，§3.5 坑 1，无租户上下文可直查——与登录模型「服务端从用户行解析租户」同源）。对每个 tenant 建临时 `TenantContext.set(tenant, <该租户任一 active 用户 id>, requestId)` 执行覆盖检查；Runner 没有 `afterCompletion` 兜底，**临时上下文必须在 finally 中 `TenantContext.clear()`**，异常路径不得残留 ThreadLocal。
- **空表 fail-fast**：jwt 模式下 users 无 active 行 → 启动失败并指名（无种子用户 = 无人可登录的坏部署，覆盖检查也无从定界；与 §3.6 种子脚本互为前置）。
- **多租户语义**：逐租户独立覆盖检查，任一 (tenant, kid) 缺失即启动失败并列出该对——未来多租户下比 env 单租户检查更完整。
- **候选「jwt 模式跳过覆盖检查」否决**：key_id 覆盖保证是 ADR-0005 决策 4 的核心安全语义（历史 bundle 不 422 由构造保证），不因认证模式切换丢失。

- [ ] jwt 模式下启动探针按 §7.5 逐租户执行覆盖检查，临时上下文 finally 清理。（证据：`SigningKeyCoverageProbe`、§7.5）
- [ ] jwt 模式 users 无 active 行时启动失败指名。（证据：AC-JWT-24）

---

## 8. 密钥治理（与 ADR-0005 的关系）

### 8.1 与 bundle HMAC 密钥的关系：独立、不共用

| 项 | bundle 签名（ADR-0005） | JWT 签名（本批） |
|---|---|---|
| 密钥 | `DIMLU_P1_SIGNING_SECRET`（+ accepted 映射） | `DIMLU_P2_JWT_SECRET`（独立） |
| 算法 | HMAC-SHA256 over canonical payload | HS256 over JWT |
| kid 机制 | 有（信封元数据，引用计数退役） | **无**（§8.3） |
| 轮换语义 | 无损轮换（accepted 并存） | 轮换 = 全员重登 |

不共用的理由：**泄露域隔离**（拿到 JWT 密钥可冒充任意用户登录，拿到 bundle 密钥可伪造发布物——两把锁必须独立被打开）；**轮换解耦**（bundle 密钥轮换受「引用计数为 0」约束、流程重，JWT 密钥轮换是轻操作，共用会把重流程传染给轻操作）。

### 8.2 密钥强度与治理（对齐 ADR-0005 决策 3）

≥32 字节 CSPRNG；只从环境变量注入；禁止字面默认值、入仓、入日志、入前端；启动校验缺失/熵不足即失败且不回显值。密钥泄露处置：立即轮换 `DIMLU_P2_JWT_SECRET`（全员重登即完成失效，无需迁移历史数据）→ 评估暴露时长 → 审计。**比 bundle 密钥泄露的处置轻一个量级，这正是独立密钥的红利。**

### 8.3 不引入 JWT kid 环（显式否决）

ADR-0005 的 kid + accepted 机制服务于「历史 bundle 不可变、必须永远可验签」的约束——历史 release 是不可变资产。JWT 相反：**所有 token 都短命（≤7 天）**，轮换密钥的代价只是全员重新登录，不存在「历史 token 必须可验」的资产。为此复制一套 kid 台账、accepted 映射与启动覆盖检查，是给无消费者的能力建实现（孤儿能力纪律）。触发条件：未来出现「第三方服务需验证 dimlu 签发的 token」→ 届时切 RS256 并新建 ADR。

---

## 9. 与既有安全面的关系（E08 豁免语义升级）

- [ ] 认证到位后，`/api/**` 下 6 个业务 Controller（App/Draft/Revision/Release/Pointer/BundleCacheStats）的 E08 豁免注释改写为：「认证由认证拦截器承担（mode=jwt 下 Bearer 强制）；mode=env 沿用 P1 §1.3 显式风险」——豁免**对象**从「无认证」收窄为「env 模式的显式风险」。（证据：E08 注释改写）
- [ ] `StorageProbeController`（`/internal/**`）豁免保持原语义：仅容器网络可达。（证据：StorageProbeController 注释）
- [ ] E29「无 login 端点」豁免失效：登录端点上线后，登录路径的 rate limiter 类门禁按 AC-JWT-04 的账号锁定机制替代，豁免注释同步改写。（证据：E29 注释改写、`failed_attempts`）

---

## 10. 迁移与兼容

### 10.1 存量部署升级（mode=env 默认）

升级到本批 = 部署新 JAR + 执行 §3.4 DDL。行为逐字节不变：无 token 请求照常通过，`DIMLU_P1_TENANT_ID`/`USER_ID` 必填校验不变，前端零改动。唯一新增：启动弃用告警日志。

### 10.2 切换 jwt 模式的操作清单（部署方执行，一次性）

1. 确定用户名与初始密码，本地生成 bcrypt hash（§3.6 命令）。
2. 执行 `db/seed-users.sql`（幂等），其中用户 `id` **显式取存量 `DIMLU_P1_USER_ID` 的 UUID 值** → 存量 `draft.user_id` / `activated_by` 归属连续，历史数据零迁移。
3. 设置 `DIMLU_P2_JWT_SECRET`（`openssl rand -hex 32`）。
4. 移除 `DIMLU_P1_TENANT_ID` / `DIMLU_P1_USER_ID`（jwt 模式下存在即启动失败，§7.3）。
5. 设 `dimlu.auth.mode=jwt`，重启。
6. 回归：无 token 请求全部 401；登录 → 全链路（建 app → 草稿 → 发布 → workbench）通过。

- [ ] 切换后存量草稿的 `user_id` 归属不变（种子用户 UUID 对齐）。（证据：`draft.user_id`、`DIMLU_P1_USER_ID`）

### 10.3 存量数据

零迁移。两表是纯新增（Expand）；draft/revision/release 等既有行一字节不动。

---

## 11. 能力缝三角（填不满即架构没落地）

| 能力 | 定义 | 实现 | 消费者 | 默认值 | 失败语义 |
|---|---|---|---|---|---|
| 认证上下文解析 | `TenantContext.set(tenant, user, requestId)`（签名不变） | `TenantInterceptor` 双模式分派 | TenantLineInnerInterceptor / 全部 Repository | mode=env | jwt 模式无有效 token → 401，不猜默认租户 |
| 密码验证 | bcrypt cost 12 校验契约（§2 D2） | `BCryptPasswordEncoder`（spring-security-crypto） | `POST /auth/login` | — | 失败统一文案，计数+锁定，不区分原因 |
| access 签发/验证 | §5.1 claims 与验证顺序 | nimbus-jose-jwt HS256 | 登录/刷新签发；拦截器验证 | TTL 900s | 任一步失败 401 对应 reason，不降级 |
| refresh 吊销与轮换 | §4.2 #17 / §5.4 | `refresh_tokens` 行操作 | `POST /auth/refresh` / `POST /auth/logout` | TTL 7d | 重用 → 全家吊销 401 |
| 前端 401 处理 | §6.2 单飞刷新 | `client.ts` | 全部 API 调用方 | 重试至多一次 | 刷新失败跳 `/login`，不清业务数据 |

---

## 12. 验收标准（EARS，每条带证据）

- [ ] **AC-JWT-01**（event）当登录请求携带正确用户名与密码时，系统应返回 200 `{accessToken, tokenType, expiresIn:900, user}` 并 Set-Cookie 刷新凭证（HttpOnly、Secure、SameSite=Strict、Path=/api/v1/auth）。（证据：`POST /api/v1/auth/login`、`dimlu_refresh`）
- [ ] **AC-JWT-02**（unwanted）若登录请求形状不合法（缺字段 / username 不匹配 pattern / password 超 72 字符），则系统应返回 400 `VALIDATION_FAILED`。（证据：`VALIDATION_FAILED`、72）
- [ ] **AC-JWT-03**（unwanted）若用户名不存在或密码错误，则系统应返回 401 `UNAUTHENTICATED`，message 恒为「账号或密码错误」，与「用户不存在」分支的响应逐字节一致。（证据：`bad_credentials`、统一文案）
- [ ] **AC-JWT-04**（event）当同一账号连续失败达 5 次时，系统应置 `locked_until=now()+15min`；锁定期间正确密码也返回与普通失败逐字节一致的 401（不泄漏锁定态），服务端日志可查锁定事实且不含密码；成功登录重置 `failed_attempts`。（证据：`failed_attempts`、`locked_until`）
- [ ] **AC-JWT-05**（unwanted）若 mode=jwt 下请求受保护 `/api/**` 端点且无 Authorization 头，则系统应返回 401 `UNAUTHENTICATED` + `reason:missing_token`。（证据：`missing_token`）
- [ ] **AC-JWT-06**（unwanted）若 access token 签名被伪造或内容被篡改，则系统应返回 401 `reason:invalid_token`，不降级放行、不重试。（证据：`invalid_token`、HS256）
- [ ] **AC-JWT-07**（unwanted）若 access token 已过 `exp`，则系统应返回 401 `reason:expired_token`。（证据：`expired_token`）
- [ ] **AC-JWT-08**（unwanted）若 token 缺少 `tid` 或 `sub` claim 或其非 UUID 形状，则系统应返回 401 `reason:invalid_token`。（证据：`tid`、`sub`）
- [ ] **AC-JWT-09**（ubiquitous）系统应在 jwt 模式下把验证通过 token 的 `tid`/`sub` 作为 TenantContext 租户与用户的唯一来源，忽略请求中任何其他租户字段。（证据：`TenantContext.set`、§7.1）
- [ ] **AC-JWT-10**（unwanted）若以 A 租户有效 token 访问 B 租户的 app/draft/revision/release/pointer 资源，则系统应返回 404 `NOT_FOUND`，逐字节无泄漏（P1 §4.3 越权语义不变）。（证据：`TenantLineInnerInterceptor`、AC-16）
- [ ] **AC-JWT-11**（event）当 refresh 携带有效未吊销 cookie 时，系统应返回新 access token 并轮换出新 refresh cookie，旧行即刻置 `rotated_at`。（证据：`rotated_at`、`POST /api/v1/auth/refresh`）
- [ ] **AC-JWT-12**（unwanted）若已轮换/已吊销的 refresh token 被再次提交（重用检测），则系统应吊销该用户全部未过期 refresh token 并返回 401 `reason:revoked_session`。（证据：`revoked_session`、§4.2 #17）
- [ ] **AC-JWT-13**（event）当登出时，系统应吊销 cookie 对应 refresh 行、过期化 cookie；重复登出返回 200 幂等。（证据：`POST /api/v1/auth/logout`、`Max-Age=0`）
- [ ] **AC-JWT-14**（event）当 access 过期但 refresh 有效时，前端应单飞刷新并重放原请求成功；刷新 401 时跳转 `/login` 且不清业务本地数据。（证据：single-flight、`dimlu.auth.return-to`）
- [ ] **AC-JWT-15**（unwanted）若 `users.status='disabled'`，则系统应拒绝登录与刷新（401 统一文案）；该用户已签发 access 在 ≤15 分钟内自然过期（§5.5 显式登记）。（证据：`status`、`active`）
- [ ] **AC-JWT-16**（ubiquitous）系统应保证 mode=env 下全部 `/api/**` 行为与 P1 逐字节一致（无 token 可用、env 注入、AC-17 fail-fast），前端零改动可运行。（证据：`dimlu.auth.mode`、`DIMLU_P1_TENANT_ID`）
- [ ] **AC-JWT-17**（unwanted）若 mode=jwt 而 `DIMLU_P2_JWT_SECRET` 缺失或熵不足 32 字节，则系统应启动失败并指名字段，不生成默认值、不回显值。（证据：`DIMLU_P2_JWT_SECRET`、E18）
- [ ] **AC-JWT-18**（unwanted）若 mode=jwt 下设置了 `DIMLU_P1_TENANT_ID` 或 `DIMLU_P1_USER_ID`，则系统应启动失败并指名（防双权威）。（证据：§7.3）
- [ ] **AC-JWT-19**（ubiquitous）系统应以 bcrypt cost ≥12 存储密码哈希，且日志不出现 token、密码、refresh 原文；DB 只存 refresh 的 sha256。（证据：`password_hash`、`token_hash`、E16）
- [ ] **AC-JWT-20**（ubiquitous）系统应保证 `users` 与 `refresh_tokens` 不在 `TenantLineConfig.TENANT_TABLES` 中，登录/刷新路径在无租户上下文时可执行。（证据：`TENANT_TABLES`）
- [ ] **AC-JWT-21**（ubiquitous）系统应保证种子脚本幂等（`ON CONFLICT DO NOTHING`）且种子用户 id 等于存量 `DIMLU_P1_USER_ID`，切换后存量草稿归属不变。（证据：`db/seed-users.sql`、`ON CONFLICT`）
- [ ] **AC-JWT-22**（unwanted）若系统以 mode=env 启动，则应输出弃用告警日志（指名 env 模式与 P3 退役计划）；该告警不影响启动。（证据：弃用告警日志）
- [ ] **AC-JWT-23**（ubiquitous）所有新增源码应满足：单文件 ≤300 行、分层单向、无 emoji 图标、仅 `lucide-react`、无 `${}` SQL 拼接、无无界外部调用。（证据：G03/G04/G01/E02/E11）
- [ ] **AC-JWT-24**（event）当 mode=jwt 且 users 表无 active 用户时，系统应启动失败并指名字段；当存在 active 用户时，启动覆盖检查应按 `users` 表 distinct `tenant_id` 逐租户执行（ADR-0005 决策 4 语义完整保留），任一 (tenant, kid) 缺失即启动失败并列出该对，且探针的临时 `TenantContext` 在 finally 中清理、异常路径不残留 ThreadLocal；mode=env 下探针行为逐字节不变。（证据：`SigningKeyCoverageProbe`、§7.5）

---

## 13. 明确不做（每条带原因）

| 不做 | 原因 |
|---|---|
| 注册端点 / 用户自助开户 | 内网起步无自助开户需求；开户=运维种子脚本，天然审计；开放注册是公网化决策，届时连解除条件一起回本文件 |
| RBAC / 角色 / 权限点 | P1 §1.2 已否决；本批只有认证（你是谁），授权仍是租户隔离（你能碰哪租户）；用户级权限出现真实需求再回契约 |
| 密码找回 / 修改密码端点 | 无自助场景（运维可重置种子用户）；上线后第一个真实需求再签 |
| IP 维度限流 | 内网 NAT 下会误伤同出口用户；账号锁定已覆盖主要威胁；解除条件：公网暴露或开放注册时必须补 IP+账号双维度（安全基线 §三） |
| access token 黑名单 / 服务端 session | D3 已论证；15 分钟残留窗口显式接受 |
| JWT kid 环 / RS256 | §8.3 显式否决，触发条件已登记 |
| 用户管理 UI | 无消费者；users 表的数据操作仅种子脚本与登录/刷新路径 |
| 登录验证码 / MFA | 内网 + 账号锁定已够；公网化时随 IP 限流一起回签 |

---

## 14. 门禁映射（增量）

| 规则 | 落地位置 | 门禁 |
|---|---|---|
| 入口校验（登录形状/密码长度） | Controller 入口 | E01 |
| 越权（token A 租户访问 B 租户） | TenantLine 拦截器 + AC-JWT-10 | E09 |
| 硬编码密钥 / 熵校验 | `DIMLU_P2_JWT_SECRET` fail-fast | E07/E18/E28 |
| 日志脱敏（token/密码/refresh） | 日志纪律 + AC-JWT-19 | E16 |
| 多写同事务（重用检测全家吊销） | §4.2 #17 同事务 | E04 |
| 幂等语义声明（登出幂等、seed ON CONFLICT） | §4.2 #18 / §3.6 | E15 |
| 路由鉴权豁免注释升级 | §9 | E08 注释复核 |
| 单文件/分层/图标 | 新增 auth 上下文文件 | G03/G04/G01/G08 |

---

## 15. 术语三行制

```
[术语] 双 token
[人话] 短命的通行证（15 分钟）加一张可挂失的长期门禁卡（7 天）
[决定] access 无状态 JWT 走 Bearer 头；refresh 不透明随机值走 HttpOnly Cookie，DB 可吊销可轮换
[代价] 中：登出后通行证最长残留 15 分钟（显式接受）；换来的登出是真失效

[术语] 认证模式开关 (auth.mode)
[人话] 新旧两套「你是谁」的判定方式，用开关切换，老部署一个字都不用改
[决定] 默认 env（P1 行为不变）；jwt 显式开启且禁止 env 变量共存；P3 移除 env 模式
[代价] 低：多一个配置项和一个分派分支，换来存量部署零风险升级

[术语] 重用检测
[人话] 门禁卡一挂失，旧卡再刷说明卡被人捡走了——全家的卡一起作废
[决定] refresh 轮换后旧行置 rotated_at；再用 → 吊销该用户全部活跃 refresh
[代价] 低：一次 UPDATE；诚实用户最多重新登录一次

[术语] username 全局唯一
[人话] 登录只填用户名不填公司名，因为整个系统里用户名不许重
[决定] UNIQUE(username) 不含 tenant_id；登录成功后从用户行解析租户
[代价] 低：跨租户不能重名（内部产品可接受）；规模化时回契约改登录形状

[术语] 种子用户 UUID 对齐
[人话] 新建的第一个用户，编号必须和以前系统默认的那个一模一样，否则历史数据找不到主人
[决定] seed 脚本显式取 DIMLU_P1_USER_ID 的 UUID 作为用户 id
[代价] 低：一次手工对齐；换来存量草稿/发布归属零迁移
```

---

## 16. 待拍板事项（主理人 2026-12-13 已确认：六项全部按倾向签定，契约就此锁定）

| # | 事项 | 选项 | 我方倾向 | 主理人裁定 |
|---|---|---|---|---|
| 1 | `auth.mode` 默认值 | A. `env`（存量零动作） B. `jwt`（新部署默认安全，存量需同步改造） | **A**：升级窗口与运维改造解耦；B 把发版和切认证绑死一次发布 | **A 签**：默认 `env` |
| 2 | 密码哈希 | A. bcrypt cost 12 B. Argon2id（+BouncyCastle） | **A**：满足基线、零额外依赖；B 的抗 GPU 优势对内网小用户量不构成必要性 | **A 签**：bcrypt cost 12 |
| 3 | JWT 轮换策略 | A. 无 kid 环，轮换=全员重登 B. 复刻 ADR-0005 的 accepted 双密钥 | **A**：token 全部短命，历史 token 非资产；B 是给无消费者的能力建实现 | **A 签**：无 kid 环 |
| 4 | 防爆破 | A. 账号锁定（5 次/15min），IP 限流不做+登记解除条件 B. 同时做 IP 限流 | **A**：内网 NAT 误伤；威胁模型不需要 | **A 签**：仅账号锁定 |
| 5 | `/api/v1/bundle-cache/stats` 归属 | A. 保留路径、纳入 jwt 认证（QA harness 带 token） B. 迁 `/internal/**` | **A**：无安全增益的地址搬迁不做；QA harness 反正要为认证改造 | **A 签**：保留路径、纳入认证 |
| 6 | 登录失败文案 | A. 统一「账号或密码错误」（含锁定态不外泄） B. 锁定时提示「已锁定」 | **A**：防账号枚举；锁定事实走服务端日志 | **A 签**：统一文案 |

---

## 17. 变更记录（锁定后变更须经架构师签发权 + 主理人同步前后端）

| 日期 | 变更 | 触发 / 签发 |
|---|---|---|
| 2026-12-13 | 初版签发（契约待评审；§16 六项待拍板） | 架构师 高见远 |
| 2026-12-13 | §16 六项拍板全部按倾向签定，契约锁定；头部登记主理人确认与「不做清单」确认；ADR-0008 状态改「已接受」 | 主理人 2026-12-13 签字 |
| 2026-12-13 | 新增 §7.5（jwt 模式启动覆盖检查的租户来源：从 users 表解析、按 distinct tenant_id 逐租户迭代、空表 fail-fast、临时上下文 finally 清理）与 AC-JWT-24；「jwt 模式跳过覆盖检查」候选否决（ADR-0005 决策 4 核心语义不弱化） | QA P0-P2JWT-1（启动崩溃实证 `outputs/p2jwt-acceptance/p0-p2jwt-1-startup-crash-evidence.log`）；架构师高见远按契约签发权签发 |
| 2026-12-13 | 附录 A 实现注记（实现工程师 贝洛奇；仅补实现事实，不改契约字段） | 实现批 P2JWT-B |
| 2026-12-13 | 附录 A.5 补记 P0-P2JWT-2 修复：重用检测全家吊销改经 RefreshRevocationService 独立事务（REQUIRES_NEW）持久化 | 实现批 P2JWT-B 修复 |
| 2026-12-13 | 附录 A.5 补双分支语义注记：refresh 并发竞速的两种契约合法交织（真同时竞速不全家吊销 / 败者读到已轮换行按 §4.2 #17 全家吊销且持久化），修复提交 `0925dc3`，QA 复验证据 `outputs/p2jwt-acceptance/recheck-round/` | QA 复验轮；架构师 高见远 |

---

## 附录 A. 实现注记（P2JWT-B，2026-12-13，实现工程师 贝洛奇）

> 本附录只登记实现事实与实现层取舍，**不修改契约字段**；与正文冲突时以正文为准。

### A.1 版本锚定回写（§0.2 表）

| 组件 | 写死版本 | 依据 |
|---|---|---|
| nimbus-jose-jwt | **10.3**（`pom.xml` 属性 `nimbus-jose-jwt.version`，开工日 2026-12-13 依 Maven Central 最新 GA 锁定，禁止 latest） | §0.2 |
| spring-security-crypto | **6.5.10**（不写显式版本，由 Boot 3.5.14 BOM 经 spring-security-bom 管理；与 §2 决策 2「版本随 Spring Boot BOM」一致） | §2 D2 |

### A.2 配置绑定（§7.3）

- `dimlu.auth.mode` ← `DIMLU_AUTH_MODE`（缺省 `env`）；`dimlu.auth.jwt-secret` ← `DIMLU_P2_JWT_SECRET`（缺省空串）。
- `DIMLU_P1_TENANT_ID`/`DIMLU_P1_USER_ID` 占位符改为缺省空串（`${VAR:}`）：空串由 Boot binder 绑定为 null，必填性全部由 `AuthModeGuard` 按 mode 校验——env 缺任一仍启动失败指名（AC-17 语义不变），jwt 模式二者存在即启动失败（AC-JWT-18）。
- `AuthModeGuard`（`common/config`）构造期完成 §7.3 全矩阵 fail-fast；jwt 模式密钥 ≥32 字节校验在此强制（AC-JWT-17），失败信息不回显值。

### A.3 环境模式（env）下认证端点的诚实行为

env 模式无 JWT 密钥（§7.3「忽略」）→ `JwtCodec` 诚实标记不可用：`POST /auth/login`、`POST /auth/refresh` 返回 500 `INTERNAL_ERROR`（message 指名 `dimlu.auth.mode=env` 未配置密钥），**不伪造凭证、不静默降级**；`POST /auth/logout` 不依赖密钥，仍幂等可用。env 模式部署无前端消费者（§4.3），此行为仅影响手工调用。

### A.4 密码校验细则（§3.5 坑 2 / AC-JWT-02）

密码入口校验为「≤72 字符 **且** ≤72 字节」双上限（UTF-8 字节），超出任一 → 400 `VALIDATION_FAILED`；ASCII 下两上限等价，多字节字符由字节上限防 bcrypt 72 字节截断。username 校验按 §3.1 pattern。未知用户分支用 cost-12 哑哈希做防时序均衡（惰性生成一次，不入日志）。

### A.5 重用检测的并发竞速（§4.2 #17）

轮换用条件更新守卫（`UPDATE ... WHERE rotated_at IS NULL AND revoked_at IS NULL`）。并发双请求同持一 token：胜者轮换成功；败者 markRotated 影响 0 行 → 401 `revoked_session`，**不触发全家吊销**（避免误伤胜者的新会话）。旧值「非竞速」的重用（轮换完成后旧值再现）按契约触发全家吊销。全家吊销 SQL 严格按契约只覆盖 `revoked_at IS NULL AND rotated_at IS NULL AND expires_at > now()` 的行（已轮换行由 rotated_at 自身失效）。

**P0-P2JWT-2 修复（2026-12-13）**：全家吊销经 `RefreshRevocationService`（`@Transactional(propagation = REQUIRES_NEW)`）**独立事务提交**——即使 `AuthService.refresh` 的外层事务因 401 异常回滚，吊销行仍持久化。不用 `noRollbackFor`（会把 refresh 内其他本该回滚的写一并保留）。回归测试 `AuthRevocationTxTest` 用真实 Spring 事务代理 + 可回滚内存仓储复现原缺陷（变异验证：移除 REQUIRES_NEW 即失败）；真库 psql 佐证见 QA harness（`revoked_rows=3`、轮换产出 cookie 在全家吊销后 401）。

**双分支语义注记（2026-12-13，架构师 高见远；QA 复验轮发现，防止未来实现者把其中一个分支误判为 bug）**

refresh 轮换的并发竞速存在**两种契约合法的交织**，二者均与本 Spec 一致，DB 状态均与响应一致：

| 分支 | 触发条件 | 结果 | 契约依据 |
|---|---|---|---|
| 分支 1：真同时竞速（败者 markRotated 影响行数 == 0） | 败者的条件更新尚未观察到已轮换行，与胜者物理并发，`UPDATE ... WHERE rotated_at IS NULL AND revoked_at IS NULL` 影响 0 行 | 败者 401 `revoked_session`，**不**全家吊销（避免误伤胜者刚轮换出的新会话），胜者存活 | 附录 A.5 第一段保护语义；§5.4 轮换守卫 |
| 分支 2：败者读到已轮换行 | 败者读 token_hash 命中行时 `rotated_at` 已被胜者置非 NULL（串行化时序） | 命中重用检测 → 按契约全家吊销且**持久化**（REQUIRES_NEW，`0925dc3` 修复），401 `revoked_session` | §4.2 #17 重用检测细则；P0-P2JWT-2 修复 |

两分支都是**契约合法实现**，不是不一致：分支 1 是竞速窗口内条件更新守卫的直接语义，分支 2 是 §4.2 #17 重用检测的完整语义。QA 复验两轮各命中一种，两个分支的 DB 状态与响应均一致核验通过。P0-P2JWT-2 的「401-静默回滚」缺陷形态（响应 401 但吊销未持久化）在本双分支语义下已不可能再出现。证据位置：`outputs/p2jwt-acceptance/recheck-round/`。

### A.6 双模式分派与 /internal/**（§7.1 / §4.3）

`TenantInterceptor` 按 `AuthModeGuard.mode()` 分派：env 模式逐字节保持 P1 行为；jwt 模式对 `/api/v1/auth/**` 与 `/internal/**` 只注入 requestId（`TenantContext.set(null, null, requestId)`），其余 `/api/**` 强制 Bearer。`TenantContext` 既有签名未动，仅**新增** `tenantIdOrNull()` 诊断访问器；`/internal/health` 的 `tenantContext` 诊断字段在 jwt 模式（无租户上下文）取值 `none`，env 模式取值不变（P1 I1 契约字段名不变）。

### A.7 401 出口与 WWW-Authenticate（§4.1）

两条出口同一信封：拦截器内 JWT 验证失败直接写响应（401 + `WWW-Authenticate: Bearer` + `{code:"UNAUTHENTICATED", data:{reason}, requestId}`）；业务层登录/刷新失败抛 `UnauthenticatedException` 由 `GlobalExceptionHandler` 统一渲染，同样附加 WWW-Authenticate 头。登录失败 message 恒为「账号或密码错误」（含锁定分支，锁定事实仅服务端日志可查，且日志词面不出现任何凭证类关键字——E16 门槛实测通过）。

### A.8 数据与脚本（§3.4 / §3.6 / §3.2）

- `db/schema.sql` 尾部追加 `users`/`refresh_tokens`（幂等 `IF NOT EXISTS`），含 §3.4 Expand 登记注释（备份→DDL→校验→回滚）；`db/drop.sql` 反序补两张表的 DROP。
- `db/seed-users.sql`：模板 + 占位符（USER_ID 显式取存量 `DIMLU_P1_USER_ID`）+ hash 生成命令文档化；`ON CONFLICT DO NOTHING` 幂等（无目标列，同时覆盖 id 主键与 username 部分唯一索引冲突）；明文密码不入仓。
- 过期 refresh 行 GC：`dimlu-core/scripts/gc-refresh-tokens.sh`（沿 `gc-orphan-bundles.sh` 的 dry-run/`--apply` 模式；参数化 SQL；默认保留已轮换/已吊销过期行 30 天供审计，`DIMLU_REFRESH_GC_GRACE_DAYS` 可调）。

### A.9 自检记录（2026-12-13）

| 项 | 结果 |
|---|---|
| `mvn -o -B -ntp -f dimlu-core/pom.xml test` | **103/103**（存量 69 零回归 + 新增认证 34），exit 0 |
| `python3 scripts/gates/gates_engineering.py --root . --min-sev P0` | **P0 0 · P1 0 · 0/38 命中**，exit 0 |
| env 模式真 HTTP 回归（QA harness `outputs/p2d-acceptance/e2e_p2d_backend.py` 原样复跑，一次性隔离栈） | 结果见运行输出（本批不改既有端点行为，预期全 PASS） |
| 新增测试覆盖 | 登录成功形状/Cookie 属性、统一文案逐字节一致、锁定 5 次/15min+正确密码仍 401、失败计数归零、disabled 拒绝、refresh 轮换+重用检测全家吊销、missing/invalid/expired cookie、登出幂等+过期化 Cookie、JWT 伪造/篡改/过期/缺 claim/非 UUID/错 iss/aud/算法头、fail-fast 矩阵（mode 非法/双权威/密钥缺失与熵不足）、env 逐字节回归、jwt 模式 TenantContext 只信 claims、auth 表不入 TENANT_TABLES、日志无密码/refresh 原文（ListAppender 断言）、jwt 模式全链路装配（空占位符绑定 null） |

### A.10 已知限制（实现层，不改变契约）

- 跨租户 404（AC-JWT-10）依赖 `TenantLineInnerInterceptor`（本批零改动）；单测层用「TenantContext 只信 claims」断言，真库端到端由 QA 带 token 的改造版 harness 复验（AC-JWT-10 明细证据归属 P2JWT-D）。
- 登录路径 bcrypt 验证（CPU ~250ms）不在事务内执行（避免事务持有连接做重计算）；写路径全部为单语句条件更新，天然原子。
