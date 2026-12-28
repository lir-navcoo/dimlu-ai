# dimlu-core 后端全局代码评审报告

- **评审人**：贝洛奇（mvp-dev-expert-team-backend）
- **日期**：2026-12-19
- **范围**：`dimlu-core/src/main/java/**`（209 个 Java 文件，团队任务书称 268，实盘 209 主源码 + 60 测试）、`dimlu-core/db/*.sql`（4 个）、`dimlu-core/src/main/resources/**`（application.yml + 16 Mapper XML + 3 schema JSON）
- **性质**：只读评审，未修改任何代码/文档，未提交 git，未触碰运行栈
- **方法**：逐文件静态阅读 + 机械核查脚本实跑 + 测试覆盖对照；每条结论附代码证据，推断项显式标注

---

## 一、整体结论

**后端整体 verdict：需整改**

代码质量与安全基线显著高于 MVP 平均水平：SQL 注入、越权、凭据治理、时序安全、CSV 注入、日志脱敏、fail-fast 矩阵均有可验证的闭合实现，机械核查脚本实跑通过，300 个 `@Test` 覆盖充分，无单文件超 300 行。**无 P0 阻断项**。

但存在 **2 个 P1 事务一致性缺陷**（事务承诺与实现不符，序号/触发的原子性未兑现）与 **6 个 P2 需澄清项**（含 1 个真实并发 500 遗漏、1 个门禁脚本盲点、多处注释与实现漂移）。这些不是"能跑就行"的合格线问题——按后端"事务边界明确 / 显式失败纪律"能力要求，需整改后方可判定可维护。

### 发现项数量（按级别）

| 级别 | 数量 | 性质 |
|---|---|---|
| P0（阻断） | 0 | 已查无发现 |
| P1（需整改） | 2 | 事务原子性承诺未兑现 |
| P2（需澄清/advisory） | 6 | 含 1 并发 500、1 门禁盲点、4 漂移/纪律偏差 |
| P3（nit） | 4 | 性能/线程池/代码卫生 |

### Top 3 最值得优先修

1. **P1-1 data.changed 触发非原子**：注释三处声称"业务写事务内原子启动 / 引擎共享事务原子提交回滚"，但 `DataRowService` 与 `DataRowController` 全链路无 `@Transactional`，insert 自动提交后 trigger 独立执行——业务写成功但流程触发失败时无法回滚，契约未兑现。
2. **P1-2 release_no 序号空洞**：`nextReleaseNo()` 独立事务先提交，`committer.commit()` 后开新事务，注释声称"UPDATE app.release_seq 同事务"与实际不符；commit 失败（并发幂等冲突）时序号已消耗不可回滚。
3. **P2-3 草稿 PUT 首建并发返回 500**：`DraftController.save`（PUT）未捕获 `DuplicateKeyException`，而同文件的 `/import` 路径与 `AppService.create` 都捕获了——真并发双首建撞 `uq_draft_app` 时唯一约束异常冒泡成 500，应为 409。

---

## 二、P0（阻断级）—— 已查无发现

按团队任务书 P0 清单逐项核查，均有代码证据闭合：

| P0 项 | 结论 | 证据 |
|---|---|---|
| SQL 注入（data_rows 动态排序/filter/export） | 已查无发现 | `DataRowQueryParser.java:29-87` 字段白名单 + 类型限定操作符；`DataRowMapper.xml:21-33` 全部 `#{}` 绑定、无 `${}`；sort 仅 `<choose>` 分支选择 `#{sortField}` |
| 越权（TenantContext 单点闭合） | 已查无发现（主体闭合） | `TenantInterceptor.java:178-183` afterCompletion 无条件 clear + MDC remove；`RequestContext` 无请求传入租户字段；详见 P2-1 的隐式契约偏差 |
| 凭据治理（AAD/双钥/零回显） | 已查无发现 | `CredentialVault.java:115-171` AES-256-GCM + 随机 nonce + AAD 三元组绑定 + 当前/前钥回退 + fail-fast；`CredentialVaultTest` 覆盖跨行 tamper/坏密文/双钥/格式 |
| API Key/secret 时序安全比较 | 已查无发现 | `CanonicalJson.java:124-133` 定长逐字节异或；`FlowWebhookService.java:130-137` sha256(presented) 常量时间比较；`ApiKeyAuthenticator` 走 hash 查表（无逐字节比较面） |
| webhook 入站防探测 | 已查无发现 | `FlowWebhookIngressController.java:58-63` env 全 404、验签统一 404/401；`FlowWebhookService.java:103-111` `findByIdForIngress` 不存在/未启用统一 404 |
| CSV 注入 | 已查无发现 | `DataCsvEncoder.java:19-48` 先公式防护（=`+/-/@/Tab` 前缀加 `'`）后 RFC4180；表头字段 id 受 `data-model.v0.1.json:28` `^[a-zA-Z]...` 约束，不可能以危险前缀开头 |
| 日志脱敏 | 已查无发现 | 全链路日志只记 reason/keyId/keyPrefix/指纹/异常类型；`GlobalExceptionHandler.java:72-97` 不记请求体、不回显堆栈；`SqlTemplateExecutor.java:80-82` 不记 URL/凭据/值 |

---

## 三、P1（需整改）

### P1-1 data.changed 触发的"同事务原子"承诺未兑现

- **位置**：
  - `dev/dimlu/core/data/application/DataRowService.java:68-71`（create）、`:113-114`（patch）、`:125`（delete）
  - `dev/dimlu/core/data/api/DataRowController.java:38-39`
  - `dev/dimlu/core/flow/application/FlowTriggerService.java:26-27`
- **证据**：
  1. `DataRowService.create()` 第 69 行注释：`data.changed 同事务触发（引擎共享事务管理器 → 原子提交/回滚，AC-OR-07/E04）`；第 70 行 `rowChangeTrigger.onRowChanged(...)` 紧随 `rows.insert(row)` 之后。
  2. `DataRowService` 类为普通 `@Service`，create/patch/delete **均无 `@Transactional`**；`DataRowController` 第 38-39 行明确 `E04-WAIVER: 本文件为路由装配层（controller），不自行开启 transaction；写边界在数据行服务与单语句 CAS/软删（自身原子）`。
  3. 全项目无 `@EnableTransactionManagement` 显式配置、无 `TransactionTemplate`/`PlatformTransactionManager` 自定义（已 grep 确认），无其他 AOP 事务包裹。
  4. `FlowTriggerService.onRowChanged()` 也无 `@Transactional`，内部 `engine.start()` 经 Flowable `RuntimeService` 走引擎自己的事务。
- **影响**：MyBatis 单语句在无 Spring 事务时自动提交，`rows.insert()` 立即落库；随后 `onRowChanged()` 若抛非 quota 类异常（引擎未装配、部署/翻译失败等），数据行已提交且无法回滚，而流程未启动。注释承诺的"原子提交/回滚"不成立。quota 超限时代码有意 catch 并跳过（注释"业务写不受影响"）——这说明真实设计是 best-effort 触发，与"原子"措辞自相矛盾。
- **静态推断标注**：Spring Boot 默认自动提交行为属框架语义推断；"注释与实现漂移"是代码事实。
- **修复建议**：二选一并落 Spec：①若契约要求原子 → 给 `DataRowService.create/patch/delete` 加 `@Transactional`，并确保 Flowable 与业务共用同一 `PlatformTransactionManager`/`DataSource`（需验证引擎事务管理器确实桥接）；②若契约是 best-effort → 修正三处注释为"同请求异步触发，业务写不受流程失败影响"，并把 `onRowChanged` 的异常捕获从"仅 quota"扩展到全量（记录告警、不影响业务写），使语义与实现一致。

### P1-2 release_no 序号分配在独立事务，与"同事务"承诺不符（序号空洞）

- **位置**：
  - `dev/dimlu/core/release/application/ReleaseService.java:141-152`
  - `dev/dimlu/core/app/infra/AppRepositoryImpl.java:82-91`
  - `dev/dimlu/core/release/application/ReleaseCommitter.java:18-22, 47-65`
  - 对照：`dev/dimlu/core/revision/application/RevisionService.java:64, 96`
- **证据**：
  1. `ReleaseCommitter.java:19` 注释：`INSERT idem + UPDATE app.release_seq + INSERT release 同事务`；`ReleaseService.java:144` 注释：`同事务提交 PG（INSERT idem + 序号 + INSERT release + 写审计行）`。
  2. 实际 `ReleaseService.create()` 第 146 行 `apps.nextReleaseNo(appId)` 在 `committer.commit()`（第 149 行）之前调用；`ReleaseService.create()` **无 `@Transactional`**；而 `AppRepositoryImpl.nextReleaseNo()` 第 82 行自带 `@Transactional`（默认 REQUIRED）→ 方法返回即提交，是独立事务。
  3. `committer.commit()` 第 47 行另起 `@Transactional`；其中**没有**调用 `nextReleaseNo`——序号在事务外已消耗。
  4. 反证：`RevisionService.create()` 第 64 行有 `@Transactional`，其第 96 行 `apps.nextRevisionNo(appId)` 加入外层事务，真正做到同事务。
- **影响**：并发两请求同幂等键，败者 `committer.commit()` 因 `tryInsert` 返回 false 而失败（第 153-155 行），但其 `nextReleaseNo` 已提交 → `release_seq` 递增却不产生 release，序号空洞。审计写失败等 commit 内异常同样留下空洞。序号空洞本身不破坏数据正确性，但违背"同事务原子"契约，且一旦未来对 release_no 连续性有依赖（如幂等键/对外编号）即产生偏差。
- **修复建议**：把 `nextReleaseNo` 移入 `ReleaseCommitter.commit()` 事务内（与 `RevisionService` 对齐），或在 `ReleaseService.create()` 加 `@Transactional` 让两次调用合并；并同步修正注释。回归测试补"并发同键败者不消耗序号"断言。

---

## 四、P2（需澄清 / advisory）

### P2-1 FlowRunAccessService.variablesOf 无 tenantId，违反单点自身纪律

- **位置**：`dev/dimlu/core/flow/engine/FlowRunAccessService.java:184-189`；接口 `dev/dimlu/core/flow/port/FlowEnginePort.java:48`；调用点 `dev/dimlu/core/flow/engine/FlowRunQueryService.java:47, 75, 83-89`
- **证据**：类注释第 33 行自定规则"每个查询/命令方法的第一个过滤条件必须是 tenantId"，但 `variablesOf(String processInstanceId)` 第 186-188 行仅 `processInstanceId(processInstanceId)` 查询 ACT_HI_VARINST，无 tenantId 条件。当前两个调用点有前置校验：`detail()` 先 `findRun(tenantId,appId,...)`（:45），`project()` 的 run 来自 `listRuns(tenantId,appId,...)`（:36-38）。
- **影响**：无当前实际越权（前置校验消解），但这是**隐式契约**—— ACT_* 表不在租户自动隔离内，任何新增 `variablesOf` 调用点若跳过前置 `findRun` 即直接越权读取历史变量（可能含业务数据）。单点防线出现"靠调用方自觉"的缝。
- **修复建议**：给 `FlowEnginePort.variablesOf` 增加 `tenantId` 参数，在 `FlowRunAccessService` 内对查询结果按 tenantId 二次过滤（或经 `rawHistoricInstance(tenantId,...)` 校验后读取），把纪律从"调用方约定"变为"单点强制"。

### P2-2 JwtCodec 缺 aud claim 时 NPE → 500，未走 fail-closed 401

- **位置**：`dev/dimlu/core/auth/application/JwtCodec.java:125`
- **证据**：`if (!claims.getAudience().contains(AUDIENCE))` —— Nimbus `JWTClaimsSet.getAudience()` 在 token 无 aud claim 时返回 `null`，`.contains()` 抛 NPE。该 NPE 不被 `TenantInterceptor.java:122-128` 的 `catch (UnauthenticatedException)` 捕获，冒泡至 `GlobalExceptionHandler.handleUnexpected` → 500。
- **影响**：签名有效但缺 aud 的 token（需持密钥才能构造，实际不可外部利用）触发 500 而非 401，违背验证链"任一步失败 401、不重试不降级"的 fail-closed 纪律；也污染错误率指标。
- **修复建议**：`List<String> aud = claims.getAudience(); if (aud == null || !aud.contains(AUDIENCE)) throw ...INVALID_TOKEN;`

### P2-3 草稿 PUT 首建并发未捕获 DuplicateKeyException → 500

- **位置**：`dev/dimlu/core/draft/api/DraftController.java:47-60`（save/PUT）；对照 `:79-95`（import 已捕获）
- **证据**：`DraftService.save()` 第 76-85 行首次写分支 `findByApp` empty → `repo.insert`，无锁、无 `@Transactional`，靠 `uq_draft_app` 唯一约束兜并发；`DraftController.save`（PUT）第 54 行直接调用，**无 try-catch**。同文件 `/import` 路径第 88-92 行捕获 `DuplicateKeyException` 并转 409；`AppService.create` 第 65-68 行同样捕获。
- **影响**：真并发双设备首次 PUT 同一 app 草稿，两请求都见 empty，一者 insert 成功、另一者撞唯一约束 → 异常冒泡成 500（应为 409/自愈）。与项目已登记的 F-3a/F-3b 并发自愈承诺不一致，属遗漏路径。
- **修复建议**：在 `DraftController.save` 加与 `/import` 同形的 `DuplicateKeyException` 捕获，转 409 + currentVersion（或复用 `DraftService` 提供的并发冲突出口）。

### P2-4 flow_webhooks 租户隔离注释与实现方向相反（文档漂移）

- **位置**：`dev/dimlu/core/src/main/resources/mapper/FlowWebhookMapper.xml:21`；`dev/dimlu/core/db/schema.sql:342`；对照 `dev/dimlu/core/infra/config/TenantLineConfig.java:25-37, 33-35`
- **证据**：Mapper XML 第 21 行注释"`flow_webhooks` 已纳入 TENANT_TABLES，双保险同形"；schema.sql 第 342 行"flow_webhooks 纳入 TenantLineConfig.TENANT_TABLES"。实际 `TenantLineConfig.TENANT_TABLES`（:25-32）**不含** flow_webhooks，且第 33-35 行明确说明"入站发生在租户上下文建立之前，纳入拦截器即入站全挂——不进 TENANT_TABLES"。
- **影响**：注释与实现方向相反，会误导后续维护者"补上"租户拦截器导致入站全面失效（P0 级回归）。当前实现（显式携带 app_id + secret 防线）是正确的。
- **修复建议**：修正两处注释为"flow_webhooks 不进 TENANT_TABLES（入站在上下文建立前），查询显式携带 app_id，归属由 secret 验签 + app_id 唯一性保证"。

### P2-5 webhook 入站"controller 先查 app 归属"注释与实现不符

- **位置**：`dev/dimlu/core/src/main/resources/mapper/FlowWebhookMapper.xml:26-30`；`dev/dimlu/core/flow/api/FlowWebhookIngressController.java:63`
- **证据**：Mapper 注释"`tenant 由 appId 归属校验得出（controller 先查 app）`"，但 `ingest()` 第 63 行直接 `hooks.verifySignatureAndResolve(appId, hookId, secret)`，未先查 app；`selectByIdForIngress` 仅 `WHERE app_id = #{appId} AND id = #{id} AND deleted_at IS NULL`（:28-29），无 tenant_id。
- **影响**：当前无越权——app_id 全局唯一、hookId 随机 UUID、且须匹配正确 secret 三重叠加，跨租户无法命中；但注释描述的安全链（"先查 app 归属"）并不存在，属于把安全论证寄托在不存在的步骤上。
- **修复建议**：要么在 controller 增加 app 归属前置校验使注释成立，要么改注释为真实防线（app_id 唯一 + secret 验签 + hook 不存在/未启用统一 404）。

### P2-6 机械核查脚本 check-rbac-single-point.py 存在覆盖盲点

- **位置**：`dev/dimlu-ai/dimlu-core/scripts/check-rbac-single-point.py:17-34, 44-51`
- **证据**：实跑 `python3 scripts/check-rbac-single-point.py --root ...` → `RBAC single-point check OK`（已验证通过）。但规则 1 的 `ROLE_LITERAL = re.compile(r'"(admin|editor|viewer)"')` 只匹配双引号字面量；规则 2 靠源码出现 `app_membership`（带下划线）字符串判定逃逸，而 Java 类名是 `AppMembershipRepository`/`AppMembershipReader`（驼峰），Service 层直接调用仓储不会包含 `app_membership` 字面量。
- **影响**：脚本通过 ≠ 单点真正闭合。若有人在 Controller/Service 直接注入 `AppMembershipRepository` 做越权判定，或用 `Role.ofWire('admin')` 单引号形态，脚本均漏报。这是"门禁通过制造虚假安全感"的典型。
- **修复建议**：规则 2 改为白名单校验 `AppMembershipRepository`/`AppMembershipReader` 的 import 与调用点（除 RoleAuthorizer 与 membership 模块外禁止）；规则 1 增加单引号形态与 `Role.ADMIN` 等枚举引用审计。

---

## 五、P3（nit / advisory）

### P3-1 FlowRunAccessService.countRuns failed 分支全量加载再内存过滤
- **位置**：`FlowRunAccessService.java:152-160`
- **证据**：`for (HistoricProcessInstance h : baseQuery(...).list())` 全量拉实例后内存过滤 `deleteReason != null`；注释称"数据量受 30 天保留约束"。
- **影响**：failed 实例多时分页计数 O(n) 加载，违背"DB 查询 <50ms"预算的潜在风险。MVP 可接受，登记为性能债。
- **建议**：用 Flowable 原生 `or()`/SQL 过滤或维护计数视图，避免全量加载。

### P3-2 DataQueryService 使用默认公共 ForkJoinPool
- **位置**：`DataQueryService.java:78`
- **证据**：`CompletableFuture.supplyAsync(() -> {...})` 无自定义 Executor。
- **影响**：#27 查询高峰占用 `commonPool`，可能饿死同 JVM 其他 async 任务（无界、无背压）。
- **建议**：注入专用有界线程池 + 拒绝策略，与 5s 预算联动。

### P3-3 ApiKeyRateLimiter Redis 故障 fail-open（已登记，非缺陷）
- **位置**：`ApiKeyRateLimiter.java:18-19, 75-80`
- **证据**：Redis 异常一律放行 + warn；注释明确 AC-OA-10 裁决，写审计事后兜底。
- **影响**：限流失效窗口存在，但设计已裁定"保护性门禁非完整性门禁"。advisory：监控告警必须覆盖 `ratelimit_failopen` 日誌指标。

### P3-4 ReleaseService 重复 import
- **位置**：`ReleaseService.java:25` 与 `:29` 均 `import dev.dimlu.core.release.port.BundleCache;`
- **影响**：编译无害，代码卫生 nit。建议删除重复行。

---

## 六、跨批次语义缝专项（团队任务书第 4 维度）

| 语义缝 | 结论 | 证据 |
|---|---|---|
| C2 letter-id vs 物理连接（A-1） | 已查无发现（语义自洽） | `DataModelResolver.connection()` `:87-108`：bundle 声明行返回 `id=null` 且 `credentialCipher=null`（只走 env 分支）；加密凭据恒为物理行（`ConnectionService.java:62` 用物理行 uuid 作 AAD）。`ConnectionCredentialResolver.resolve()` `:37-52` 按行内模式分流，无优先级歧义。AAD 的 connectionRef 在加密场景恒等于物理行 id，跨行替换必败（`CredentialVaultTest.cipherReusedOnAnotherConnectionFailsDecrypt`）。 |
| C3 deadletter→failed（A-2） | 已查无发现（单一历史源） | `FlowRunQueryService.stateOf()` `:102-105` 以 `deleteReason` 推导 failed/completed，`FlowRunAccessService` 全部读 ACT_HI_*；`countRuns`/`listRuns` 的 failed 过滤口径一致（均 `deleteReason != null`）。注释明确"无双源漂移"。 |
| C4 共编与 revision | 已查无发现 | `DraftService.save` app 键控共享草稿 + CAS；`RevisionService.create` `:78-80` 校验 `draft.version()==draftVersion`，`:72-77` 内容幂等；`CoEditConflictTest` 覆盖并发 409 + 显式覆盖 + 共享草稿读。 |
| C5 env/加密双轨 | 已查无发现 | 见 A-1；DB CHECK `ck_conn_cred_exclusive`（schema.sql:320）保证单行单来源；`ConnectionService.patch` `:89-121` 轮换按当前主密钥重加密。 |
| C6 导出与 #23 同源 parseFilters | 已查无发现 | `DataExportService.plan` `:67-68` 与 `DataRowService.list` `:83-84` 均调 `DataRowQueryParser.parseFilters/parseSort`；`DataRowMapper.xml` 的 `streamExport`（:67-80）与 `selectPage`（:40-56）共用 `<sql id="filterSql">` 与同形 ORDER BY。 |

---

## 七、机械核查与代码质量

- **RoleAuthorizer 单点脚本**：实跑通过（`RBAC single-point check OK`），但脚本自身有盲点（P2-6）。
- **FlowRunAccessService 单点**：引擎读写确实收敛在单类（已 grep 确认无其他类 import `org.flowable.engine.*` 服务接口），但 `variablesOf` 存在纪律偏差（P2-1）。
- **E25-EXEMPT 治理**：`SECURITY-WAIVER` 注释共 40+ 处均带门禁编号 + 理由；webhook 入站验签在 controller 内显式可见调用（`FlowWebhookIngressController:63`），非靠注释豁免。已查无违规豁免。
- **枚举封闭性**：Role 三值（admin/editor/viewer）、PermissionPoint 19 值、gateResult、compilerVersion 白名单、status 各状态均有 Java 枚举/常量 + DB CHECK 双层封闭（`schema.sql:24,172,207,318,405`）。已查无发现。
- **单文件行数**：209 个文件，最大有效行 193（ConnectionService），**无超 300 行文件**（代码组织规范达标）。
- **重复逻辑**：`DataCsvEncoder.rfc4180` 与 `CanonicalJson` 无重复；sort/filter 解析已单点收敛；仅 P3-4 一处重复 import。

## 八、测试覆盖盲区（点名未覆盖路径）

300 个 `@Test` 覆盖充分（凭据 tamper、SQL 注入、SSRF、CSV 公式注入、跨租户 404、CAS 冲突、限流 429、fail-fast 启动等均有断言）。以下为与本次发现对应的未覆盖路径：

1. **data.changed 触发失败时业务写的提交/回滚语义**（对应 P1-1）：`FlowTriggerServiceTest` 未覆盖"trigger 抛非 quota 异常时 insert 是否回滚"。
2. **release_no 序号空洞**（对应 P1-2）：`PublishChainTest`/`ReleaseListApiTest` 无"并发同幂等键败者不消耗 release_seq"断言。
3. **缺 aud claim 的 JWT**（对应 P2-2）：`JwtCodecTest` 覆盖签名/过期/iss/role，未覆盖 aud 缺失分支。
4. **草稿 PUT 首建并发**（对应 P2-3）：`CoEditConflictTest` 测的是已有草稿的并发写与共享读，未覆盖"两请求同时首次 PUT 同 app"撞 `uq_draft_app`。
5. **variablesOf 越权前置契约**（对应 P2-1）：`FlowRunApiTest.crossTenantRunDetailIs404SameShapeAsMissing` 覆盖了 detail 的 findRun 前置，但无针对 `variablesOf` 单独调用的越权回归。

---

## 九、RoleVerdict（结构化裁决）

```
verdict: fail

blocking:
  - 违反项: P1-1 data.changed 触发事务原子性承诺未兑现
    证据: DataRowService.java:68-71/113-114 注释声称同事务原子; 该类及 DataRowController.java:38-39 无 @Transactional; 全项目无全局事务配置
    期望: 实现与注释一致——要么加事务使 insert+trigger 原子, 要么改注释为 best-effort 并全量捕获 trigger 异常
  - 违反项: P1-2 release_no 序号分配独立事务导致空洞
    证据: ReleaseService.java:146 nextReleaseNo 在 :149 committer.commit 之前; AppRepositoryImpl.java:82 自带 @Transactional 先提交; ReleaseCommitter.java:19 注释称同事务
    期望: 序号递增纳入 commit 同一事务, 消除空洞并修正注释

advisory:
  - 建议项: P2-1 variablesOf 增加 tenantId 强制参数
    理由: ACT_* 表不在自动隔离内, 当前靠调用方前置校验, 隐式契约易漏
  - 建议项: P2-3 草稿 PUT 首建补 DuplicateKeyException 捕获转 409
    理由: 并发双首建撞 uq_draft_app 冒泡 500, 与 F-3a/F-3b 自愈承诺不一致
  - 建议项: P2-6 修正 check-rbac-single-point.py 盲点
    理由: 当前正则漏报 AppMembershipRepository 直查与单引号角色字面量, 门禁通过制造虚假安全感
  - 建议项: P2-4/P2-5 修正 flow_webhooks 隔离与归属注释
    理由: 注释与实现方向相反, 误导维护者可能引入入站全挂的 P0 回归
  - 建议项: P2-2 JwtCodec aud 缺失改 401
    理由: 当前 NPE→500, 违背 fail-closed 纪律
  - 建议项: P3-1/P3-2 性能债登记
    理由: countRuns failed 全量加载 + 默认公共池, 高并发下有界性风险

evidence:
  - artifact_ref: dimlu-core/src/main/java/dev/dimlu/core/data/application/DataRowService.java
    line: 68-71, 113-114
    说明: 同事务注释与 trigger 调用点
  - artifact_ref: dimlu-core/src/main/java/dev/dimlu/core/release/application/ReleaseService.java
    line: 141-152
    说明: 序号分配与 commit 的跨事务边界
  - artifact_ref: dimlu-core/src/main/java/dev/dimlu/core/app/infra/AppRepositoryImpl.java
    line: 82-91
    说明: nextReleaseNo 独立 @Transactional
  - artifact_ref: dimlu-core/src/main/java/dev/dimlu/core/flow/engine/FlowRunAccessService.java
    line: 184-189
    说明: variablesOf 无 tenantId
  - artifact_ref: dimlu-core/src/main/java/dev/dimlu/core/draft/api/DraftController.java
    line: 47-60 vs 79-95
    说明: PUT 未捕获 / import 已捕获 DuplicateKeyException
  - artifact_ref: dimlu-core/scripts/check-rbac-single-point.py
    line: 22, 48
    说明: 正则白名单盲点（实跑通过但覆盖不全）
  - artifact_ref: dimlu-core/src/main/resources/mapper/DataRowMapper.xml
    line: 21-33, 40-80
    说明: 注入面全 #{} 绑定, 导出与分页共用 filterSql（正面证据）
  - artifact_ref: dimlu-core/src/main/java/dev/dimlu/core/common/vault/CredentialVault.java
    line: 115-171
    说明: AAD/双钥/随机 nonce 闭合（正面证据）
```

---

**署名：贝洛奇（mvp-dev-expert-team-backend）**
