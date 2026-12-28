# 全局评审整改轮 · 2026-12-20

> 对应 [`GLOBAL-REVIEW.md`](GLOBAL-REVIEW.md) §6 整改建议顺序第 0、1 步。
> 本轮范围：两项 P0 + 数据丢失类 P1（F-01 / P1-1 / P1-2）。
> 结论：**P0-1 闭环、P0-2 部分闭环（调度注册受阻）、P1 三项全闭环**；整体仍 NO-GO，阻断仅剩 P0-2 调度注册。

---

## P0-1 列级 schema 漂移 — 已闭环 ✅

**修复前真库状态**（`information_schema.columns` 实查）：
- `data_connections` 仅 `credential_env text NOT NULL`；缺 `credential_cipher`、缺 `ck_conn_cred_exclusive`。

**动作**（schema.sql:331-335 登记的三条幂等 ALTER，已执行）：
```sql
ALTER TABLE data_connections ADD COLUMN IF NOT EXISTS credential_cipher text NULL;
ALTER TABLE data_connections ALTER COLUMN credential_env DROP NOT NULL;
ALTER TABLE data_connections DROP CONSTRAINT IF EXISTS ck_conn_cred_exclusive;
ALTER TABLE data_connections ADD CONSTRAINT ck_conn_cred_exclusive
  CHECK (num_nonnulls(credential_env, credential_cipher) = 1);
```
- 迁移前备份：`outputs/deploy-backup/pg-pre-c5-column-fix-20261220.dump`（343K，存量 0 行）。

**真库闭环验证**（复刻 CredentialVault 算法，写入→读回→解密，脚本 `outputs/p0-schema-verify/VaultVerify.java`）：
- 主密钥指纹核对：后端日志 `current_fp=41bd2b01` == `.env` 本地计算 `41bd2b01`，密钥链一致。
- 写入 `credential_cipher` 密文（`v1.wLn...`，76 字符）→ 读回 76 字符 → 解密得 `p0-verify-secret-20261220`，**ROUNDTRIP=PASS**。
- 互斥约束生效：`credential_env + credential_cipher` 同现被 `ck_conn_cred_exclusive` 拒绝。
- `credential_env` 可空生效：env=NULL 时命中互斥约束而非 NOT NULL（证明 DROP NOT NULL 已生效）。
- 测试数据已清理，`data_connections` 剩余 0 行。

**修复后真库状态**：`credential_cipher text YES`、`credential_env text YES`、`ck_conn_cred_exclusive` 存在。

---

## P0-2 定时备份断档 — 部分闭环 ⚠️

**修复前**：最后 SUCCESS 2026-12-14 01:12，评审时断档 5.4 天；`schtasks` 从未注册（会话沙箱拦截）。

**已做**：
- 手动实跑 `scheduled-backup.sh` 一轮：`base-20261219T170701Z.dump`（351140 B）+ `rustfs-20261219T170701Z.tar.gz`（57453 B, 41 objects, 3s）。
- 产物校验：`pg_restore --list` OK、`tar -tzf` OK。
- `.last-success` 刷新至 2026-12-20 01:07:03（断档在证据层消除）。

**遗留阻断（需用户本机执行）**：
`schtasks.exe` 被沙箱安全策略列入黑名单，本环境无法注册/查询计划任务（非权限不足，是策略硬拦截，不可绕过）。请在本机管理员 PowerShell 执行：
```powershell
schtasks /Create /TN "Dimlu Scheduled Backup" /SC MINUTE /MO 5 `
  /TR '"D:\Projects\dimlu-ai\dimlu-core\scripts\backup\backup-task.cmd"' /F
schtasks /Query /TN "Dimlu Scheduled Backup" /V /FO LIST
```
**注册完成前，AC-25「RPO≤5min」仍是纸面承诺，整体维持 NO-GO。** 另 D-05（主密钥离线备份与密文备份同域、mode 644）本轮未处理，见下。

---

## P1 数据丢失类 — 三项全闭环 ✅

### F-01 FlowEditorDialog 源码视图保存静默丢编辑
- **根因**：`onTextChange` 只改 `sourceText`，`dirty`(L70) 与 `save()`(L122) 均基于 `payload`，源码编辑既不点亮保存按钮、保存也丢弃。
- **修复**（`src/flow-editor/FlowEditorDialog.tsx`）：源码合法编辑时同步 `apply(JSON.parse(value))` 进 payload（单一数据源）；保存按钮 disabled 追加 `sourceProblems !== null`（源码有校验问题时禁止保存）。非法编辑仍只留 sourceText + issues，图视图拒绝打开语义不变。
- **回归测试**：`tests/flow-editor-dual-view.test.tsx` 新增「源码视图合法编辑可直接保存，不静默丢弃」，先复现 FAIL（保存的是旧 `新建流程 1`）再修复转 PASS；该文件 6/6。`npx tsc --noEmit` exit 0。

### P1-1 DataRowService 事务原子性
- **根因**：create/patch/delete 注释称「同事务原子启动」但无 `@Transactional`，业务写成功而 Flowable 触发失败无法回滚。
- **修复**：三个写方法加 `@Transactional`（Flowable starter 共享 DataSource/事务管理器，AC-OR-07/E04 兑现）。BusinessException 继承 RuntimeException，异常时正常回滚。

### P1-2 ReleaseService 序号空洞
- **根因**：`nextReleaseNo()` 在 `AppRepositoryImpl` 独立事务先提交，幂等冲突时序号浪费。
- **修复**：序号分配移入 `ReleaseCommitter.commit()` 事务内、`tryInsert` 成功后才递增；返回真实 `release_no`（0=幂等冲突）。`ReleaseService` 相应改为从返回值取序号，删除 `winner.responseRef()==null` 分支（新链路下 tryInsert 成功即 responseRef 非空，该分支不可达）。
- **回归测试**：`ReleaseNoAtomicityTest`（败者返回 0、不消耗序号、下一成功序号连续）；`ApiWriteAuditTest` 适配新签名。
- **后端全量**：320/320 通过，0 失败 0 错误。

---

## 第二轮 · 消假绿（2026-12-20 下午，评审 §6 第 2 步）

### F-02 首屏预算门禁假绿 — 已闭环 ✅（消假绿；达标属后续性能批）
- **根因**：旧门禁 `check-flow-editor-budget.mjs` / `check-admin-console-budget.mjs` 只查 chunk 自身 gzip，入口 `dist/index.html` 的静态依赖图从未计入——单 chunk 达标但入口把 flow-editor 静态 import，假绿。
- **修复**：新增 `scripts/check-first-load-budget.mjs`，按 `dist/index.html` 入口静态依赖图递归计算 gzip：`<script type=module>` + `<link rel=modulepreload>` + 静态 import/export-from + bootstrap 的 `__vite__mapDeps` 预加载集；动态 `import()` 与深层 chunk 自身的 mapDeps 不计（属 lazy）。
- **精确性验证**：脚本对当前 dist 报出 **572.9KB(gz)**，与评审 F-02 记录的 572.8KB 吻合——假绿已消除。
- **接入**：`npm run build` 链追加该脚本（默认报告模式打印真实值）；新增 `gate:first-load`（`--strict`，CI 超预算 exit 1）。契约 180KB(gz) 未调高。
- **回归**：`tests/first-load-budget.test.ts`（合成 dist 夹具：假绿场景 strict 阻断 / 动态 import 不计 / bootstrap mapDeps 计入）3/3。
- **剩余**：首屏实际 572.9KB 仍超 180KB 预算；达标需专项性能重构（main chunk 自身已 335KB(gz)，含 React 运行时 + 共享模块回流），超出本批范围，登记为后续性能批。

#### F-02 回流修复（2026-12-21，方案 A，提交 `7ce94f7`）
- **根因**：`advancedChunks` 默认递归吸纳依赖，把 main 已在用的共享模块（@base-ui/ajv/src/ui/CodeEditor/flow-types）吸进 flow-editor chunk → 入口静态 import 该 chunk、modulepreload 它 → 懒加载失效（F-02 原缺陷）。
- **修复**：`vite.config.ts` advancedChunks 加 `includeDependenciesRecursively: false`（评审 F-02 修复建议"不捕获入口共享模块的策略"的直接实现；不调预算、守独立门禁）。
- **效果**：首屏 572.9→**494KB**；flow-editor 独立 chunk 175.3→**46.6KB**、admin-console 18.7→13.7KB；`dist/index.html` modulepreload 不再含重 chunk（仅 polyfill）——懒加载真实生效。
- **验证**：tsc 0 / 前端 2724 通过 / 后端 315/315 / 门禁 P0 0/38 + E 基线 38/38 / 真库 E2E 19/19。
- **仍未达标**：494KB > 180KB。VLQ sourcemap 归因证明 main 340.5KB 中 src/editor+react-dom+@base-ui+materials 合计约 63% 为工作台首屏必需；CodeEditor 67.4KB / rich-text-view 41.8KB(postcss) / flow-types 35.2KB 三条静态链触及 C2/C3/C9 已验收功能。180KB 口径能否重定义、是否做架构级拆分，见 `outputs/global-review/FIRST-LOAD-FEASIBILITY-20261221.md`，待主理人裁决。

### F-03 AST policy 绕过 — 已闭环 ✅
- **根因 1**：`policy/source.ts` 用 `text(node).split('.').pop()` 判成员名，`globalThis["eval"]` / `el["innerHTML"]` / `process["env"]` 的计算属性形式绕过。
- **修复 1**：新增 `memberName()` / `calleeTail()` 用 AST 归一化点访问与计算属性访问（字符串/模板字面量键取静态名，动态表达式返回 null——只报确定性模式）；eval / 网络调用 / new Function / cookie / env / HTML 写入判定全部改走归一化。
- **根因 2**：CLI `sourceFiles()` 用 `readdirSync` 只读 src 顶层，深层目录源码绕过 lint。
- **修复 2**：`sourceFiles()` 改为 `withFileTypes` 递归扫描 src 全子树，相对路径用正斜杠。
- **回归**：`tests/extension-policy.test.ts` 新增假阴性夹具（6 条绕过样例）+ `tests/extension-cli.test.ts` 新增子目录绕过用例，先复现 FAIL 再修复；extension 四套件 39/39。

### F-04 导出错误态无法清空 — 已闭环 ✅
- **根因**：`useModelExport` 只有 `clearExportNotice`（清 notice），`exportError` 无清除入口；`RowsPage` 的 `ErrorBlock` 无 dismiss，导出失败后整页卡错误态。
- **修复**：`useModelExport` 加 `clearExportError`（同时清 exportIssues）；`ErrorBlock` 加可选 `onDismiss`；`RowsPage` 区分加载错误（retry=refresh）与导出错误（dismiss=clearExportError）。
- **回归**：`tests/admin-console-export-error.test.tsx`（clearExportError 清空 error+issues、再次导出成功自然复位）+ rows/export 套件，16/16。

---

## 第三轮 · 三项拍板批（2026-12-20 晚，评审 §6 第 3 步）

### A-2 收敛批 — 已闭环 ✅
- **背景**：C5 §16.5 判必做但归「C3 后续批次」随路线收官成孤儿；评审拍板「新开收敛批」。
- **实现**：
  - `FlowEnginePort` + `listDeadletters()` / `convergeDeadletter(pid, reason)`；
  - `FlowRunAccessService` 实现 deadletter 投影 + 写 `lastError` 运行期变量 + `deleteProcessInstance(pid, "failed: …")` 落 `deleteReason`——使 `stateOf(endTime, deleteReason)` 判 failed、`listRuns/failed`（`query.finished()+deleteReason!=null`）可达，消除「失败 run 永远显示 running」的状态谎言；
  - `FlowDeadletterConverger`（`@Scheduled` 30s fixedDelay）扫描收敛：幂等（已结束实例返回 false）、单条失败隔离、引擎未装配跳过。
- **验证**：后端 327/327（新增 7 条：扫描器 4 + 单点 3）。
- **边界**：未做真库 deadletter 端到端冒烟（需完整发布链且污染真库），纳入后续 E2E 批。

### ADR 勘误批 — 已闭环 ✅
- 按拍板「新建勘误 ADR 逐条留痕」新建 `ADR-0020-review-errata-20261220.md`：E-1 ADR-0010 状态矛盾（已在其正文加失效标注）、E-2 A-2 收敛落地、E-3 env 移除批待执行。三份矛盾文档正文不静默改写，以勘误 ADR 标注状态变化。

### env 移除批 — 未处理（独立批）
- 拍板「立批移除」但需先契约处理 C4/C5/C6 反复使用的 env 降级语义替代（auth.mode 仅 jwt、env 404 提示的替代、deployment.md 回滚路径删除、AuthModeGuard 措辞）。本批不夹带。

---

## 第四轮 · E 规则端点级 scope（2026-12-21，评审 F-P1-5）

### E08/E25/E26/E29 文件级 scope → 端点级 — 已闭环 ✅
- **根因**：四条 P0 安全门禁用「文件级 `if TOKEN.search(整文件): continue`」——同文件一个端点有守护就整文件豁免。评审定性为结构性假阴性（"永远绿"摆设）。
- **修复**（`scripts/gates/gates_engineering.py`）：
  - 新增 `endpoint_windows()`：逐路由声明生成独立检查窗口（声明行 + 缩进块），守护 token 只在自身窗口内判定；
  - 新增 `has_global_auth_interceptor()`：识别 Spring 全局鉴权拦截器（`TenantInterceptor` 覆盖 `/api/**`）架构性保护，消除 42 处 Java Controller 端点误报；
  - 新增 `has_endpoint_waiver()`：端点级显式豁免（`SECURITY-WAIVER E<rule>` 必须紧邻端点上方，带理由），不跨端点误豁免；
  - E25 `ROUTE_WITH_HOOK` 排除 `{hookId}` 路径参数（管理面 CRUD 非回调入口）；
  - `AuthController` 的 E29 waiver 注释从文件头移到 `/login` 方法上方，精确绑定端点。
- **假阴性夹具**（`eng_selftest.py`）：4 条 FN 夹具（同文件一端点有守护一端点无守护→必须命中后者）+ 1 条 waiver 作用域夹具（文件头/另一端的 waiver 不得豁免无守护端点）。
- **验证**：E 双基线 38/38（先复现 4 条 FN FAIL 再修复转 PASS）、真库 P0 门禁 0/38、主门禁 G 基线 21/21、后端 327/327。

---

## 第五轮 · 真库 E2E 入 CI + A-2 真库冒烟（2026-12-21，评审 F-P1-1/F-P1-7）

### 真库 E2E 门禁 — 已闭环 ✅
- **交付**：
  - `scripts/e2e/live-smoke.mjs`：连接已运行栈（E2E_BASE）或隔离栈，覆盖 ① 核心 CRUD（建 app→draft→revision→release→pointer→数据行 CRUD，验证 mapper record 映射 + 事务副作用落库）② A-2 收敛冒烟（发布含失败 notifyWebhook 的 flow→触发→deadletter→等扫描→验证 failed 态 + lastError + at-most-once）。structural 模式下 A-2 段诚实 SKIP（C3 §6.2 既有语义差距），CI 用 node 模式全测。
  - `scripts/e2e/run-e2e.sh`：自包含隔离栈（一次性 PG/Redis/RustFS/compiler/core，node 编译模式），trap 保证清理，构建失败回退已有镜像（抗网络抖动），E2E_KEEP/E2E_SKIP_BUILD 排障开关。
  - `scripts/e2e/seed-e2e-users.sql`：固定测试用户 e2e-admin（bcrypt hash 入库，明文仅脚本常量，一次性隔离栈）。
  - `.github/workflows/e2e.yml`：GitHub Actions，push/PR/manual 触发，25min 超时，失败留容器日志。
- **验证**：CI 真实路径（从零重建镜像 + 起隔离栈 + 冒烟 + 清理）**19/19 全过**，含 A-2 failed 态可达、lastError 可见、status=failed 查询、at-most-once。本机验证残留（seed 用户）已清理。
- **排障记录**：隔离栈 RustFS 需 named volume + 预建 /data/rustfs0 且 chmod 777（非 root 运行）；Git Bash 需 MSYS_NO_PATHCONV=1 防 -v 路径转换；HTTP allowlist 只匹配纯 host（不含 port）。

---

## 第六轮 · env 移除批（2026-12-21，评审 F2 拍板 / ADR-0020 E-3）

### env 模式退役 — 已闭环 ✅
- **契约先行**：`docs/specs/P5-SPEC-ENV-RETIREMENT.md` 明确 auth.mode 仅 jwt、env 降级语义替代（404→jwt 401/403、500→fail-fast）、配置/部署清理、测试适配策略——不夹带在代码批。
- **实施**：AuthModeGuard 仅 jwt（env 启动失败）；TenantInterceptor 删 env 注入；6 Controller 删 env 404 门；RoleAuthorizer/JwtCodec/SigningKeyCoverageProbe 删 env 分支；application.yml/compose/.env.example/deployment.md/seed-users.sql 清理 env 回滚措辞。生产代码与配置 `Mode.ENV`/`mode=env`/`DIMLU_P1_TENANT_ID`/`USER_ID` 零命中。
- **测试适配**：application-test.yml 切 jwt；删除 12 个 env 用例（清单见 ADR-0021）；Fakes.envRoleAuthorizer 改 mock 直通。后端 327→315（-12 env 用例），全绿。
- **验证**：后端 315/315、前端 tsc 0 / build 通过、门禁 P0 0/38、E/G 双基线全过、真库 E2E 19/19（jwt 栈，A-2 含）——jwt 行为逐字节不变。
- **留痕**：`ADR-0021-env-retirement-errata.md` 记录落地状态与测试删除清单。

---

### 后端 P2 治理批（2026-12-23，提交 `bd4e93d`）

按全局评审 `backend-review.md` P2-1..P2-6 逐条实施，后端工程师贝洛奇实施 → QA 严过关独立复验（含变异测试）。

| 项 | 修复 | 证据 |
|---|---|---|
| P2-1 | `FlowEnginePort.variablesOf` 增 `UUID tenantId`，`FlowRunAccessService` 内先 `rawHistoricInstance(tenantId,...)` 校验归属，跨租户统一 empty 且不发变量查询；适配所有实现/调用点 | `FlowRunAccessServiceTenantScopeTest` 用 `verify(history, never())` 证明不发变量查询；新增 3 测试 |
| P2-2 | `JwtCodec.requireExpectedAudience()` 显式判 `aud == null \|\| !contains(AUDIENCE)` → `INVALID_TOKEN` 401 | 新增 null aud mock 与缺 aud token 2 测试；**QA 核实 advisory 属实**：nimbus-jose-jwt 10.3 的 `getAudience()` 缺 aud 返回 `emptyList()` 而非 null，原评审「缺 aud→NPE→500」在当前依赖下不成立，本次属防御性加固（防库升级回潮） |
| P2-3 | `DraftController.save()` 捕获 `DuplicateKeyException` → `DraftService.concurrentCreateConflict(appId)` 转 409 + `currentVersion`；非唯一 `DataAccessException` 原样上抛 | `ConcurrencyConflictTranslationTest` 以 AtomicInteger 模拟首建竞态，先红后绿；新增 2 测试 |
| P2-4/P2-5 | `FlowWebhookMapper.xml:21-33` 与 `db/schema.sql:342-343` 注释改为真实防线（不入 TENANT_TABLES，入站在上下文建立前；app_id 唯一 + hookId 随机 + secret 常量时间验签 + 统一 404） | `FlowWebhookIsolationDocTest` 2 测试含运行时表清单 + 新旧注释双向断言；未改 DB 查询或入站行为 |
| P2-6 | `check-rbac-single-point.py` 规则 1 覆盖双/单引号 + `Role.*` 枚举；规则 2 改 membership 白名单（除 RoleAuthorizer 与 membership 模块外禁 `AppMembershipRepository`/`AppMembershipReader`）；加 `--root` 与注释剥离保行号 | 假阴性夹具 `scripts/fixtures/rbac-false-negative` 旧规则 OK（漏报）→ 新规则 FAIL 命中 12 处；真实仓库 OK（0 误报） |

**验收**：后端 315→**324/324**（+9 用例）、工程门禁 P0 0/38、E 双基线 38/38、RBAC 单点点检真实仓库 OK / 夹具命中 12 处。QA 另做 3 个变异体（删 P2-1 tenant 守卫 / P2-2 null 判断 / P2-3 catch）均使对应杀手测试变红，证明断言非空。

**QA advisory（不阻断）**：P2-6 白名单 `MEMBERSHIP_PREFIXES` 覆盖整个 `membership/` 包（含 `membership/api/`），未来该包内 Controller 直注仓储不被规则 2 拦截；当前无此逃逸，记为残留盲点。全局 `gates.py testdishonest` 3 处 `it.skip` 为未触碰的既有前端文件，不属本批范围。

### 前端 P2 治理批（一）（2026-12-23，提交 `8338732`）

按全局评审 `frontend-review.md` F-05/F-06/F-09/F-10/F-12 逐条实施，测试驱动（先复现 FAIL 再修复转 PASS）。

| 项 | 修复 | 证据 |
|---|---|---|
| F-05 | `ApiClient.requestRaw()` 非 JSON 原始响应入口（复用 Bearer 注入 / 401 单飞刷新重放 / 403 统一兜底 / 超时与 requestId）；`exportCsv` 改走统一 client 并把 `ApiClientError` 桥接 `ExportError`；`declaredTotal === null` 改 fail-closed（`verified=false`），`useModelExport` 给「缺少完整性声明头」提示 | 2 条先红后绿回归：缺失头 verified=false；401 expired_token 触发 `/auth/refresh` + 重放且新 token 生效 |
| F-06 | `FlowEditorDialog.validateContext` 依赖冻结 `snapshot` 对象（publish 即变），替代 `[document, payload]`；`App.tsx` 的 `retireLogPresentation` / `navigatePanel` 改 `useCallback` 补全依赖，事件 effect 依赖 `[navigatePanel]` | tsc 0、flow-editor-dual-view 6/6 |
| F-09 | `tests/admin-console-rows.test.tsx` 去掉假 ETag 解析器，改复用真实 `versionFromETag`（单一权威）；新增「详情 ETag `"v7"` 优先于 body version=4 作 If-Match」用例 | 7/7，真实 #24→#25 CAS 链首次被覆盖 |
| F-10 | 抽出共享首屏依赖图解析 `scripts/lib/first-load-graph.mjs`（+ `.d.mts`），预算脚本与 `flow-editor-split` / `admin-console-chunk` 两测试共用；补「入口静态图与 modulepreload 不含 flow-editor/admin-console chunk」断言 | 13/13；与 494.1KB 预算报告同源，杜绝配置字符串假绿 |
| F-12 | barrel 补齐 `draft-remote` 类型导出，3 处 src 深层导入统一到 `packages/editor/project-storage`；新增静态门禁测试禁止 src 绕过 barrel | `tests/project-storage-barrel.test.ts` + barrel 相关 27/27 |

**验收**：前端全量 **212 文件 / 2730 通过 / 3 跳过**（+1 文件 +6 用例）、tsc 0、build 链 EXIT=0（494.1KB 首屏报告 + 独立 chunk 46.6/13.5KB）、后端 324/324 无回归、工程门禁 P0 0/38 + E 双基线 38/38。

### 前端 P2 治理批（二）（2026-12-24，提交 `b95fd44`）

| 项 | 修复 | 证据 |
|---|---|---|
| F-07 CSP / Trusted Types | `dimlu-core/nginx/default.conf` 用 `set $dimlu_csp` 统一定义 CSP，server 与 3 个带 `Cache-Control` 的 location 显式 `add_header ... always`（规避 nginx add_header 不继承）；含 `default-src/script-src 'self'`、`object-src 'none'`、`frame-ancestors 'none'`、`frame-src 'self'`（同源 canvas-runtime iframe）、`worker-src 'self' blob:`（Monaco workers）、`connect-src 'self'`；`style-src 'self' 'unsafe-inline'` 兼容首屏 shell 与运行时样式 | `nginx -t`（1.28.0，compose 同版本）通过；临时容器实测 `/`、`/index.html`、`/canvas-runtime.html`、`/nginx-health`、`/assets/main-*.js` 五路径均带完整 CSP 头；`tests/csp-policy.test.ts` 3/3。**分期二未启用**：`require-trusted-types-for 'script'` 需先为 `rich-text-view.tsx:162` inert `template.innerHTML` 包装 TT policy 并在真实 Chrome 验 Monaco/PlateJS 兼容，已登记 `docs/deployment.md` §14，不写成已闭合 |
| F-08 三处 skip | 按弹窗生命周期重映射并全部解除 `it.skip`：`project-storage-acceptance` 非法草稿不落盘/remount 不复活（remount 后重开「新建状态」弹窗验证）；`data-definition-authoring` 两条跨分支 reentry/重开回调改为真实弹窗交互 | `project-storage-acceptance` 10/10、`data-definition-authoring` 32/32；全仓 `it.skip` 清零，`gates.py testdishonest` 无命中 |
| F-11 确认层焦点 | `FlowEditorDialog` 确认层加 `aria-modal`/`aria-describedby`、`useEffect` 焦点移入「继续编辑」、Tab 循环、ESC 关闭确认层、关闭时归还焦点；prop `document` 与 DOM 用 `globalThis.document` 区分 | 先红后绿，`flow-editor-dual-view` 7/7 |

**验收**：前端全量 **213 文件 / 2737 通过 / 0 跳过**（+1 文件 +7 用例）、tsc 0、build EXIT=0、后端 324/324、工程门禁 P0 0/38 + E 38/38 + G 21/21。
**过程说明**：首次全量与门禁+Maven 并行时 1 项偶发超时（墙钟 6m36s），独占 CPU 连续两次复跑全绿（213/213、2737/2737）。

### 契约与门禁真实性收口批（2026-12-27，未提交）

| 项 | 修复 | 证据 |
|---|---|---|
| P2 架构 G08 契约错配 | `scripts/gates/gates.py` G08 由 RemixIcon 改为 P1-SPEC AC-24 锁定的 `lucide-react`；忽略相对路径本地模块（消除 3 处 `../ui/MaterialIcon` 误判）；`gates_selftest.py` 新增双向夹具（纯 Lucide 0 命中、混用 RemixIcon/Heroicons 必报、本地 Icon 组件不误报） | G08 真实仓库 0 命中，`gates_selftest.py` 21/21 |
| P2 架构 SignedBundle 空 schema | `docs/api/openapi.yaml` `SignedBundle` 补 `bundleVersion/irFormat/ir/schemaHash/compilerVersion/diagnosticsDigest/diagnostics/capabilities/flowHashes/signature/key_id` 与 `required`；修正原描述 `keyId` → `key_id` | `SignedBundleOpenApiContractTest` 2/2（无流程/含流程两场景与 `BundleBuilder.toJson` 双向一致，flowHashes 参与 bundle_key） |
| P2 架构 `bpmnHash`→`flowHashes` 字段漂移 | 新建勘误 `ADR-0022-flowhashes-contract-errata.md` 留痕（不改历史 ADR 正文）；修 `P4-SPEC-ORCHESTRATION.md`、`dimlu-core/db/schema.sql`、`FlowDeploymentRecord.java`、`FlowRunDeployer.java` 注释为 `bundle.flowHashes[flowId]` | 勘误清单逐条登记；`mvn test` 307/307 |
| P2 运维 D-04 core healthcheck 仅 TCP | `dimlu-core/docker-compose.yml` 升为 `GET /actuator/health` 且只认 `HTTP/1.1 200`（db/redis HealthIndicator 未就绪不 healthy）；`docs/deployment.md` §10.1 登记 | `docker compose config` 展开校验通过（真实容器复验待部署轮） |
| P2 架构无 ROUTER.md | 补根目录 `ROUTER.md`（按阶段 / 按症状 / 按产品类型三表 + 新增登记规则） | 文件已落地 |

**验收**：后端 307/307、前端 213 文件 2737/2737（0 pending；首轮 3 项偶发超时，独占 CPU 复跑全绿）、tsc 0、build EXIT=0（首屏 494.1KB 报告模式、未调高预算）、P0 0/38 + E 38/38 + G 21/21、RBAC 单点检查 OK。

### D-04 部署可靠性与故障可观测批（2026-12-27，未提交）

| 项 | 修复 | 证据 |
|---|---|---|
| 备份 FAILURE 仅写日志无通知 | `scheduled-backup.sh` 5 处失败分支统一走 `notify_failure`，落 `FAILURE` 日志并在配置 `DIMLU_BACKUP_ALERT_WEBHOOK` 时 POST JSON；投递失败记 WARN 不掩盖原失败退出码 | `tests/backup-freshness.test.ts` 5/5（真实本地 HTTP webhook 投递 + 不可达兜底 + 静态防回潮） |
| 备份新鲜度无机器判定 | 新增 `dimlu-core/scripts/backup/check-backup-freshness.py`（`.last-success` + 最新 `base-*.dump`/`rustfs-*.tar.gz` mtime，默认 600s=2×RPO，exit 0/1/2） | 3 个夹具（新鲜/过期/缺失）+ 当前真实栈实测 ALERT（上次成功距今约 7.8 天，符合 P0-2 未注册预期） |
| 无 TLS/HSTS 与基础安全头 | `dimlu-core/nginx/default.conf` 用两段 `map` 条件生成 `$dimlu_hsts`（仅 `$https=on` 或 `X-Forwarded-Proto: https`），server 与 3 个 location 均挂 HSTS + `nosniff` + `Referrer-Policy` | `nginx:1.28.0 nginx -t` 通过；临时容器实测 `/nginx-health` 与 `/index.html`：HTTP 无 HSTS、HTTPS 转发有 HSTS；`tests/csp-policy.test.ts` 4/4 |
| 可观测 Bronze 无 SLO/告警 | 新增 `docs/runbooks/observability-bronze.md`（O-1..O-5 SLI/SLO、通知/巡检命令、值班动作、无 Prometheus/TLS 终止的诚实边界），登记进 `ROUTER.md` 与 `docs/deployment.md` §12.1/§14 | 文档落地；未虚报监控平台能力 |

**验收**：后端 307/307、前端 214 文件 2743/2743（0 pending）、tsc 0、build EXIT=0、P0 0/38 + E 38/38 + G 21/21。

## 剩余未处理（按评审 §6 顺序）

| 项 | 状态 | 说明 |
|---|---|---|
| D-05 主密钥备份同域 | 工具已备、待用户执行 | 新增 `dimlu-core/scripts/backup/escrow-master-key.py`（拒绝仓库/备份域、收紧 ACL、只打印指纹、支持 `--check`），登记进 `docs/runbooks/credential-vault-runbook.md` §0.2；用户插离线介质执行封存+校验后，手工移除同域副本 `outputs/backup-log/master-key-backup.env`。 |
| 前端 P2 批（一）F-05/06/09/10/12 | 已闭环 | 见上，提交 `8338732`；前端 2730 通过、tsc/build/门禁全绿 |
| 前端 P2 批（二）F-07/08/11 | 已闭环（F-07 分期一；分期二已实测裁决不启用） | 见上，提交 `b95fd44`：CSP 头实测生效、skip 清零、焦点接管；分期二 2026-12-28 真实 Chrome 实测 `/` 首屏因 Ajv `new Function` 动态编译在 `require-trusted-types-for 'script'` 下崩溃，证据 `outputs/global-review/TT-CHROME-EVIDENCE-20261228.md`，维持一期并记录边界 |
| E 规则 scope / 假阴性夹具 | 已闭环 | 见第四轮；真库 P0 门禁 0/38、E 双基线 38/38 |
| env 移除批 | 已闭环 | 见第六轮；P5-SPEC 契约 + ADR-0021 留痕，后端 315/315、E2E 19/19 |
| 首屏达标 180KB | 已闭环（ADR-0023 方案 C） | F-02 回流已修（572.9→494KB，提交 `7ce94f7`）；主理人 2026-12-27 裁决方案 C：旧 180KB 退役，改三层契约 main ≤350KB + 入口静态图 ≤500KB + lazy 独立 ≤250KB，实测 342.2 / 494.1 / 46.6KB，`tests/first-load-budget.test.ts` 4/4，见 `ADR-0023-first-load-budget-contract.md` |
| P0-2 调度注册 | 用户侧 | schtasks 受沙箱拦截，需本机执行注册命令（见上） |

---

## Git 提交记录（2026-12-20）

- `1aa5f42` fix(review): P0/P1 数据丢失类整改 — 源码视图保存、事务原子性、序号空洞
- `4a3b579` fix(review): 消假绿三项 — 首屏预算依赖图门禁、AST policy 绕过、导出错误态可清空
- `57ec479` feat(flow): A-2 收敛批 — deadletter→failed 扫描 job + run 失败态可达
- `77f577e` docs(adr): 勘误留痕 ADR-0020 — ADR-0010 状态/A-2 收敛/env 移除承诺
- `6054973` fix(gates): E08/E25/E26/E29 端点级 scope — 消除文件级假阴性 + 假阴性夹具
- （本轮）feat(e2e): 真库 E2E 入 CI + A-2 真库冒烟
- 均已/将推送 `origin/main`。

---

## 文件清单

**修改**：
- `dimlu-core/src/main/java/dev/dimlu/core/data/application/DataRowService.java`（+@Transactional ×3）
- `dimlu-core/src/main/java/dev/dimlu/core/release/application/ReleaseCommitter.java`（序号入事务 + 返回 long）
- `dimlu-core/src/main/java/dev/dimlu/core/release/application/ReleaseService.java`（适配返回值）
- `dimlu-core/src/test/java/dev/dimlu/core/apikey/ApiWriteAuditTest.java`（适配签名）
- `src/flow-editor/FlowEditorDialog.tsx`（F-01 修复）
- `tests/flow-editor-dual-view.test.tsx`（F-01 回归）
- `packages/extension-sdk/src/policy/source.ts`（F-03 AST 归一化）
- `packages/extension-cli/src/commands.ts`（F-03 递归扫描）
- `tests/extension-policy.test.ts` / `tests/extension-cli.test.ts`（F-03 假阴性夹具）
- `src/admin-console/data/useModelExport.ts`（F-04 clearExportError）
- `src/admin-console/shared/Notice.tsx`（F-04 ErrorBlock onDismiss）
- `src/admin-console/data/RowsPage.tsx`（F-04 错误分流）
- `package.json`（build 链接入首屏预算脚本 + gate:first-load）

**新增**：
- `dimlu-core/src/test/java/dev/dimlu/core/release/ReleaseNoAtomicityTest.java`
- `scripts/check-first-load-budget.mjs`（F-02 首屏依赖图预算门禁）
- `tests/first-load-budget.test.ts`（F-02 门禁夹具）
- `tests/admin-console-export-error.test.tsx`（F-04 hook 测试）
- `outputs/p0-schema-verify/VaultVerify.java`（验证脚本）
- `outputs/deploy-backup/pg-pre-c5-column-fix-20261220.dump`（迁移前备份）

**真库变更**（已执行，非代码）：`data_connections` 三条幂等 ALTER + 约束，备份调度实跑一轮。
