# P1 技术 Spec：最小发布闭环（规格即契约）

- 日期：2026-11-29
- 状态：待主理人评审；评审通过后本文件的契约部分不可单方修改
- 作者：首席架构师 高见远
- 前置决策：`docs/decisions/ADR-0002-java-backend-architecture.md`、`docs/decisions/ADR-0003-infrastructure-stack.md`、`docs/routing-plan.md`、`docs/tech-stack.md`
- 契约归属：**REST 端点、字段、错误码、幂等与乐观锁语义由本文件签发**。后端可追加「实现注记」小节，不得改契约字段；要改先回本文件，由主理人同步前端
- 适用阶段：Phase 3 / P1。目标只有一句：**搭一页 → 存到后端 → 发布 → 打开 `/:appId/workbench` 看到恰好那一版**

> 引用知识库（先读后写）：`spec-as-contract.md §2/§3`（自包含、点名文件与接口、写死 out-of-scope、内嵌已知坑、端到端验证收尾）、`context-engineering.md §2/§3`（恰当高度、留指针不堆全文）、`mechanical-gates.md §二之二`（E01–E32）、`security-baseline.md §一/§五/§六`（越权、fail-fast、日志脱敏）、`data-migration.md §一/§五`（Expand→Migrate→Contract、回滚预案）。每条落地位置见「附录 A 门禁映射」。
>
> 主理人拍板（2026-11-29）：P1 不引入数据库迁移工具，改 `db/schema.sql` 手动初始化（§8.3/§8.5）；RPO≤5min / RTO≤30min 已确认（§3.9）。

---

## 0. 契约效力、版本锚定与证据约定

### 0.1 证据约定

本文每条「必做」都写成 `- [ ] ...（证据：<可在代码/SQL 中搜索的标识>）`。搜不到 = **证据不足**（不等于没实现，但必须核实）。没有证据的条目不算需求，只是愿望。

### 0.2 版本锚定（按已安装实际版本写，禁止 `latest` / `RELEASE` / `+`）

| 组件 | 版本 / 约束 | 来源 |
|---|---|---|
| JDK | 21.0.13 | 本机已装，ADR-0003 |
| Maven | 3.9.16 | 本机已装 |
| Spring Cloud BOM | `2025.0.3`（Northfields 线，Boot `3.5.14` / Tomcat `10.1.59`），已写入 `ADR-0007-spring-cloud-bom-lock.md`；禁止用动态版本 | `docs/tech-stack.md §二`、`ADR-0007` |
| Spring Boot / MyBatis-Plus | 由 Spring Cloud BOM 统一管理；patch 版本在 `pom.xml` 写死 | ADR-0003 |
| 数据库迁移工具 | **P1 不引入**：表结构未稳定，用 `db/schema.sql` 手动初始化、`db/drop.sql` 清理；稳定后再引入（§8.3） | 主理人拍板 2026-11-29 |
| PostgreSQL | 16.x（需 `jsonb`、`pgcrypto`/`gen_random_uuid()`、WAL 归档） | ADR-0002 |
| Redis | 7.x | ADR-0002 |
| RustFS | S3 兼容；以 §7 探测矩阵为准，不假设「全部 S3 API 都支持」 | ADR-0003 |
| JSON Schema | draft-07，产物 `public/schema/application.v0.1.json` | `packages/schema/schema.ts` |
| 前端 | React 19.2 / TS 5.9 / Vite 8.3 / AJV 8.20 / lucide-react 1.70 | `package.json`、`docs/tech-stack.md` |
| 图标库 | **锁定 `lucide-react` 为全项目唯一 SVG 图标库**；禁止 emoji 作功能图标，禁止混用第二套图标库 | P0 规则；现有依赖 |

### 0.3 五类约束（先写约束，再写方案）

| 约束 | P1 取值 | 影响 |
|---|---|---|
| 规模 | 单租户、单用户、单 app 少量页面；草稿 < 1MB；bundle < 5MB | 不分库分表，不上消息队列 |
| 延迟 | draft 保存 P95 ≤ 300ms；release 创建 P95 ≤ 2s；workbench bundle 读取 P95 ≤ 200ms（命中缓存） | bundle 走 Redis 缓存，缓存 key 含 tenant_id |
| 成本 | 单 JAR + PostgreSQL + Redis + RustFS + Nginx，Docker Compose 起步 | 不引注册中心/配置中心/网关服务/熔断（ADR-0003） |
| 合规 | 所有表带 `tenant_id`；密钥只从环境变量；日志不记请求体与 token；P1 内网可信、无认证（显式风险，见 §1.3） | 越权与 fail-fast 必须在 P1 就位，不能等 P2 |
| 团队能力 | Java + MyBatis-Plus 为主；编译器语义只有 TS 一份 | Java 不重写 compiler；服务端只做结构校验（§6） |

---

## 1. P1 范围与明确不做

### 1.1 范围内

- [ ] 建 app 元数据，appId 前置且为 URL 第一段（`app.app_key`）。（证据：`POST /api/v1/apps`）
- [ ] 草稿存服务端，覆盖写带 `If-Match`，冲突不静默覆盖。（证据：`PUT /api/v1/apps/{appId}/draft`）
- [ ] 草稿冻结为不可变 Revision。（证据：`POST /api/v1/apps/{appId}/revisions`）
- [ ] Revision 经结构门禁发布为 Release，内容寻址 bundle 写入 RustFS。（证据：`POST /api/v1/apps/{appId}/releases`）
- [ ] Pointer 指向唯一 Release，切换带乐观锁。（证据：`POST /api/v1/apps/{appId}/pointer`）
- [ ] workbench 通过 Pointer → Release → bundle 渲染与发布时完全一致的那一版。（证据：`GET /api/v1/apps/{appId}/releases/{releaseNo}/bundle`）
- [ ] localStorage 草稿一次性上传与显式冲突处理。（证据：`POST /api/v1/apps/{appId}/draft/import`）
- [ ] RustFS S3 能力探测，不支持的操作显式失败。（证据：`GET /internal/storage/capabilities`）

### 1.2 明确不做（每条带原因，杜绝镀金）

| 不做 | 原因 |
|---|---|
| Flowable / Camunda 流程引擎 | P1 页面无流程需求；引入等于背上流程表与 job executor 运维足迹，ADR-0002 已定「不在 P1」 |
| jcasbin / Casbin 权限 | P1 单用户无角色模型；**但 `tenant_id` 归属必须做**，归属 ≠ 权限（§1.3） |
| Drools / 规则引擎 | 无规则需求；ADR-0002 只留 `RuleProvider` 接口，不引依赖 |
| 数据源代理 | P1 页面静态渲染；代理要处理连接、租户注入、凭据，与最小闭环无关 |
| 完整 compiler 门禁 / IR 下沉 | 语义权威在 TS；Java 重写必漂移。P1 只做 draft-07 结构校验，完整门禁留到 P3 通过 `CompileGatePort` 切换（§6） |
| 微前端远程加载 / qiankun / module-federation | 触发条件未满足（Release API 未稳定一个版本周期、无多团队独立发布）；只做路由级边界 |
| RBAC / 登录页 / OIDC | routing-plan 中 `login` 为占位；P1 内网可信，租户从服务端配置取 |
| 旧链接兼容与重定向层 | routing-plan §6 明确「不设兼容层」；源码尚未落地，无历史链接 |
| SSR | ADR-0002 已定浏览器 CSR，Node 不承担渲染 |
| 文件上传 / 图片上传 | P1 草稿是 JSON，无 upload handler；E21–E23 在 P1 不适用，但 bucket 必须默认私有（§7） |
| 多人同时编辑同一草稿的合并 | 无 schema 级 merge 语义，自动合并等于猜；P1 只做「冲突 + 用户选择」 |
| 历史版本回放 UI / releases 列表 / 应用级预览 | routing-plan 标为 P4 占位；P1 只有「当前 Pointer 那一版」 |
| Outbox / 消息中间件 | 无对外副作用需要可靠投递；RustFS 写入采用内容寻址幂等先写 + 孤儿 blob 由 GC 脚本清理（§5.3） |

### 1.3 显式接受的 P1 风险（不是遗漏）

- **无认证**：P1 内网可信，`tenant_id` / `user_id` 从环境变量 `DIMLU_P1_TENANT_ID` / `DIMLU_P1_USER_ID` 注入，**不从请求体/query 读取**。缺失即启动失败（E07/E18）。禁止任何「无 tenant 上下文」的请求落到数据访问层。跨租户越权测试只在测试容器内切换 context 验证（AC-17）。**上线到多租户环境前必须关闭此风险，P2 补 JWT。**
- **无 Outbox**：release 创建时 RustFS 为外部副作用，先于 PG 提交写入；PG 提交失败会留孤儿 blob（内容寻址，无脏读风险），P1 用手动 GC 脚本清理，P2 换 Outbox。

### 1.4 内嵌已知坑（写进规格，事前规避）

1. 同一份 schema 直接 `JSON.stringify` 求 hash → key 顺序不同就不同 hash。必须走 **canonical JSON**（key 升序、UTF-8、无空白、数字最短表示），再 sha256。
2. 用户连点「发布」两次 → 无幂等键就产生两条 release。必须 `Idempotency-Key` + `UNIQUE(tenant_id, scope, key)`。
3. 两个 tab 同时保存草稿 / 同时切 Pointer → 后写覆盖。必须 `version` 字段 CAS，冲突返回 `REVISION_CONFLICT` + `currentVersion`。
4. localStorage 迁移静默覆盖服务端草稿 → 用户数据丢失。必须返回 409 + 双方 hash + 用户三选一，**绝不自动覆盖**。
5. `tenant_id` 漏进复合唯一索引 → 越权且跨租户撞键。每张表唯一索引第一列都是 `tenant_id`。
6. RustFS「S3 兼容」不等于全 API 支持；multipart / presigned / versioning 可能不支持。逐操作探测，不用静默降级到本地磁盘。
7. 编译库版本漂移导致 canonical 结果不同 → 版本写死在 `pom.xml`，前端与服务端共用同一个导出 schema 文件。

---

## 2. 后端目录结构（Spring Boot 单模块，按有界上下文分包）

```
dimlu-core/
├── pom.xml                                   # Spring Cloud BOM 管依赖；version 写死
├── src/main/java/dev/dimlu/core/
│   ├── DimluApplication.java
│   ├── common/
│   │   ├── api/ApiResponse.java              # {code,data,message,requestId}
│   │   ├── api/ErrorCode.java                # 全量错误码枚举（§4.3）
│   │   ├── api/GlobalExceptionHandler.java
│   │   ├── context/TenantContext.java        # 服务端解析，禁止请求传入
│   │   ├── context/TenantInterceptor.java
│   │   └── json/CanonicalJson.java           # 唯一 canonical + sha256 实现
│   ├── app/                                  # 应用元数据上下文
│   │   ├── api/AppController.java
│   │   ├── application/AppService.java
│   │   ├── domain/App.java / AppId.java / ReservedAppKey.java
│   │   ├── port/AppRepository.java
│   │   └── infra/AppMapper.java + AppMapper.xml
│   ├── draft/                                # 工作副本上下文
│   │   ├── api/DraftController.java
│   │   ├── application/DraftService.java / DraftImportService.java
│   │   ├── domain/Draft.java / DraftVersion.java
│   │   ├── port/DraftRepository.java
│   │   └── infra/DraftMapper.java + DraftMapper.xml
│   ├── revision/                             # 不可变快照上下文
│   │   ├── api/RevisionController.java
│   │   ├── application/RevisionService.java
│   │   ├── domain/Revision.java
│   │   ├── port/RevisionRepository.java
│   │   └── infra/RevisionMapper.java + RevisionMapper.xml
│   ├── release/                              # 发布上下文
│   │   ├── api/ReleaseController.java
│   │   ├── application/ReleaseService.java / BundleBuilder.java
│   │   ├── domain/Release.java / CompiledBundle.java / IdempotencyRecord.java
│   │   ├── port/CompileGatePort.java / ObjectStorePort.java / IdempotencyRepository.java
│   │   └── infra/StructuralCompileGate.java / RustFsObjectStore.java / ReleaseMapper.java
│   ├── pointer/                              # 部署指针上下文
│   │   ├── api/PointerController.java
│   │   ├── application/PointerService.java
│   │   ├── domain/DeploymentPointer.java
│   │   ├── port/PointerRepository.java
│   │   └── infra/PointerMapper.java + PointerMapper.xml
│   ├── capability/                           # descriptor/provider 分离（P1 只留接口）
│   │   └── domain/CapabilityDescriptor.java / CapabilityResolverPort.java
│   ├── storage/                              # RustFS 能力探测
│   │   ├── api/StorageProbeController.java   # /internal/...
│   │   ├── application/StorageProbeService.java
│   │   └── infra/S3CapabilityProbe.java
│   └── infra/
│       └── config/MybatisPlusConfig.java / RedisConfig.java / WebConfig.java
├── src/main/resources/
│   ├── application.yml                       # 必需 env 校验；无字面默认值
│   └── schema/application.v0.1.json          # 从 public/schema 复制，构建期校验 hash 一致
├── db/
│   ├── schema.sql                            # P1 手动初始化：6 张表 CREATE（幂等、固定顺序，便于日后转 V1）
│   └── drop.sql                              # 清理脚本：DROP TABLE（仅本地/测试）
├── scripts/restore/                          # 备份恢复脚本（AC-25）
└── src/test/java/...                         # JUnit5 + Mockito + Testcontainers
```

### 2.1 分包纪律（落地成门禁，不是口号）

- [ ] 依赖方向单向：`api → application → domain → port ← infra`；`domain` 只依赖 `port`，不 import `infra` / MyBatis / Spring Web。（证据：`G04` 分层方向检查）
- [ ] 跨上下文只允许通过 `port` 接口调用，禁止 `release` 直接 import `draft.infra`。（证据：`RevisionService` 只注入 `DraftRepository`）
- [ ] 单文件 ≤ 300 行；超长必须拆分并在提交说明写理由。（证据：`G03`）
- [ ] 无消费者不建实现：P1 `capability` 只有 descriptor 定义与 `CapabilityResolverPort`，**不建表、不建 provider 实现**；`CompiledBundle.capabilities` 恒为 `[]`，P3 有真实 action 时再补。（证据：`G12` 孤儿文件 / §6.3 能力缝表）

---

## 3. 完整 DB Schema

### 3.1 通用约定

- 表名蛇形复数；主键 `id uuid DEFAULT gen_random_uuid()`；`created_at` / `updated_at timestamptz NOT NULL DEFAULT now()`；软删除 `deleted_at timestamptz NULL`。
- **每张业务表第一列归属都是 `tenant_id uuid NOT NULL`**；所有复合唯一索引以 `tenant_id` 打头；所有查询由 MyBatis-Plus 租户拦截器统一注入 `tenant_id`，业务代码禁止手写。
- 时间一律 UTC（`timestamptz`），边界才转本地（E14）。
- 金额：P1 无金额字段；未来出现必须 `numeric` 或整数分，禁止 `float/double`（E03）。
- 外键：`(tenant_id, app_id) REFERENCES app (tenant_id, id)` —— 要求被引用表有 `UNIQUE (tenant_id, id)`，从 DB 层挡住跨租户挂接（E09/E17）。

#### 数据归属维度

所有业务数据按 `tenant_id` 隔离；`draft` 额外按服务端注入的 `user_id` 归属到用户。请求不得自行指定这两个归属字段，查询和复合外键必须保持租户一致；P1 尚无认证，租户与用户上下文来自必需环境变量。

#### 金额表示法

P1 不包含金额字段或金额运算。未来若引入金额，只允许整数分或 `numeric`/`decimal` 精确表示，禁止 `float`、`double` 等二进制浮点表示。


### 3.2 ER 图

```mermaid
erDiagram
    app ||--o{ draft : "tenant_id+app_id"
    app ||--o{ revision : "tenant_id+app_id"
    app ||--o{ release : "tenant_id+app_id"
    app ||--o| deployment_pointer : "tenant_id+app_id"
    draft ||--o{ revision : "tenant_id+draft_id"
    revision ||--o{ release : "tenant_id+revision_id"
    release ||--o| deployment_pointer : "tenant_id+release_id"
    idempotency_key }o..o| release : "tenant_id+scope+key"
```

### 3.3 `app` — 应用元数据

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `id` | `uuid` | PK, default `gen_random_uuid()` | 内部主键 |
| `tenant_id` | `uuid` | NOT NULL | 归属 |
| `app_key` | `text` | NOT NULL, `^[a-zA-Z][a-zA-Z0-9_.-]*$`, 保留字拒绝 | URL 第一段；保留字 `applications/login/auth/forbidden/not-found/admin` |
| `title` | `text` | NOT NULL | 展示名 |
| `status` | `text` | NOT NULL DEFAULT `'active'` | `active`/`archived`；P1 只用 active |
| `revision_seq` | `bigint` | NOT NULL DEFAULT 0 | 同事务行锁分配 revision_no |
| `release_seq` | `bigint` | NOT NULL DEFAULT 0 | 同事务行锁分配 release_no |
| `created_at` / `updated_at` | `timestamptz` | NOT NULL DEFAULT now() | UTC |
| `deleted_at` | `timestamptz` | NULL | 软删除 |

- `UNIQUE (tenant_id, app_key) WHERE deleted_at IS NULL` —— 同租户内 appId 唯一
- `UNIQUE (tenant_id, id)` —— 供复合外键引用，锁死租户一致性
- `INDEX idx_app_tenant (tenant_id, created_at DESC)`

### 3.4 `draft` — 工作副本（不是状态机状态）

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `id` | `uuid` | PK | |
| `tenant_id` | `uuid` | NOT NULL | 归属 |
| `app_id` | `uuid` | NOT NULL, FK → `app(tenant_id,id)` | |
| `user_id` | `uuid` | NOT NULL | 服务端 context 注入，禁止请求传入 |
| `version` | `bigint` | NOT NULL DEFAULT 1 | 乐观锁；每次成功保存 +1 |
| `document` | `jsonb` | NOT NULL | `ApplicationSchema` 原样，P1 不下沉 IR |
| `document_hash` | `char(64)` | NOT NULL | `sha256(canonical(document))` |
| `schema_version` | `text` | NOT NULL | 当前 `0.1.0` |
| `created_at` / `updated_at` / `deleted_at` | 同上 | | |

- `UNIQUE (tenant_id, app_id, user_id) WHERE deleted_at IS NULL` —— 一人一 app 一份草稿
- `UNIQUE (tenant_id, id)` —— 复合外键用
- `INDEX idx_draft_app (tenant_id, app_id)`
- 校验约束：`CHECK (version > 0)`

### 3.5 `revision` — 不可变快照

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `id` | `uuid` | PK | |
| `tenant_id` | `uuid` | NOT NULL | |
| `app_id` | `uuid` | NOT NULL, FK → `app` | |
| `revision_no` | `bigint` | NOT NULL | 从 `app.revision_seq` 分配，单调递增 |
| `draft_id` | `uuid` | NOT NULL, FK → `draft` | 来源草稿 |
| `draft_version` | `bigint` | NOT NULL | 冻结时的草稿版本 |
| `document` | `jsonb` | NOT NULL | 冻结快照；**一旦写入禁止 UPDATE** |
| `schema_hash` | `char(64)` | NOT NULL | `sha256(canonical(document))` |
| `compiler_version` | `text` | NOT NULL | P1 = `structural-0.1.0` |
| `gate_result` | `text` | NOT NULL | P1 = `structural-pass` |
| `diagnostics` | `jsonb` | NOT NULL DEFAULT `'[]'` | P1 结构校验诊断列表 |
| `created_at` / `updated_at` / `deleted_at` | 同上 | | `deleted_at` 在 P1 恒为 NULL |

- `UNIQUE (tenant_id, app_id, revision_no)`
- `UNIQUE (tenant_id, app_id, draft_id, draft_version)` —— 重复创建返回同一条（内容幂等，无需额外 key）
- `INDEX idx_revision_app (tenant_id, app_id, revision_no DESC)`

### 3.6 `release` — 发布（不可变）

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `id` | `uuid` | PK | |
| `tenant_id` | `uuid` | NOT NULL | |
| `app_id` | `uuid` | NOT NULL, FK → `app` | |
| `release_no` | `bigint` | NOT NULL | 从 `app.release_seq` 分配 |
| `revision_id` | `uuid` | NOT NULL, FK → `revision` | 唯一来源，不可改 |
| `bundle_key` | `char(64)` | NOT NULL | `sha256(canonical(bundle 去掉 signature 与 key_id))`，RustFS 对象 key；kid 是信封元数据，不参与内容寻址，故既有 bundle_key 值不变（§6.4） |
| `bundle_size` | `bigint` | NOT NULL | 来自 `HeadObject` |
| `ir_format` | `text` | NOT NULL | P1 = `application-schema@0.1` |
| `compiler_version` | `text` | NOT NULL | |
| `schema_hash` | `char(64)` | NOT NULL | 与 revision 一致 |
| `diagnostics_digest` | `char(64)` | NOT NULL | `sha256(canonical(diagnostics))` |
| `capabilities` | `jsonb` | NOT NULL DEFAULT `'[]'` | P1 空数组 |
| `signature` | `text` | NOT NULL | `HMAC-SHA256(canonical(bundle 八个内容字段), secret[key_id])`，小写 hex |
| `key_id` | `text` | NOT NULL（历史行回填 `legacy-v1`） | 签发用 kid，格式 `^[a-z0-9][a-z0-9_-]{0,31}$`；必须与 bundle 的 `key_id` 一致；不参与 `bundle_key` 计算 |
| `idempotency_key` | `text` | NULL | 溯源用，唯一性由 `idempotency_key` 表保证 |
| `created_at` / `updated_at` / `deleted_at` | 同上 | | |

- `UNIQUE (tenant_id, app_id, release_no)`
- `UNIQUE (tenant_id, idempotency_key) WHERE idempotency_key IS NOT NULL`
- `INDEX idx_release_app (tenant_id, app_id, release_no DESC)`
- `INDEX idx_release_key (tenant_id, key_id)` —— 启动覆盖检查与泄露影响面查询（P0-A，§6.4）
- **无 `status` 字段**：release 是不可变产物；「激活」是 Pointer 的职责（§5）

### 3.7 `deployment_pointer` — 部署指针（唯一可变状态）

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `id` | `uuid` | PK | |
| `tenant_id` | `uuid` | NOT NULL | |
| `app_id` | `uuid` | NOT NULL, FK → `app` | |
| `release_id` | `uuid` | NOT NULL, FK → `release` | |
| `version` | `bigint` | NOT NULL DEFAULT 1 | 乐观锁；切换 +1 |
| `activated_at` | `timestamptz` | NOT NULL DEFAULT now() | |
| `activated_by` | `uuid` | NOT NULL | 服务端 context |
| `created_at` / `updated_at` / `deleted_at` | 同上 | | |

- `UNIQUE (tenant_id, app_id) WHERE deleted_at IS NULL` —— 每 app 恰好一个生效指针
- `INDEX idx_pointer_app (tenant_id, app_id)`
- `CHECK (version > 0)`

### 3.8 `idempotency_key` — 幂等记录（支撑表）

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `id` | `uuid` | PK | |
| `tenant_id` | `uuid` | NOT NULL | |
| `scope` | `text` | NOT NULL | `release.create` / `draft.import` |
| `key` | `text` | NOT NULL | 客户端提供 |
| `request_hash` | `char(64)` | NOT NULL | `sha256(canonical(request))` |
| `response_ref` | `uuid` | NULL | 首次成功返回的 release/draft id |
| `status` | `text` | NOT NULL DEFAULT `'in_progress'` | `in_progress`/`completed`/`failed` |
| `created_at` / `updated_at` | `timestamptz` | | |
| `expires_at` | `timestamptz` | NOT NULL | 建议 24h，过期可清理 |

- `UNIQUE (tenant_id, scope, key)`
- `INDEX idx_idem_expiry (expires_at)`

### 3.9 RPO / RTO（主理人已确认 2026-11-29）

| 项 | 目标 | 落地 |
|---|---|---|
| RPO | ≤ 5 分钟 | PostgreSQL WAL 每 5 分钟归档到独立卷；bundle 内容寻址，可由 PG 元数据 + 客户端重发布重建 |
| RTO | ≤ 30 分钟 | 单节点从基础备份 + WAL 恢复；恢复脚本进 `scripts/restore/` |

备份范围六类：数据库（base + WAL）、RustFS bucket（bundle 定期复制）、配置（`application.yml` 模板进 git）、密钥（env / 密钥管理，绝不入 git）、定时任务（GC / 归档脚本进 git）、第三方（P1 无）。恢复路径：运维在单节点停应用 → 还原 PG → 校验 `SELECT count(*)` 与 bundle 对象数 → 起应用 → 跑一遍 §11 端到端。交付前必须演练一次（AC-25）。

---

## 4. REST API 契约（v1，唯一签发人：架构师）

### 4.1 通用约定

- 全部 `/api/v1` 前缀；无 Header 版本；不兼容变更开 `/api/v2`，v1 保持至少 6 个月。
- 统一响应：`{ "code": 0, "data": {}, "message": "", "requestId": "..." }`；错误时 `code` 为字符串错误码，`data` 可带详情。
- 认证：P1 无 token；`tenant_id`/`user_id` 由 `TenantInterceptor` 从 env 注入（§1.3）。
- 分页/筛选：P1 **无列表接口**，不需要分页；P2 加 `GET /releases` 时默认 `limit=20`、上限 `100`，统一 `{items,total,page,limit,hasMore}`。
- 幂等输入 Header：`Idempotency-Key`（release.create / draft.import）；乐观锁输入：`If-Match: "v<version>"` 与 body `expectedVersion` 二者**取其一**，同时出现且不一致 → 400 `VALIDATION_FAILED`。
- 写操作超时预算（逐层递减）：Nginx 10s → Controller 8s → Service 5s → PG 3s / RustFS 3s（单探测总预算 15s）。全部外部调用必须设超时（E11）。
- `requestId` 贯穿前端与 JVM，结构化日志输出，但**不记请求体、token、手机号**（E16）。

### 4.2 端点清单（11 条对外 + 2 条内部）

| # | Method / Path | 请求 | 成功 | 错误码 |
|---|---|---|---|---|
| 1 | `POST /api/v1/apps` | `{appKey, title}` | 201 `{appId, appKey, title}` | `VALIDATION_FAILED`(400/422)、`NOT_FOUND` 不适用 |
| 2 | `GET /api/v1/apps/{appId}` | — | 200 `{appId, appKey, title, status}` | `NOT_FOUND`(404) |
| 3 | `PUT /api/v1/apps/{appId}/draft` | Header `If-Match: "v1"`；Body `{schema: ApplicationSchema}` | 200 `{version, documentHash, updatedAt}` + `ETag` | `VALIDATION_FAILED`(422)、`REVISION_CONFLICT`(409)、`NOT_FOUND`(404) |
| 4 | `GET /api/v1/apps/{appId}/draft` | — | 200 `{version, schema, documentHash, updatedAt}` + `ETag` | `NOT_FOUND`(404) |
| 5 | `POST /api/v1/apps/{appId}/revisions` | `{draftVersion: number}` | 201 `{revisionId, revisionNo, schemaHash, gateResult}` | `REVISION_CONFLICT`(409)、`VALIDATION_FAILED`(422)、`NOT_FOUND`(404) |
| 6 | `POST /api/v1/apps/{appId}/releases` | Header `Idempotency-Key`；Body `{revisionId}` | 201 `{releaseId, releaseNo, bundleKey, irFormat, compilerVersion, keyId}` | `REVISION_CONFLICT`(409)、`VALIDATION_FAILED`(422)、`NOT_FOUND`(404)、`STORAGE_UNSUPPORTED`(503) |
| 7 | `GET /api/v1/apps/{appId}/releases/{releaseNo}` | — | 200 `{releaseId, releaseNo, revisionNo, bundleKey, schemaHash, irFormat, diagnosticsDigest, capabilities, activated:boolean, keyId}` | `NOT_FOUND`(404) |
| 8 | `GET /api/v1/apps/{appId}/releases/{releaseNo}/bundle` | — | 200 `{bundle: CompiledBundle}`（含 `key_id`）+ `Cache-Control: public, max-age=60, stale-while-revalidate=300` | `NOT_FOUND`(404)、`VALIDATION_FAILED`(422，签名不符 / `key_id` 未知或与 release 不符) |
| 9 | `GET /api/v1/apps/{appId}/pointer` | — | 200 `{releaseId, releaseNo, version, activatedAt}`；无指针 → 404 | `NOT_FOUND`(404) |
| 10 | `POST /api/v1/apps/{appId}/pointer` | `{releaseId, expectedVersion: number}` | 200 `{releaseId, releaseNo, version, activatedAt}` | `REVISION_CONFLICT`(409)、`VALIDATION_FAILED`(422)、`NOT_FOUND`(404) |
| 11 | `POST /api/v1/apps/{appId}/draft/import` | Header `Idempotency-Key`；Body `{savedAt, schema, localHash}` | 200 `{version, documentHash, resolution: created\|noop}` | `REVISION_CONFLICT`(409，附 `serverVersion/serverHash/localHash`)、`VALIDATION_FAILED`(422)、`NOT_FOUND`(404) |
| I1 | `GET /internal/health` | — | 200 `{status, tenantContext, rustfsProbe}` | `STORAGE_UNSUPPORTED`(503) |
| I2 | `GET /internal/storage/capabilities` | — | 200 `{"HeadBucket":true,...}` | `STORAGE_UNSUPPORTED`(503) |

内部端点仅容器网络可达，Nginx 不暴露 `/internal/**`。

### 4.3 错误码表

| code | HTTP | 语义 | 必带 `data` |
|---|---|---|---|
| `VALIDATION_FAILED` | 400（请求形状）/ 422（schema 结构校验） | 请求或 schema 不合法 | `{issues:[{path,code,message}]}` |
| `NOT_FOUND` | 404 | app/draft/revision/release/pointer 不存在或**不属于当前租户** | `{}` |
| `REVISION_CONFLICT` | 409 | 乐观锁版本不符 / 幂等键重放但请求体不同 / 导入冲突 | `{currentVersion?, serverHash?, localHash?, serverVersion?}` |
| `STORAGE_UNSUPPORTED` | 503 | RustFS 必需操作不支持或探测失败 | `{unsupportedOperations:[]}` |
| `INTERNAL_ERROR` | 500 | 兜底；日志带 `requestId`，响应不泄漏堆栈 | `{}` |

**签名类 422 的 issue 契约（P0-A）**：错误码仍为 `VALIDATION_FAILED`，不新增错误码；`data.issues` 按 JSON Pointer 给出三类：`{path:"/signature",code:"mismatch"}`、`{path:"/key_id",code:"mismatch"}`（bundle 与 release 的 kid 不一致）、`{path:"/key_id",code:"unknown_key"}`（kid 不在 active/accepted 集合）。`message` 用固定文案，禁止回显密钥、期望签名或候选密钥列表。

**统一 409 表示冲突**：即使输入是 `If-Match`，也不返回 412，避免同一语义两种状态码。前端只需处理 `REVISION_CONFLICT`。

### 4.4 幂等与冲突语义细则

- `release.create`：命中 `(tenant_id, scope, key)` 且 `request_hash` 相同 → 返回首次 `response_ref` 对应 release，HTTP **201**；hash 不同 → 409 `REVISION_CONFLICT`。
- `revision.create`：不用额外 key，`UNIQUE(tenant_id, app_id, draft_id, draft_version)` 命中即返回已存在的 revision（HTTP 201，同一 id）。
- `pointer.switch`：不用 key。若 `releaseId == 当前 release_id` → 直接 200，`version` **不递增**（天然处理重试）；否则 `expectedVersion` 必须等于当前 `version`，否则 409 + `currentVersion`。
- `draft.import`：tombstone 存在 → 直接 200 `resolution:noop`；服务端无草稿 → 创建 v1；两侧 hash 相同 → 200 `noop`；hash 不同 → 409 带双方 hash，**服务端绝不自动覆盖**。

---

## 5. 发布状态机

### 5.1 阶段与状态

按 ADR-0002：**Draft 是工作副本，不是状态机的一个状态**。因此是「4 个阶段 / 3 个正式状态 + 1 个工作副本」：

| 阶段 | 性质 | 载体 | 可变性 |
|---|---|---|---|
| Draft | 工作副本（不计入状态） | `draft` 行 | 可变，`version` 递增 |
| Revision | 正式状态 1 | `revision` 行 | 冻结，不可变 |
| Release | 正式状态 2 | `release` 行 + RustFS blob | 不可变 |
| Pointer | 正式状态 3 | `deployment_pointer` 行 | 唯一可变状态，`version` 递增 |

### 5.2 允许转换

| from → to | 触发 | 守卫 | 副作用 | 幂等/锁 |
|---|---|---|---|---|
| (无) → Draft | `PUT draft` | schema 通过 draft-07 结构校验 | 插入 v1 | 首次无锁 |
| Draft → Draft | `PUT draft` | `If-Match` 版本匹配 | 更新 `document`、`document_hash`，`version+1` | 乐观锁 CAS，不匹配 409 |
| Draft → Revision | `POST revisions` | draft 存在；`(app,draft,version)` 未冻结 | 同事务：`UPDATE app SET revision_seq=revision_seq+1 ... RETURNING` → `INSERT revision` | 复合唯一键内容幂等 |
| Revision → Release | `POST releases` | revision 属于本租户本 app；`gate_result=structural-pass`；`compilerVersion` 在白名单；RustFS 必需操作可用 | ① 构 bundle → 写 RustFS（`bundles/{tenant_id}/{bundle_key}.json`）→ `HeadObject` 取 size；② 同事务：`INSERT idempotency_key` + `UPDATE app SET release_seq=...` + `INSERT release` | `Idempotency-Key` + 唯一键；PG 失败留孤儿 blob |
| Release → Pointer | `POST pointer` | release 属于本租户本 app；`bundle_key` 对应对象可 `HeadObject` | 同事务：`UPDATE deployment_pointer SET release_id=?, version=version+1 WHERE version=expectedVersion`；校验影响行数 = 1 | 乐观锁 CAS；同 target 短路 200 不递增 |
| Pointer → Pointer | `POST pointer`（换 release） | 同上；允许回退到更早 release | 同上 | 同上 |

### 5.3 事务边界（E04：≥2 处写必须同一事务）

- Revision 创建：`UPDATE app.revision_seq` + `INSERT revision` —— **同一数据库事务**；序号分配成功但快照写入失败时必须整体回滚。
- Release 创建：RustFS 写 **在数据库事务外先做**（内容寻址天然幂等，重复写同 key 同字节），然后 `INSERT idempotency_key` + `UPDATE app.release_seq` + `INSERT release` **必须同一数据库事务**。事务失败留孤儿 blob，由 `scripts/gc-orphan-bundles.sh` 按 `release.bundle_key` 反查清理（P1 手动，P2 换 Outbox）。
- Pointer 切换：CAS `UPDATE deployment_pointer` 与影响行数校验在同一事务语义内完成；版本不匹配时不改变 release_id 或 version。
- 草稿导入：服务端 `INSERT draft` + `INSERT idempotency_key` **必须同一数据库事务**，避免草稿已写入但幂等记录缺失；客户端 tombstone 在收到成功响应后写入，不属于服务端数据库事务。

### 5.4 禁止转换（明确列出，防「顺手加一行」）

| 禁止 | 原因 |
|---|---|
| Revision → Draft（回写快照） | 快照一旦被改，`schema_hash` 与已发布 bundle 脱钩，历史版本不可复现 |
| Release → Revision（改发布内容） | 内容寻址 + 签名不可变；要改只能新建 Release |
| Pointer → Release（指针产生发布） | 指针只引用，不创建；否则绕过门禁 |
| Draft → Release（跳过 Revision） | 必须有冻结快照才能内容寻址，否则「那一版」无法定义 |
| 跨 app 复用 release 对象 | bundle 可字节相同，但 release 行必须归属本 app |
| 因密钥轮换而原地重签历史 Release | 正常轮换靠验签密钥集合兼容，旧 kid 留在 accepted；历史 bundle 一字不改（§6.4）。泄露处置若必须重签，走 §6.4.5 的审批迁移流程，不静默改签名 |
| 删除已激活 Release / bundle | P1 不提供 DELETE 端点；历史不可变 |
| 无 `tenant_id` 上下文执行任何写 | 直接从源头拒绝，避免孤儿数据 |

---

## 6. 与前端的边界

### 6.1 校验职责切分（ADR-0002：语义权威留 TS，Java 不重写）

- **前端即时校验**：继续用 `packages/schema/validateApplication(input, registry)`（AJV 8 + `applicationJsonSchema` + 深度规则），编辑器内即时反馈，行为不变。
- **服务端权威校验（P1 = 结构校验）**：Java 加载 `public/schema/application.v0.1.json`（构建期复制到 `src/main/resources/schema/` 并校验与 TS 导出文件 sha256 一致），用 draft-07 校验器验证 **shape 子集**（`schemaVersion const`、`required`、`additionalProperties:false`、`id pattern`、`forbiddenObjectKeys`、`dependencies` 版本格式）。
  - 这是「复用同一份 schema 定义」，不是重写 compiler：规则来自同一个导出文件。
  - 深度规则（引用解析、表达式编译、类型收窄）P1 不做；P3 通过 `CompileGatePort` 的 Node 实现调用 `POST /internal/compile` 补齐（ADR-0002 原计划）。
  - 服务端校验失败 → 422 `VALIDATION_FAILED` + `{issues:[{path,code,message}]}`，`path` 用 JSON Pointer，前端可直接定位。
- [ ] Java 侧禁止出现 `@dimlu/compiler` 规则的 Java 复刻实现。（证据：`StructuralCompileGate` 只读 schema 文件，无硬编码规则表）

### 6.2 `CompileGatePort` 接口（P1 留接口，P3 换实现，前端零改动）

```java
public interface CompileGatePort {
    CompileResult compile(ApplicationDocument document);
}
public record CompileResult(
    String irFormat,        // P1: application-schema@0.1；P3: application-plan@1
    byte[] ir,              // P1: canonical(document) 的 UTF-8 字节
    String schemaHash,      // sha256(canonical(document))
    String compilerVersion, // P1: structural-0.1.0
    String diagnosticsDigest,
    List<CapabilityDescriptor> capabilities, // P1: []
    List<Diagnostic> diagnostics
) {}
```

切换方式：Spring profile `compile.mode=structural`（P1 默认）→ `node`（P3，`NodeCompileGate` 走 `POST /internal/compile`，超时 3s）。端点与前端代码不变。

### 6.3 能力缝三角（填不满说明架构没落地）

| 能力 | 定义 | 实现 | 消费者 | 默认值 | 失败语义 |
|---|---|---|---|---|---|
| 结构校验 | `CompileGatePort` | `StructuralCompileGate` | `RevisionService` / `BundleBuilder` | structural | 422 + issues，不落库 |
| 对象存储 | `ObjectStorePort` | `RustFsObjectStore` | `BundleBuilder` / bundle 读取 | env 配置，无字面默认 | 503 `STORAGE_UNSUPPORTED`，不降级本地盘 |
| 租户上下文 | `TenantContext` | `TenantInterceptor` | 所有 Repository | env，缺失启动失败 | 拒绝请求，不猜默认租户 |
| canonical 哈希 | `CanonicalJson` | 唯一实现（Java） | draft / revision / release | JSON 字典序 | 哈希不一致 → 422，不重试 |
| 签名密钥选择 | `SigningKeyRing`（端口/实现由后端定名） | active kid + accepted kid→secret 映射 | `BundleBuilder.build` / `verify` | active kid 必填，accepted 默认空 | 配置非法 → 启动失败；未知 kid → 422 `unknown_key`，不遍历猜测 |
| 草稿缓存 | localStorage `dimlu.workbench.application.v1:<appId>` | 浏览器 | 编辑器离线恢复 | — | 与服务端冲突 → 用户选择（§8） |
| Capability 绑定 | `CapabilityResolverPort` | **P1 不实现** | P3 action provider | — | P1 `capabilities=[]`，无消费者即不建表 |

### 6.4 `CompiledBundle` 结构定义与签名密钥契约（P0-A）

在 ADR-0002 六字段上增补 `bundleVersion` / `irFormat` / `diagnostics` / `key_id`（P1 无历史数据，向前兼容）。**契约签发人：架构师；后端只可追加实现注记，不得改字段语义。**

```json
{
  "bundleVersion": 1,
  "irFormat": "application-schema@0.1",
  "ir": { "...": "ApplicationSchema（P1 直通；P3 为下沉后的 application-plan@1）" },
  "schemaHash": "<sha256(canonical(ir))>",
  "compilerVersion": "structural-0.1.0",
  "diagnosticsDigest": "<sha256(canonical(diagnostics))>",
  "diagnostics": [],
  "capabilities": [],
  "signature": "<HMAC-SHA256(canonical(上述八个内容字段), secret[key_id])>",
  "key_id": "<kid，签名所用密钥标识；信封元数据，不参与 canonical 内容>"
}
```

#### 6.4.1 内容寻址与 kid 的边界（不得破坏既有约定）

- 定义 `bundlePayload` = 上述 **八个内容字段**（bundleVersion、irFormat、ir、schemaHash、compilerVersion、diagnosticsDigest、diagnostics、capabilities）。
- `bundle_key = sha256(canonical(bundlePayload))`，即 `release.bundle_key`，RustFS 对象路径 `bundles/{tenant_id}/{bundle_key}.json`。**`signature` 与 `key_id` 都不在 `bundlePayload` 内**：新增 kid 不改变任何既有 bundle_key 值，也不改变对象路径与缓存 key `bundle:{tenant_id}:{bundle_key}`。
- `signature = hex(HMAC-SHA256(canonical(bundlePayload), secret[key_id]))`。canonical 规则：key 按 Unicode code point 升序、UTF-8、无空白、数字最短表示；Java `CanonicalJson` 是唯一实现，前端 golden fixture 对拍同一规则。
- **为什么 kid 不进 HMAC 输入**：kid 是选钥提示，不是内容；把它加进 canonical 会制造第二套 payload、诱发 bundle_key 算法漂移。安全性不依赖绑定 kid：换 kid 而保留原 signature 时，验签只会用该 kid 对应的 secret 重算，出示者没有那把 secret 就过不了；再叠加 `bundle.key_id == release.key_id` 与 `bundle_key` 复核，无混淆空间。代价是"签名与 kid 无密码学绑定"这一直观性，用一条跨字段一致性断言补回。
- kid 格式：`^[a-z0-9][a-z0-9_-]{0,31}$`，不含密钥内容/租户/个人信息。保留字 `legacy-v1`（见 6.4.4）。kid 一经退役**永不复用**，防止旧签名在新密钥下被重新接受。

#### 6.4.2 签发与验签契约

- **签发**：`POST releases` 时只用 active kid：`key_id = DIMLU_P1_SIGNING_ACTIVE_KID`，`signature` 用该 kid 的 secret 计算；同一事务把 `key_id` 与 `signature` 一起写入 `release` 行（§5.3）。新 release 不得签发 `legacy-v1`。
- **验签**（每次读 bundle 都执行，包括 Redis HIT；顺序固定，任一步失败即 422，不渲染、不重试、不静默放行）：
  1. 读取 `bundle.key_id`；缺失/空串视为 `legacy-v1`。
  2. 断言 `bundle.key_id == release.key_id`（DB 行是权威），不等 → 422 `/key_id` `mismatch`。
  3. 选钥：kid == active → active secret；kid ∈ accepted 映射 → 对应 secret；否则 → 422 `/key_id` `unknown_key`。**禁止"遍历所有密钥试到过为止"**，选钥必须显式；`constantEquals` 只用于签名字节比较。
  4. 断言 `bundle.schemaHash == release.schema_hash`，重算 `HMAC-SHA256(canonical(bundlePayload), 选中 secret)` 并常量时间比较 `signature`。
  5. 断言 `bundleKey(bundle) == release.bundle_key`。
- 校验通过后交浏览器 `PageRuntime` 渲染。P1 的 `ir` 就是 `ApplicationSchema`，无需新渲染器；**浏览器不持有密钥、不验签**，服务端验签是唯一防伪边界（S-06）。

#### 6.4.3 配置契约与 fail-fast（env 名属于部署契约）

| 变量 | 必填 | 语义 | 失败语义 |
|---|---|---|---|
| `DIMLU_P1_SIGNING_ACTIVE_KID` | 是 | 签发用 kid，格式见 6.4.1 | 缺失/格式错 → 启动失败并指名字段 |
| `DIMLU_P1_SIGNING_SECRET` | 是 | active kid 对应的 secret（沿用现有变量名，语义收窄为"当前主密钥"） | 缺失/熵不足 → 启动失败 |
| `DIMLU_P1_SIGNING_ACCEPTED_KEYS` | 否（默认 `{}`） | JSON 对象字符串 `{"<kid>":"<secret>",...}`，仅用于验签 | JSON 非法、kid 重复、与 active kid 相同 → 启动失败 |

- 密钥材料 ≥32 字节 CSPRNG（如 `openssl rand -hex 32` 得 64 hex 字符 = 32 字节熵）；只校验长度/格式，**不回显值**。禁止字面默认值、`export` 传明文、入仓、入日志、入前端（ADR-0005 §决定 5）。
- **启动覆盖检查（保证"换密钥不导致历史 422"）**：启动时查 `SELECT DISTINCT key_id FROM release WHERE deleted_at IS NULL`；每个 kid 必须落在 `{active} ∪ accepted`，缺失即启动失败并列出缺失的 **kid**（不列 secret）。缓存命中不绕过验签，因此该检查与 accepted 集合共同构成"历史 release 仍可读"的充分条件。

#### 6.4.4 历史 bundle 兼容（legacy-v1）

仓库现有 bundle 无 `key_id` 字段、`release` 表无 `key_id` 列。升级按 Expand → Migrate → Contract：`ADD COLUMN key_id text` → `UPDATE ... SET key_id='legacy-v1'` → `SET NOT NULL` + `CREATE INDEX idx_release_key`；旧 bundle 缺失字段按 `legacy-v1` 处理。只要仍有 `key_id='legacy-v1'` 的非删除 release，`legacy-v1` 与旧 secret 就必须保留在 accepted 中。Contract 阶段（删除 legacy-v1）需先确认该类 release 为 0 或已按 6.4.5 审批迁移，本轮不执行。

#### 6.4.5 双密钥轮换窗口与撤销语义

- **正常轮换（无损，5 步）**：① 生成新 secret 与新 kid `k2`（双人授权，不回显）；② 全实例部署 `ACTIVE=k2, SECRET=secret(k2), ACCEPTED={k1:secret(k1), legacy-v1:...}`；③ 此后新 release 用 `k2` 签发，历史 bundle 按自身 kid 验签；④ 观察签名失败计数与发布成功率；⑤ 仅当 DB 中非删除 release 里**不存在** `key_id=k1`（而非"过了 7 天"）才可从 accepted 移除 `k1`。**验收标准：轮换前与轮换后各逐条 GET 全部历史 releaseNo 的 bundle，HTTP 200、无 422。** 缓存 key 不变，正常轮换不需清 Redis。
- 这与 `evidence/p1/production-readiness-20261202/signing/SIGNING-KEY-GOVERNANCE.md §3.3` 的"7 天窗口"不同：P1 支持按 releaseNo 直接读取任意历史 release，且无 DELETE 端点，因此时间不是退役条件，**引用计数为 0 才是**。该差异由 ADR-0005 记录。
- **泄露处置（有代价，不与轮换混同）**：① 立即把泄露 kid 从 accepted 移除并标记 revoked（此后该 kid 的 bundle 返回 422 `unknown_key`，这是主动拒绝，不是轮换事故）；② 用新 kid 启用主密钥；③ 受影响 release 二选一：新建等价 Release 并切 Pointer，或经主理人书面批准执行"密钥迁移"——按 bundle_key 覆盖 RustFS 对象里的 signature/key_id、同步更新 release 行、清对应 `bundle:*` 缓存，并留下 expand/migrate 审计记录；④ 审计泄露范围与暴露时长，明文永不进事故报告。禁止"直接改 env 重启"当作泄露处置。

#### 6.4.6 能力缝三角

| 能力 | 定义 | 实现 | 消费者 | 默认值 | 失败语义 |
|---|---|---|---|---|---|
| 签名密钥选择 | §6.4.2 的选钥规则 | `SigningKeyRing`（后端定名） | `BundleBuilder.build` / `verify` | active 必填、accepted 空 | 配置非法启动失败；未知 kid 422，不猜测 |

### 6.5 前端接入边界（Step 2 才做）

- [ ] 前端 `packages/schema` 保持即时校验职责，不因服务端校验而删除。（证据：`validateApplication` 仍在 `EditorDocument` 构造路径）
- [ ] 草稿适配器替换权威源：localStorage 降为离线缓存，权威写走 `PUT draft` 并带 `If-Match`。（证据：`project-storage.ts` 中出现 `If-Match`）
- [ ] 收到 `REVISION_CONFLICT` 时展示版本冲突 UI，**不自动覆盖**，用户选择后重发。（证据：前端错误处理分支含 `REVISION_CONFLICT`）
- [ ] `/:appId/workbench` 只从 Pointer 读，不提供版本回放路径。（证据：`runtime.entry` loader 调 `GET pointer`）

---

## 7. RustFS 能力探测清单

### 7.1 探测矩阵（启动时逐操作执行，每个 3s，总预算 15s）

| S3 操作 | P1 依赖 | 验证动作 | 不支持时 |
|---|---|---|---|
| `HeadBucket` | 必需 | 探测 bucket 存在 | 启动失败，日志指明 bucket |
| `CreateBucket` | 必需（若不存在） | 不存在则创建；无权限则失败 | 启动失败，不静默用别的 bucket |
| `PutObject` | 必需 | 写 `probe/{tenant_id}/{uuid}` | 启动失败 → 503 |
| `GetObject` | 必需 | 读回并比对 sha256 | 启动失败 → 503 |
| `HeadObject` | 必需 | 读 `Content-Length` | 启动失败 → 503 |
| `DeleteObject` | 必需 | 删除探测对象 | 启动失败 → 503 |
| 匿名 `GetObject` | 必需**拒绝** | 无签名请求应 403 | 匿名可读 → 启动失败（bucket 不是私有的，等同于数据裸奔） |
| `ListObjectsV2` | 可选 | 列 `probe/` 前缀 | 记 `unsupported`，GC 脚本标不可用，不阻断 |
| Multipart（Create/UploadPart/Complete/Abort） | 不依赖 | 探测并记录 | `unsupported`；bundle > 5MB 直接 413，不假装支持 |
| Presigned GET URL | 不依赖 | 探测并记录 | `unsupported`；P1 bundle 由 Java 代理读，不用直连 |
| Versioning | 不依赖 | 探测并记录 | `unsupported`；不可变靠内容寻址，不靠版本控制 |
| Lifecycle | 不依赖 | 探测并记录 | `unsupported`；P2 GC 前必须确认 |
| SSE（服务端加密） | 可选 | 探测并记录 | `unsupported` 不影响 P1 |

### 7.2 显式失败纪律

- [ ] 任一「必需」操作失败 → 进程启动即退出，日志 `RUSTFS_PROBE {"op":"PutObject","supported":false,"expected":"...","actual":"..."}`；**不自动换端口、不生成本地磁盘兜底、不生成默认凭证**。（证据：`S3CapabilityProbe` / `RUSTFS_PROBE`）
- [ ] 可选操作不支持只记录到 `GET /internal/storage/capabilities`，不写进健康检查通过项。（证据：`StorageProbeService`）
- [ ] 发布前检查 `PutObject`/`HeadObject` 仍可用，否则 503 `STORAGE_UNSUPPORTED` + `unsupportedOperations`。（证据：`ReleaseService`）
- [ ] 所有 S3 客户端调用设超时（连接 2s / 读取 3s），无无界重试；重试上限 2 次、指数退避。（证据：E11/E13）

---

## 8. 迁移与兼容

### 8.1 localStorage 草稿一次性上传

数据源（来自实际代码）：

| localStorage key | 内容 | P1 处置 |
|---|---|---|
| `dimlu.workbench.application.v1:<appId>` | `SavedProject{storageVersion:1,savedAt,schema,selection?}` | 一次性导入服务端；导入后保留为离线缓存 |
| `dimlu.workbench.applications.v1` | 应用目录 | 保留本地；P2 迁服务端 |
| `dimlu.workbench.layout.v2` | 布局偏好 | 保留本地，不迁 |
| `dimlu.workbench.imported.v1:<appId>` | tombstone（新增） | 记录 `importKey/serverVersion/importedAt`；存在即跳过导入 |

导入流程：

1. 用户首次进入 app 且服务端无草稿、本地有 `SavedProject` → 提示「上传本地草稿」，或用户主动点。
2. 客户端生成稳定的 `importKey`（UUID，写入 tombstone 后再发请求，保证重试 key 不变）。
3. `POST /draft/import` 带 `{savedAt, schema, localHash}`，`localHash = sha256(canonical(schema))`。
4. 服务端判定矩阵（**绝不自动覆盖**）：

| 服务端草稿 | 本地 hash | 结果 |
|---|---|---|
| 无 | 任意 | 创建 v1，200 `resolution:created`，写 tombstone |
| 有，`document_hash == localHash` | 相同 | 200 `resolution:noop`，写 tombstone |
| 有，`document_hash != localHash` | 不同 | 409 `REVISION_CONFLICT` + `serverVersion/serverHash/localHash`；UI 三选一：① 用本地覆盖（带 `If-Match` 重发 `PUT draft`）② 保留服务端（写 tombstone）③ 另存为新 app |
| tombstone 存在 | 任意 | 跳过导入，直接用服务端草稿 |

### 8.2 Expand → Migrate → Contract（data-migration.md §一）

- **Expand（P1）**：建 6 张新表；客户端继续写本地作缓存；导入端点上线。旧代码/旧行为在新库上不受影响。
- **Migrate（P1）**：首次进入时一次性导入；本地数据保留，不删。
- **Contract（P2，观察 ≥7 天一个完整编辑周期）**：确认无回滚需求后，单独一次发布停止把 localStorage 当恢复权威并清理 project key。**P1 不做 Contract，不删用户本地数据。**

### 8.3 DB 结构与初始化（P1 不引入迁移工具）

**为什么 P1 不做版本迁移**：6 张表全部新建、表结构尚未稳定，P1 的目标是打通发布闭环，字段必然随前后端联调调整。此时引入迁移工具只会不断产出 V2/V3 补丁，把「schema 变更」变成日常负担。主理人已拍板：**P1 用 `db/schema.sql` 手动初始化，等表结构稳定后再引入迁移工具。**

- [ ] `db/schema.sql` 包含 §3.3–§3.8 全部 6 张表的 `CREATE TABLE`（含约束与索引），只建表、不写业务逻辑。（证据：`db/schema.sql`）
- [ ] `db/schema.sql` 保持幂等：每条 `CREATE TABLE` / `CREATE INDEX` 带 `IF NOT EXISTS`；表顺序固定为 app → draft → revision → release → deployment_pointer → idempotency_key（外键依赖顺序）。（证据：`db/schema.sql` 表顺序注释）
- [ ] 上述幂等性与固定表顺序是**接口缝**：日后引入迁移工具时，把 `db/schema.sql` 原样转成第一条 `V1__init.sql` 即可，无需重写。（证据：本小节接口缝说明）
- [ ] `db/drop.sql` 显式写 `DROP TABLE ... IF EXISTS`，仅本地/测试环境清理用，生产禁用。（证据：`db/drop.sql`）
- [ ] 生产环境改表：P1 无迁移工具，变更走「备份 → 手工 DDL → 校验」并在此文件登记；旧代码在新库上跑不通就不许直接发。（证据：`data-migration.md §二` 判定表）
- [ ] P0-A `release.key_id` 变更登记（§6.4.4）：备份 → `ALTER TABLE release ADD COLUMN key_id text` → `UPDATE release SET key_id='legacy-v1' WHERE key_id IS NULL` → `ALTER TABLE release ALTER COLUMN key_id SET NOT NULL` → `CREATE INDEX idx_release_key ON release (tenant_id, key_id)` → 校验行数未变且 distinct key_id 均可验签。旧代码把缺字段的 bundle 视为 `legacy-v1` 时可读，满足 Expand→Migrate；Contract 本轮不做。（证据：本节登记、`release.key_id`）
- [ ] 备份恢复走 `scripts/restore/`（AC-25），不依赖迁移工具。（证据：`scripts/restore/`）

### 8.4 兼容策略

- URL：按 routing-plan，**不兼容旧链接**，无重定向层。
- API：v1 从第一天带版本；破坏性变更开 v2，v1 至少维护 6 个月。
- 数据：bundle `irFormat` 字段保证 P3 升级后 P1 的 bundle 仍可被识别（P1 产物不重写，P3 只产新 bundle）。

### 8.5 本地环境搭建（P1：启动 PostgreSQL 后手动执行 schema.sql）

1. 起基础设施：`docker compose up -d postgres redis rustfs`（RustFS 探测见 §7；编排文件由 Step 1 产出）。
2. **手动初始化数据库**：`psql -h 127.0.0.1 -U dimlu -d dimlu -f db/schema.sql`。脚本幂等，可重复执行；建表顺序 app → draft → revision → release → deployment_pointer → idempotency_key。
3. 校验建表结果：`psql ... -c '\dt'`，确认 6 张表 + 全部索引/唯一约束存在；核对 §3 字段定义。
4. 配置 env：`DIMLU_P1_TENANT_ID` / `DIMLU_P1_USER_ID` / PG / Redis / RustFS 凭据（缺失即启动失败，§1.3、AC-17）；参考 `docs/setup-env.md`。
5. 启动后端：`mvn spring-boot:run`，观察 `RUSTFS_PROBE` 全部 `supported:true`（AC-18）。
6. 清理（仅本地/测试）：`psql ... -f db/drop.sql`，然后重跑第 2 步恢复空库。

> 注意：Step 1 的端到端验证（§11）从空库开始，务必先跑第 2 步再走 curl 链，否则表不存在报 `NOT_FOUND`/500。

### 8.6 浏览器兼容矩阵与明确不支持声明（N4b）

**依据**：`evidence/p1/final-20261202/GO-NOGO.md:51` 的 GO 前置条件「兼容 A/B/C 三档锁定并有真机证据或明确不支持声明」；现状盘点见 `outputs/n4-compat-matrix-availability.md`。此前任何契约都未定义 A/B/C 字母与设备/版本的映射（GO-NOGO.md:36 明写"未在 Spec 锁定"）；**本轮按主理人 2026-12-12 指令首次锁定映射**，不是追认历史约定。

| 档位 | 环境 | 本轮结论 | 证据与边界 |
|---|---|---|---|
| A | iOS Safari（iPhone/iPad 真机 Safari） | **明确不支持 / 未验证** | 本机无 iOS 真机、无 WebKit 引擎、无 `xcrun`；桌面 Chrome/CEF 不得冒充（`outputs/n4-compat-matrix-availability.md:69,79,93`） |
| B | 微信 X5（安卓微信内置 WebView） | **明确不支持 / 未验证** | 无安卓微信 X5、无 `adb`/Android SDK；桌面微信 ≠ X5（同上 `:80,94`） |
| C | 低端安卓（低端机型 + 安卓 WebView） | **明确不支持 / 未验证** | 无安卓设备/模拟器（同上 `:77-78,95`） |
| 桌面基线（非 A/B/C） | Chrome 158.0.8127.108、Edge 159.0.4402.55 | **实测支持**（Chromium 桌面） | 可执行文件与版本实测（同上 `:55-56,91-92`）；历史真实 Chrome 六步发布链 PASS |

- 声明口径：**「明确不支持/未验证」是该档的结论，不是兼容通过，也不是测试通过**；它满足 GO-NOGO.md:51 的字面要求，但不改变该裁决的 NO-GO 状态，QA 仍需在条件满足后复跑改判。
- 桌面基线的实测结果**不得外推**到 A/B/C 任何一档；无 browserslist 配置时，构建产物不对这三档作兼容承诺。
- 解除条件：各档锁定具体 OS/浏览器/内核版本 + 真机（或配置明确的模拟器）证据，或主理人逐档签署继续"不支持"；任一解除都需回到本表更新并交 QA 复验。

---

## 9. 验收标准（EARS 格式，每条带编号与证据）

> 句式： ubiquitous「系统应…」/ event「当…时，系统应…」/ state「在…状态下，系统应…」/ unwanted「若…则系统应…」/ optional「若具备…，则系统应…」

- [ ] **AC-01**（ubiquitous）系统应提供 `POST /api/v1/apps` 创建 app，并拒绝保留字 appId。（证据：`POST /api/v1/apps`、`ReservedAppKey`）
- [ ] **AC-02**（event）当 `PUT draft` 成功时，系统应递增 `draft.version`、更新 `document_hash` 并返回 `ETag: "v<n>"`。（证据：`draft.version`、`If-Match`）
- [ ] **AC-03**（unwanted）若 `If-Match` 与当前 `draft.version` 不符，则系统应返回 409 `REVISION_CONFLICT` + `currentVersion`，且 `document` 逐字节不变。（证据：`REVISION_CONFLICT`）
- [ ] **AC-04**（unwanted）若 schema 不符 `application.v0.1.json`，则系统应返回 422 `VALIDATION_FAILED` + 带 JSON Pointer 的 `issues`，且不落库。（证据：`VALIDATION_FAILED`、`issues`）
- [ ] **AC-05**（state）在 app 无草稿的状态下，`GET draft` 应返回 404 `NOT_FOUND`，不返回空草稿。（证据：`GET /api/v1/apps/{appId}/draft`）
- [ ] **AC-06**（event）当创建 Revision 时，系统应在同一事务内分配 `revision_no` 并冻结 `revision.document`，此后任何路径都无法修改它。（证据：`app.revision_seq`、`revision.document`）
- [ ] **AC-07**（unwanted）若同一 `(app, draft, draftVersion)` 重复创建 Revision，则系统应返回同一 `revisionId`，不产生第二条。（证据：`UNIQUE (tenant_id, app_id, draft_id, draft_version)`）
- [ ] **AC-08**（event）当创建 Release 时，系统应先把内容寻址 bundle 写入 RustFS 并通过 `HeadObject` 取回 `bundle_size`，再提交 `release` 行。（证据：`release.bundle_key`、`bundle_size`）
- [ ] **AC-09**（event）当相同 `Idempotency-Key` + 相同 `request_hash` 重放 `POST releases` 时，系统应返回首次的 release（201），不新建。（证据：`idempotency_key`、`request_hash`）
- [ ] **AC-10**（unwanted）若相同 `Idempotency-Key` 但 `request_hash` 不同，则系统应返回 409 `REVISION_CONFLICT`，不新建。（证据：`REVISION_CONFLICT`）
- [ ] **AC-11**（ubiquitous）系统应保证 `bundle_key = sha256(canonical(bundle 去掉 signature))`，且读取时校验签名与 `schemaHash`；任一不符返回 422，不渲染。（证据：`CanonicalJson`、`signature`）
- [ ] **AC-12**（state）在任意时刻，每个 app 应至多有一条 `deleted_at IS NULL` 的 `deployment_pointer`。（证据：`UNIQUE (tenant_id, app_id) WHERE deleted_at IS NULL`）
- [ ] **AC-13**（unwanted）若 `POST pointer` 的 `expectedVersion` 与当前不符，则系统应返回 409 `REVISION_CONFLICT` + `currentVersion`，指针不变。（证据：`deployment_pointer.version`）
- [ ] **AC-14**（event）当 `POST pointer` 的 `releaseId` 等于当前生效 release 时，系统应返回 200 且不递增 `version`。（证据：`PointerService`）
- [ ] **AC-15**（event）当打开 `/:appId/workbench` 时，系统应依次解析 Pointer → Release → bundle，渲染出的 `document_hash` 与当时 `revision.schema_hash` 完全一致。（证据：`GET /api/v1/apps/{appId}/releases/{releaseNo}/bundle`、`runtime.entry`）
- [ ] **AC-16**（ubiquitous）系统应在每条查询中注入 `tenant_id`；用 A 租户上下文访问 B 租户资源应返回 404 `NOT_FOUND`。（证据：`TenantInterceptor`、`tenant_id`）
- [ ] **AC-17**（unwanted）若环境变量 `DIMLU_P1_TENANT_ID` 或 `DIMLU_P1_USER_ID` 缺失，则系统应启动失败并指名字段，不生成默认值。（证据：`application.yml` 校验、E18）
- [ ] **AC-18**（unwanted）若 RustFS `PutObject` / `GetObject` / `HeadObject` 任一必需操作不支持，则系统应启动失败并输出 `RUSTFS_PROBE` 指明操作；可选操作不支持仅记录，不阻断。（证据：`S3CapabilityProbe`、`GET /internal/storage/capabilities`）
- [ ] **AC-19**（unwanted）若匿名（无签名）请求能读到 bucket 对象，则系统应判定探测失败并拒绝启动。（证据：匿名 `GetObject` 探测）
- [ ] **AC-20**（event）当本地草稿与服务端草稿 hash 不同时，`POST draft/import` 应返回 409 + `serverVersion/serverHash/localHash`，且服务端草稿逐字节不变。（证据：`REVISION_CONFLICT`、`draft.import`）
- [ ] **AC-21**（event）当导入请求带已存在的 tombstone 时，系统应返回 200 `resolution:noop`，不产生新版本。（证据：`dimlu.workbench.imported.v1:`）
- [ ] **AC-22**（optional；P1 N/A）若 `compile.mode=node`，则 `CompileGatePort` 应切到 `POST /internal/compile`，端点与前端代码无需改动。（证据：`NodeCompileGate`、`CompileGatePort`）
- [ ] **AC-23**（ubiquitous）系统应保证所有外部调用有超时，PG ≤3s、RustFS ≤3s、compile ≤3s，且无无界重试。（证据：E11/E13）
- [ ] **AC-24**（ubiquitous）所有新增源码应单文件 ≤300 行、无反向分层依赖、无 emoji 功能图标、只用 `lucide-react` 一套图标库。（证据：G03/G04/G01/G08）
- [ ] **AC-25**（event）在交付前，系统应完成一次备份恢复演练：从基础备份 + WAL 还原后，§11 端到端全绿。（证据：`scripts/restore/`、B02/B03/B07）
- [ ] **AC-26**（ubiquitous）工程门禁 P0 应零命中；`gates_engineering.py --min-sev P0` 退出码 0。（证据：`gates_engineering.py`）
- [ ] **AC-27**（ubiquitous）系统应在新 release 的 bundle 与 release 行同时写入同一 `key_id`，且 `bundle_key` 仍等于 `sha256(canonical(bundle 去掉 signature 与 key_id))`，既有 bundle_key 值不因本次改造变化。（证据：`release.key_id`、`bundle.key_id`、`bundleKey`）
- [ ] **AC-28**（event）当把 active kid 从 `k1` 轮换到 `k2`（`k1` 留在 accepted）时，系统应用 `k2` 签发新 release，且轮换前与轮换后各逐条读取全部历史 releaseNo 的 bundle 均 HTTP 200、零 422。（证据：`DIMLU_P1_SIGNING_ACTIVE_KID`、`DIMLU_P1_SIGNING_ACCEPTED_KEYS`、`/api/v1/apps/{appId}/releases/{releaseNo}/bundle`）
- [ ] **AC-29**（unwanted）若 bundle 的 `key_id` 未知或与 release 行不一致，则系统应返回 422 `VALIDATION_FAILED` + `/key_id` issue（`unknown_key` / `mismatch`），不遍历候选密钥、不渲染、不重试。（证据：`/key_id`、`unknown_key`、`constantEquals`）
- [ ] **AC-30**（unwanted）若任一非删除 release 的 `key_id` 不在 `{active} ∪ accepted` 内，或 active/accepted 配置非法、密钥材料不足 32 字节，则系统应启动失败并指名字段名（不回显密钥）。（证据：`DIMLU_P1_SIGNING_ACCEPTED_KEYS`、`idx_release_key`、E18/E28）
- [ ] **AC-31**（state）在 A/B/C 档位未取得真机证据的状态下，Spec §8.6 应给出 iOS Safari / 微信 X5 / 低端安卓「明确不支持/未验证」声明，且桌面 Chrome 158 / Edge 159 的实测结果不得外推。（证据：`P1-SPEC.md §8.6`、`outputs/n4-compat-matrix-availability.md`、`GO-NOGO.md:51`）

---

## 10. 分两步实施顺序（每步带验收点）

### Step 1 — 纯后端能跑通 API（前端零改动）

范围：Spring Boot 骨架 + Spring Cloud BOM（版本锁定）+ MyBatis-Plus + `db/schema.sql` / `db/drop.sql` 手动建表（6 张表，P1 无迁移工具）+ 11 条 API + 2 条内部端点 + `StructuralCompileGate` + `S3CapabilityProbe` + Redis bundle 缓存 + TenantInterceptor + fail-fast 配置 + JUnit/Testcontainers 测试 + 门禁脚本首次基线。

**验收点**：

1. 用 curl 从空库走完整链：`POST apps` → `PUT draft`（带 `If-Match`）→ `GET draft` → `POST revisions` → `POST releases`（带 `Idempotency-Key`）→ `POST pointer` → `GET bundle`；返回体符合 §4.2。
2. 冲突三连测：过期 `If-Match` → 409；重复 `Idempotency-Key` 同体 → 同一 release；异体 → 409。
3. 越权测试：切 context 到另一 tenant，所有端点返回 404。
4. RustFS 故意关掉一个必需操作 → 启动失败且日志指名操作；打开后启动成功。
5. `mvn test` 全绿；`gates_engineering.py --min-sev P0` 退出码 0；`spec_check` 证据命中率 ≥80%。
6. **门禁基线必须先建**：Step 1 开工第一天复制 `templates/gates/*` 到 `scripts/gates/` 并跑 `verify.py --phase 3` 出首次基线；没有基线不许开工。

### Step 2 — 前端接入（后端契约不变）

范围：typed API client（从 §4.2 生成）；草稿适配器权威源切换（`If-Match`、自动保存 2–5s 防抖 + 30s 兜底）；冲突 UI；一次性导入 UI 与三选一；`/:appId/workbench` loader 从 Pointer 读 bundle；`Cache-Control` 落地。

**验收点**：

1. 清空浏览器存储 → 搭一页 → 自动保存 → 发布 → 打开 `/:appId/workbench` → 看到的页面与发布时 `schema_hash` 一致。
2. 发布后再改草稿并保存，workbench **仍显示旧版**；再发布并切 Pointer 后才显示新版。
3. 两个 tab 同时保存 → 一个成功、一个收到 `REVISION_CONFLICT` 并弹冲突 UI，无静默覆盖。
4. 有本地旧草稿时首次进入 → 提示上传；制造 hash 冲突 → 三选项都可用且不自动覆盖。
5. 两 tab 打开不同 app 深链交替刷新不串台；`workbench` 深链刷新可恢复。
6. `npm run typecheck && npm run build && npm test` 全绿；`verify.py --phase 4` 全绿（P0 零命中）。

**Step 2 依赖提示（不属本 Spec 决策，交由主理人协调）**：`/:appId/workbench` 依赖 routing-plan 的 appId 前置路由。若路由改造尚未完成，Step 2 用临时静态挂载 `/:appId/workbench` 承载 loader，路由表改造并行推进；不得因此把版本回放塞进运行时路由。

---

## 11. 端到端验证（规格收尾即验收）

### 11.1 真实后端 API 端到端（含 D-01 / AC-03）

先在 `dimlu-core/` 按 [后端 README 的本地启动 1–4 步](../../dimlu-core/README.md#本地启动) 启动基础设施、手动执行 `db/schema.sql`、配置环境变量，并在独立终端保持后端运行。确认必需的 RustFS 探测均通过。再从**仓库根目录**执行下面的 Bash 代码块（只需 Python 3 标准库）。默认连接 `http://127.0.0.1:8080`；若后端改用了端口，先在验收终端 `export DIMLU_E2E_BASE=http://127.0.0.1:18080`（示例）。仅在测试环境运行：脚本新建唯一 app，不清空数据库，不启动或停止服务。

```bash
python3 -E - <<'PY'
import json
import os
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen
from uuid import UUID, uuid4

base = os.environ.get('DIMLU_E2E_BASE', 'http://127.0.0.1:8080').rstrip('/')


def call(method, path, expected, body=None, **headers):
    if body is not None:
        headers['Content-Type'] = 'application/json'
    data = None if body is None else json.dumps(body).encode('utf-8')
    request = Request(base + path, data=data, headers=headers, method=method)
    try:
        response = urlopen(request, timeout=10)
    except HTTPError as error:
        response = error
    with response:
        result = json.load(response)
        assert response.status == expected, (method, path, expected, response.status, result)
        etag = response.headers.get('ETag')  # 保留响应头里的引号
        if expected < 400:
            assert result['code'] == 0, result
        print(f'{method} {path} -> {response.status} ETag={etag!r} code={result["code"]}')
        return result, etag


v1 = json.loads(Path('dimlu-core/src/test/resources/fixtures/page-one.json').read_text(encoding='utf-8'))
v2_body = json.loads(Path('evidence/p1/draft-two.json').read_text(encoding='utf-8'))
v2 = v2_body['schema']  # 此 fixture 已有 {"schema": ...} 外层，不重复包裹
assert v1 != v2

health, _ = call('GET', '/internal/health', 200)
assert health['data']['rustfsProbe'] is True, health
app_key = 'p1-e2e-' + uuid4().hex
app, _ = call('POST', '/api/v1/apps', 201, {'appKey': app_key, 'title': 'P1 E2E'})
assert app['data']['appKey'] == app_key, app
app_id = str(UUID(app['data']['appId']))
path = f'/api/v1/apps/{app_id}'
draft = path + '/draft'

# 1. 首次存 v1，记录真实响应 ETag，不能手工重造后续 If-Match。
first, etag_v1 = call('PUT', draft, 200, {'schema': v1}, **{'If-Match': '"v1"'})
assert first['data']['version'] == 1 and etag_v1 == '"v1"', (first, etag_v1)
hash_v1 = first['data']['documentHash']

# 2. 冻结 v1、发布并首次激活；Revision UUID、Release UUID 与 releaseNo 分别取实际响应。
revision, _ = call('POST', path + '/revisions', 201, {'draftVersion': first['data']['version']})
assert revision['data']['schemaHash'] == hash_v1, revision
revision_id = str(UUID(revision['data']['revisionId']))
release_body = {'revisionId': revision_id}
release_headers = {'Idempotency-Key': app_key}
release, _ = call('POST', path + '/releases', 201, release_body, **release_headers)
replay, _ = call('POST', path + '/releases', 201, release_body, **release_headers)
assert replay['data'] == release['data'], replay
release_id = str(UUID(release['data']['releaseId']))
release_no = release['data']['releaseNo']
missing, _ = call('GET', path + '/pointer', 404)
assert missing['code'] == 'NOT_FOUND', missing
pointer, _ = call('POST', path + '/pointer', 200,
                  {'releaseId': release_id, 'expectedVersion': 1})
assert pointer['data']['version'] == 1, pointer
assert (pointer['data']['releaseId'], pointer['data']['releaseNo']) == (release_id, release_no), pointer

# 3. 用实际 ETag v1 成功保存不同内容为 v2；v1 此时才成为旧 ETag。
second, etag_v2 = call('PUT', draft, 200, v2_body, **{'If-Match': etag_v1})
assert second['data']['version'] == 2 and etag_v2 == '"v2"', (second, etag_v2)
hash_v2 = second['data']['documentHash']
assert hash_v2 != hash_v1
before, _ = call('GET', draft, 200)

# 4. 原样重放 v1 ETag，尝试写回 v1；断言 409 和服务端草稿未被覆盖。
conflict, _ = call('PUT', draft, 409, {'schema': v1}, **{'If-Match': etag_v1})
assert conflict['code'] == 'REVISION_CONFLICT' and conflict['data']['currentVersion'] == 2, conflict
print(f'REVISION_CONFLICT currentVersion={conflict["data"]["currentVersion"]}')
after, current_etag = call('GET', draft, 200)
assert current_etag == etag_v2, current_etag
assert after['data'] == before['data'], (before, after)
assert after['data']['version'] == 2 and after['data']['documentHash'] == hash_v2, after
assert after['data']['schema'] == v2, after

# 5. 存草稿 v2 并未发布：激活 Pointer 与 bundle 仍然精确指向 v1。
active, _ = call('GET', path + '/pointer', 200)
assert (active['data']['releaseId'], active['data']['releaseNo'], active['data']['version']) == (release_id, release_no, 1), active
bundle, _ = call('GET', f'/api/v1/apps/{app_id}/releases/{active["data"]["releaseNo"]}/bundle', 200)
assert bundle['data']['bundle']['schemaHash'] == hash_v1, bundle
assert bundle['data']['bundle']['ir'] == v1, bundle
print(f'PASS: appKey={app_key} appId={app_id} revisionId={revision_id} releaseId={release_id} releaseNo={release_no}')
PY
```

### 11.2 浏览器验收（独立于 API 脚本）

1. 前端走实际后端，不用 mock；在编辑器为一个测试应用搭一页并放入可见文字 `P1 V1`。浏览器 `/:appId/...` 中的路由段使用 `appKey`；前端适配层以应用元数据的 `{appKey, appId}` 成对建立并恢复映射，REST 路径中的 `{appId}` 只传 UUID。不能直接把路由键当 UUID，也不为此更改或增加 API。
2. 保存 V1 并完成 Revision → Release → Pointer。打开 `/<appKey>/workbench` 并刷新；应显示 `P1 V1`。在浏览器网络面板核对请求里的 app UUID、Pointer 返回的 `releaseNo` 与实际读取的 bundle 一致。
3. 在编辑器把文字改为 `P1 V2` 并保存但不发布；刷新 workbench 仍只显示 `P1 V1`。再发布 V2 并切 Pointer，刷新后才显示 `P1 V2`。workbench 不以本地草稿兜底；API 脚本通过不能代替此浏览器验收。

完成定义（DoD）：§11.1 与 §11.2 均通过 + §9 AC-01…AC-26 全通过（主理人 2026-12-02 签署例外：AC-22 为条件句，P1 默认 `compile.mode=structural`，前件不成立，故 AC-22 对 P1 记 N/A 并移至 P3，不作为 P1 未通过项）+ 工程门禁 P0 零命中 + 证据命中率 ≥80%。**AC-25 是交付硬门禁**：按 §3.9 用 `scripts/restore/` 在隔离环境完成备份恢复演练并记录 RPO ≤ 5 分钟、RTO ≤ 30 分钟的验证证据；未跑或未达标均不得判 P1 通过。暴露的问题沉淀为回归用例并回写本 Spec（活规格）。

---

## 附录 A 门禁映射（规范怎么说 → 代码里搜什么 → 跑哪条命令）

| 规则 | 落地位置 | 门禁 / 命令 |
|---|---|---|
| 入口参数校验（结构校验） | `StructuralCompileGate` + draft-07 schema | E01 / `gates_engineering.py E01` |
| SQL 参数化 | 全部 XML mapper 用 `#{}`，禁止 `${}` | E02 |
| 无浮点金额 | P1 无金额；表注释声明 | E03 |
| 多写同事务 | §5.3 三处事务边界 | E04 |
| 外部调用超时 | §4.1 预算表 / S3 超时 | E11 |
| 静默吞异常 | 全局异常处理器，禁止空 catch | E06 |
| 硬编码密钥 | env 校验，缺失启动失败 | E07/E18/E28 |
| 路由鉴权 | P1 内网无认证（显式风险）；TenantInterceptor 兜底 | E08/E09 |
| 越权 IDOR | 复合唯一键 + 拦截器 + AC-16 | E09 |
| 幂等键 | `idempotency_key` + 三处幂等语义 | E15 |
| 外键索引 | 所有 `*_id` 有索引 + 复合 FK | E17 |
| 破坏性结构变更回滚 | `db/drop.sql`（本地/测试）；生产走备份 + `scripts/restore/` | E19 |
| 单文件行数 / 分层方向 | §2.1 | G03/G04 |
| 孤儿能力 | `capability` 只留接口 | G12 |
| 改动范围 | 单步只动本步声明的文件 | G15 |
| emoji / 图标混用 | 锁 `lucide-react` | G01/G08 |

命令（项目根执行）：

```bash
python3 scripts/gates/verify.py --phase 3     # Step 1 开工首日建基线
python3 scripts/gates/gates_engineering.py --min-sev P0
python3 scripts/gates/spec_check.py           # 证据命中率 ≥80%
```

## 附录 B 关键术语（三行制：人话 / 决定 / 代价）

```
[术语] tenant_id
[人话] 一行数据属于哪家公司，谁都不能看别人的
[决定] 每张表第一列；拦截器强制注入；复合唯一键与复合外键都带它
[代价] 中：P1 就要铺全，后补要改所有表和查询

[术语] CompiledBundle
[人话] 发布时拍下的一张不可改的页面快照，带防伪签名
[决定] 内容寻址存 RustFS；PG 只存指针；P1 ir 直通 ApplicationSchema
[代价] 中：P3 换 IR 格式要新增 bundle，不重写旧 bundle

[术语] Pointer
[人话] 告诉大家「现在正式版是哪一版」的那个路牌
[决定] 每 app 唯一一行；乐观锁切换；workbench 只认它
[代价] 低：路牌挪一下就换版，但并发切要有版本号

[术语] 幂等键
[人话] 同一次操作点两次，只算一次
[决定] release.create / draft.import 用 Idempotency-Key + 唯一键；pointer 用同目标短路
[代价] 低：多一张表和一个 Header，换掉的是重复发布事故

[术语] 乐观锁 (version)
[人话] 两个人同时改，后交的会被拦下来重交，不是悄悄盖掉
[决定] draft.version / pointer.version CAS；冲突 409 + currentVersion
[代价] 低：前端要处理一次冲突 UI

[术语] 内容寻址
[人话] 文件的名字就是它内容的指纹，内容变了名字必变
[决定] bundle_key = sha256(canonical(bundle 去签名))；签名防篡改
[代价] 中：canonical 规则必须前后端一致，靠 golden fixture 对拍

[术语] Expand → Migrate → Contract
[人话] 先加新的、再搬数据、观察够了才删旧的
[决定] P1 只做 Expand + Migrate；Contract 推迟到 P2，P1 不删用户本地数据
[代价] 低：多留一个 tombstone，换的是可回滚

[术语] StructuralCompileGate
[人话] 服务端只看「这张表长得对不对」，不重新算它的意思
[决定] 复用导出的 draft-07 schema；P3 换 Node compiler，前端零改动
[代价] 低：P1 门禁比 P3 弱，这是明示的 P1 限制
```

---

## 实现注记（后端，2026-11-29，贝洛奇）

> 本节仅记录实现取舍与环境事实，**不修改上文任何契约字段**（端点、字段、错误码、幂等/乐观锁语义）。

### 1. 版本锚定落地
- Spring Cloud BOM 开工首日（2026-12-12）锁定为 `2024.0.3`（与 Spring Boot 3.4.13 对齐，已验证 GA），同日依赖治理轮次 `13a8847` 升级并锁定为 `2025.0.3` / Boot `3.5.14` / Tomcat `10.1.59`；权威决策与演进史见 `ADR-0007-spring-cloud-bom-lock.md`（原「待补 ADR-0005」引用已作废：0005 用于签名密钥治理）。
- MyBatis-Plus 3.5.14 将 JSqlParser 拦截器拆到独立 artifact，故 `pom.xml` 额外引入
  `mybatis-plus-jsqlparser:3.5.14`（同版本，租户拦截器 `TenantLineInnerInterceptor` 所在）。

### 2. 序号分配实现（§5.2 语义等价）
- `UPDATE ... RETURNING` 在 JSqlParser 解析与租户注入组合下有兼容风险，
  改为同事务 `SELECT revision_seq/release_seq ... FOR UPDATE` + `UPDATE ... SET seq=?`，
  语义等价（行锁 + 单调递增 + 同事务），且规避解析风险。证据：`AppMapper.xml` 的 `lockRevisionSeq` / `writeRevisionSeq`。

### 3. Release 事务边界（§5.3）
- RustFS 写入由 `ReleaseService` 在事务外先做；PG 三写（INSERT idem + 序号 + INSERT release）
  抽到 `ReleaseCommitter.commit()` 一个 `@Transactional` 方法，保证边界清晰；
  PG 失败留孤儿 blob 由 `scripts/restore/gc-orphan-bundles.sh` 清理。

### 4. 错误流 ETag 语义澄清（§11.1 步骤 3–4）
- 契约 §4.2/§5.2 定义首次 PUT 建 v1 且返回 `ETag: "v1"`。若随后没有成功保存推进版本，
  再次用 `If-Match: "v1"` 属于**合法 CAS**（当前版本就是 v1），不会返回 409。
- §11.1 先用当前 ETag 推进到 v2，再原样重放旧 ETag v1，断言 `REVISION_CONFLICT`、`currentVersion=2` 以及草稿仍为 v2。

### 5. $defs 校验说明（§6.1）
- networknt 1.5.9 对 draft-07 中 `$defs` 打印 "Unknown keyword" 警告，但 `$ref: #/$defs/...`
  仍按 JSON Pointer 正常解析，实测合法 fixture 通过、篡改 `schemaVersion` 返回 422（见 `StructuralValidatorTest`）。
  若后续 schema 迁移到 `definitions` 或 2019-09，需同步调整 `SpecVersion`。

### 6. 测试策略
- `mvn test` 13 用例：核心链路用真实 service + 内存端口假实现（不依赖 PG/RustFS），
  另有 `@SpringBootTest` 上下文装配冒烟测试验证 Bean 无冲突、依赖方向正确。
- 真实 PG + RustFS 端到端需 `docker compose up -d` 后按 `README.md` §5 跑 curl 链（本环境 Docker 可用，已在交付前尝试）。

### 7. 端到端实测修正（2026-11-29 交付前）
- **能力探测首启修复**：桶不存在时 `HeadBucket` 首次为 false，创建桶后必须重探 HeadBucket，
  否则首启因"必需操作 HeadBucket 不支持"误判退出。已修复 `S3CapabilityProbe`，复测启动稳定，
  7 项必需能力全 true（Lifecycle/SSE 为可选 false）。
- **UUID 参数绑定**：`@TableId` 字段上的 `@TableField(typeHandler=...)` 会被 MP 忽略并告警；
  改为把 `UuidTypeHandler` 放入独立包并在 `application.yml` 全局注册（JsonbTypeHandler 仍按字段显式引用，
  避免全局 String 被当 jsonb）。
- **实测链路**：`docker compose up -d` → `psql -f db/schema.sql` → 启动 JAR（18080，8080 被无关进程占用）
  → 建 app / 存草稿 v1 / Revision / Release(幂等键) / Pointer 切换 / 读 bundle 全部 200；
  同幂等键异体重放返回 409 REVISION_CONFLICT；PG 六表有行、RustFS 有 bundle 对象。

### 8. D-01 修复（2026-11-30，QA 验收 P0）
- **缺陷**：PUT/GET draft 的 ETag 输出为裸值 `v1`，违反 AC-02/§4.2 #3/§4.1 要求的 `"v1"`；
  当时的 §11 示例把抽出的 ETag 原样回传时，`parseIfMatch`（当时只认带引号）返回 400 而非 CAS 结果。
- **修复**：`DraftService.etag(long)` 作为输出侧唯一实现输出 RFC7232 带引号 `"vN"`，PUT/GET 均调用它
  （`DraftController` 第 50/66 行）；`parseIfMatch` 同时接受带引号规范形式与裸值（向后兼容），
  非法值仍 400。回归测试 `DraftEtagTest` 6 例覆盖：输出带引号、quoted/bare 解析、PUT/GET 头、
  匹配 200、过期 409 + currentVersion。
- **复测**：`ETag: "v2"`（cat -A 可见引号）；抽出的 ETag 原样回传不再 400。
- **旧版验收示例为何未触发 409**：QA 复现脚本用 `If-Match: "v2"` 先推进到 v3 再抽取该响应的
  ETag `"v3"`，因此回传时 v3 正是当前版本，按 §5.2「版本匹配 → 更新」应返回 200（非 409）。
  真正的过期 ETag（先存 v1 → 推进到 v2 → 再用 v1）实测返回 409 `REVISION_CONFLICT` + `currentVersion=2`。
  当前 §11.1 步骤 3–4 已修正验收构造，不改动契约的 CAS 语义。
