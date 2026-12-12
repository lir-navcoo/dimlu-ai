# ADR-0006: workbench 应用目录复用 app 表扩展（不建新表）与前端编排一次性迁移

- 状态：已接受（主理人 2026-12-12 签字；P2-SPEC §12 四项取舍全部按倾向签定，契约锁定）
- 日期：2026-12-12
- 决策者：首席架构师（数据模型与 API 契约）
- 适用范围：workbench 应用目录的服务端数据模型、目录 CRUD API、本地目录迁移策略
- 契约文件：`docs/specs/P2-SPEC.md`（端点与字段以该文件为唯一签发处）

**一句话结论：应用目录不建新表——复用 `app` 表并补一个 `version` 乐观锁列；迁移走前端编排的一次性幂等导入（复用 `POST /apps` + `POST /draft/import`），不做双写、不新增后端迁移端点。**

## 背景

P1-SPEC §8.1 明确 `dimlu.workbench.applications.v1` 应用目录「保留本地、P2 迁服务端」。P2 批次 1 要求给出：目录的服务端形态、目录 CRUD + `GET /releases` 分页列表 API、存量本地数据迁移策略。

现状（实际代码盘点，见 P2-SPEC §1）：

1. 本地目录 record 只有「有序 id 列表 + 每设备 activeAppId」；条目 title/pageCount 实时从项目 schema 派生；无图标、无最后打开时间、无自定义排序。它不是条目数据库，是设备侧视图。
2. P1 `app` 表已有 `app_key/title/status/revision_seq/release_seq/deleted_at` 与 `UNIQUE(tenant_id, app_key) WHERE deleted_at IS NULL`——目录条目需要的字段几乎全在，唯一缺多设备并发改名防覆盖的乐观锁。
3. P1 已有 `POST /draft/import`（Idempotency-Key + tombstone + 三选一冲突）与前端 `AppIdentityStore`（appKey→UUID）先例。

## 决定

### 1. 复用 app 表，不建新表

- 目录条目与 app 行是同一实体（应用元数据）的两个视图，不是第二个实体。新表将制造「目录条目 ↔ app 行」挂接一致性问题（孤儿条目、双写漂移），正是 P1 §5.4 禁止「跨 app 复用」要防的错。
- 唯一 schema 变更：`ALTER TABLE app ADD COLUMN version bigint NOT NULL DEFAULT 1`（Expand，手动 DDL + 登记，P1 无迁移工具的拍板仍有效）。
- 明确不加 `last_opened_at / sort_order / icon / page_count 冗余列`：本地无此数据、无消费者（缝表纪律）；pageCount 实时从 draft jsonb 推导，规模 < 千级，join 成本可忽略。
- 软删除沿用 `deleted_at`：`DELETE /api/v1/apps/{appId}` 置 app 与 deployment_pointer 的 `deleted_at`（同事务，E04）；draft/revision/release/bundle 不删（历史不可变）。

### 2. API：列表 / 改名 / 删除 / releases 分页，错误码零新增

- `GET /api/v1/apps`（分页 + `appKey` 精确过滤）、`PATCH /api/v1/apps/{appId}`（只改 title）、`DELETE /api/v1/apps/{appId}`、`GET /api/v1/apps/{appId}/releases`。
- 分页沿用 P1-SPEC:339 已签发契约：`limit` 默认 20、上限 100、越界 400 显式失败，响应统一 `{items,total,page,limit,hasMore}`。
- 多设备并发改名防覆盖：**沿用 P1 If-Match/ETag 乐观锁先例**（`app.version` CAS，冲突 409 + `currentVersion`），不发明新机制。
- `app_key` 不可改（无端点）：app_key 是 URL 第一段身份，改 key = 换深链；换身份走「新建 app + draft/import」。
- activeAppId 是每设备偏好，留本地（新键 `dimlu.workbench.active-app.v1`），不迁服务端。

### 3. 迁移：前端编排、一次性 + 幂等重入、不做双写

- 逐条执行：`GET /apps?appKey=<派生 key>` 未命中 → `POST /apps`（命中或 400 duplicate → 采用既有身份，并发自愈）→ `POST /draft/import`（409 走既有三选一，绝不自动覆盖）。
- appKey 确定性派生：schema.id 合规直接用；遗留脏 id 用 `app-<sha256(schema.id) 前 8 hex>`，保证重试/并发同 key 可自愈。
- 每条成功写 tombstone `dimlu.workbench.directory.imported.v1:<localId>`；单条失败不阻塞其余；Migrate 阶段本地目录与项目 localStorage 字节不动，前端 `directoryRemote` 开关关掉即零损失回退。
- Contract（本地目录停止权威、写整体 tombstone）在观察 ≥7 天一个完整编辑周期后**单独发布**，本批不执行。

## 后果

- **代价（正面）**：一张 DDL（一列）即完成数据模型扩展；无挂接表、无双写漂移；迁移复用已验收的幂等导入链，后端只新增 4 个只读/轻写端点。
- **代价（负面/限制，均显式登记）**：
  1. 目录列表 `pageCount` 是 join 推导——目录规模进入万级或 draft 变大时需反规范化，届时回 P2-SPEC 改契约。
  2. 多用户时 `pageCount` 语义 =「当前用户草稿页数」，多用户模型进入前必须回本文件重定义。
  3. 「至少保留一个应用」不再被服务端强制，UI 需处理空目录态。
  4. `app_key` 不可改：真要换 URL 身份需手动搬数据。
  5. `GET /releases` 本批无 UI 消费者（P4 列表页前置契约），仅 E2E 验收消费——显式标注而非静默孤儿。
- **风险**：并发迁移极端情形下，遗留脏 id 的 sha256 派生 key 理论上可能撞上既有 appKey——采用路径会绑到错误 app；由 draft/import 的 hash 比对（noop/409）拦截，不会静默覆盖，但该条目会停在冲突态等用户裁决。概率与影响都可接受，登记不处理。

## 关联决策

- ADR-0002（Java 后端分层与状态分家）：目录 CRUD 落在 app 上下文，`api → application → port ← infra` 单向不变。
- ADR-0003（草稿上服务端）：本决策是「目录也上服务端」的延续，浏览器侧 local directory 从数据源降级为待废弃缓存。
- ADR-0005（签名密钥生命周期）：无直接影响；releases 列表不返回 signature/bundleKey，防伪边界仍在 bundle 读取端点。
- P1-SPEC §4.1:339（分页契约）、§8.1/§8.2（导入与 Expand→Migrate→Contract）：本决策直接落实其中 P2 项。
