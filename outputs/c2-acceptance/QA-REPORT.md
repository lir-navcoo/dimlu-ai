# C2 数据面独立验收报告

- 验收人：测试工程师 严过关（mvp-dev-expert-team-qa-2）
- 日期：2026-12-14
- 性质：**独立验收**——不采信后端自检（192 测试 / 门禁 0/38 / 21 文件），全部命令本机实跑、证据落盘
- 契约：`docs/specs/P4-SPEC-DATA.md`（锁定版，AC-DA-01..12） + `ADR-0011`（已接受）
- 证据目录：`outputs/c2-acceptance/`
- 纪律：未改源码/契约/门禁/既有测试，未 git 提交；一次性资源（2 次 JVM 平台实例 + 1 次非法 mode 实例 + 3 个本地 HTTP 桩）全部停止，QA 数据行/应用/api_key 全量删除（复查 `data_rows=0`、`data_connections=0`、`app where app_key like 'qa2-%'=0`）；凭据仅驻进程内存，证据零真实凭据命中

---

## 1. 裁决

> **状态更新（2026-12-14 复验后）：本节为初验裁决，已被 §10「修复后定向复验」取代；最终 verdict=PASS 可交付。**

**初验：不通过——打回修复 2 项 P1 后定向复验。** P0 缺陷 **0**，无资损/越权/注入逃逸；但当时契约一致性存在 2 项未解决 P1，按「P1 至少修复 80%」的交付标准，2/2 未修即不达标。修复面很小，无需全量重测，只需按 §4 的复现步骤做定向复验。

| 严重度 | 数量 | 处置 |
|---|---|---|
| P0（阻断） | 0 | 无 |
| P1（需修） | 2 | ①非数字 filter 值返回 500；②跨模型路径可删他模型行 |
| Advisory（登记） | 2 | ①compose 未透传 C2 环境变量；②静态模板含 `OR 1=1` 未拒（非注入） |
| 未检查（如实登记） | 4 | node 编译模式深度 issue code、UI 走查/视觉/无障碍、Lighthouse、npm audit（registry 不支持） |

动态黑盒共 **54 项断言**：首轮 39 项（29 PASS/10 FAIL）→ 定向复验 11 项（9 PASS/2 FAIL）→ 限额专项 4 项（4 PASS）。首轮 10 项 FAIL 中 **8 项为 QA 断言口径/QA 环境差异**（逐项附契约依据归档 `v1-*`、`v2-*`），**2 项为真实缺陷**（复验保持 FAIL，未改期望值凑绿）。

---

## 2. 验收方法与环境

- **实例**：从后端新构建的 `dimlu-core/target/dimlu-core.jar`（2026-12-14 23:05 本地时间）在宿主机 JVM 启动 platform（:18080）与 demo（:18081）两个实例；运行中容器镜像构建于 21:48，**不含 C2 代码**，故未用 :80 判定本批行为。
- **隔离**：QA 专用随机 tenant/sub、随机 appKey（`qa2-<marker>`）；JWT 自签（secret 仅内存）；HTTP 桩监听回环 18090/18091/18092；SQL 外部连接凭据 env 在进程环境内构造（含 user/password，值零落盘）。
- **出题**：用例从 `P4-SPEC-DATA.md` §4.2/§4.3/§10 的 AC 反推，包含 held-out 项（非数字 gt、跨模型删除、DROP 串作绑定参数），不复述后端 16 个既有测试的断言。

---

## 3. AC-DA-01..12 逐条结果

| AC | 结论 | 关键证据（实测值） |
|---|---|---|
| AC-DA-01 | PASS | 发布含 `dimlu:dataModels`/`dimlu:connections`/queries 的 schema 全链 201/200；bundle `ir.schemaVersion=0.1.0`、`irFormat=application-schema@0.1`；重复 id/非法声明的编译期深度校验见「未检查」 |
| AC-DA-02 | PASS | 非法 `DIMLU_C2_DATA_MODE=bogus` → exit=1 且日志指名 env；demo/platform 8/8 对既有 API 逐字节一致（剥 requestId，含 404/ETag/数据 API） |
| AC-DA-03 | PASS | 草稿态模型写入 422 `dataModel.missing`；白名单/类型/enum/必填/8KB/64KB 7/7 为 422 不 clamp；8192B 接收、8193B 拒绝 |
| AC-DA-04 | PASS | 跨租户读数据行、#27 查询、应用详情均 404 `NOT_FOUND`；异步线程中 TenantContext 传承有效（#27 model 查询成功且跨租户仍 404） |
| AC-DA-05 | PASS | 正确 If-Match → 200/v2/ETag；过期 → 409 `REVISION_CONFLICT` + `currentVersion=2`，无自动覆盖 |
| AC-DA-06 | PASS | `q_sql_interp`/`q_sql_multi`/`q_sql_ddl`/`q_sql_dml` 4/4 → 422 `query.template`；HTTP host 不在白名单 → 422 `query.ssrf`；默认空 allowlist 全拒；禁重定向；注入串作 `:param` 绑定值未执行，data_rows 行数不变。静态模板含 `OR 1=1` 见 Advisory-2 |
| AC-DA-07 | PASS | HTTP 1005 行 → 返回 1000 + `truncated=true`；HTTP 慢响应 3.0s → 503；SQL `pg_sleep(6)` 3.1s → 503；均不半截返回 |
| AC-DA-08 | PASS | 凭据 env 缺失 → 422 且指名 env 变量（AC-DA-08 明示 422「声明非法」/503「外部」均可），日志/DB/schema/bundle 零凭据值命中 |
| AC-DA-09 | 未检查 | node 模式深度引用校验需 sidecar :9100（容器网络内），本批 QA 从宿主机无法触达；structural 模式行为已实测，单测覆盖见 mvn 192/192 |
| AC-DA-10 | PASS | bundle 含模型/连接/查询声明，业务行 marker `QA2-*` 与凭据值零命中；历史 release 按快照解析由 ReleaseService.readBundle 唯一验签边界保证（代码核对） |
| AC-DA-11 | PASS | `data_rows`/`data_connections` 均在 `TENANT_TABLES`；首列 `tenant_id`；具名唯一索引 `uq_data_row_tenant_id`/`uq_conn_tenant_id` 的 indexdef 均以 `(tenant_id, id)` 打头（psql 直查） |
| AC-DA-12 | PASS | 有效 API Key（真实创建，明文仅内存）调用 GET 数据行与 #27 均 404 `NOT_FOUND` |

**#22–26 补充**：ETag 读 `v1`、软删 200、重复删 404、软删后 GET 404、`filter` eq/contains/gt 与 sort 白名单 9/9 符合期望（越界 400 不 clamp）。

---

## 4. 发现项

### P1-1（需修）：非数字 `gt` 过滤值触发 500 `INTERNAL_ERROR`，应为 400

- **复现**：`GET /api/v1/apps/{appId}/data/qa_blob?filter=amount:gt:not-a-number`（amount 为 number 字段）
- **实测**：`500/INTERNAL_ERROR`；复验 2 次均复现（`v1-results.json`、`retest-results.json`）
- **根因证据**：`core-platform.log:58-66` — `PSQLException: invalid input syntax for type numeric: "not-a-number"`，SQL 为 `(data->>?)::numeric > ?::numeric`；`DataRowService.parseFilters` 只校验操作符与字段是否声明，未校验 filter 值的字面量类型，DB 转换异常冒泡到 `GlobalExceptionHandler` 兜底 500
- **契约依据**：`P4-SPEC-DATA.md` §4.2 #23 错误码明确 `VALIDATION_FAILED`(400)；§4.2「不在白名单/字段未声明 → 400，不静默忽略」
- **建议修复**：在 `parseFilters` 按字段 `type` 对 gt 值做数字解析（失败即 `badRequest`）；或 mapper 捕获转换异常映射 400。修复后仅需复验本条 + 正常 gt 回归

### P1-2（需修）：跨模型路径可软删他模型的行

- **复现**：在模型 `qa_blob` 下行 `rid`；调用 `DELETE /api/v1/apps/{appId}/data/qa_order2/{rid}`（qa_order2 是同一 app 的另一已发布模型）
- **实测**：`200`，行被软删；复验 2 次均复现
- **根因证据**：`DataRowService.delete` 只调用 `models.model(appId, modelId)` 验证模型存在，随后 `rows.softDelete(appId, rowId)` 未比对 `current.modelId()`；对照 `get`/`patch` 均有 `if (!modelId.equals(row.modelId())) notFound()` 的防跨模型探测
- **契约依据**：§4.1「归属：全部端点 URL 含 `{appId}`」+ §4.2 #24 已确立「模型不匹配 → 404」的端点语义；同一 app 内跨模型误删属非预期数据修改
- **建议修复**：`delete` 先 `findById` 并校验 modelId 匹配，再软删（仍保持重复删 404）。修复后复验本条 + 正常删/重复删回归

### Advisory-1（P2，登记）：compose 未透传 C2 环境变量，platform 模式在交付部署拓扑中不可达

- **事实**：`dimlu-core/docker-compose.yml` 与 `.env.example` 均无 `DIMLU_C2_DATA_MODE` / `DIMLU_C2_HTTP_ALLOWLIST`；`docker inspect dimlu-core` 的 env 中零命中；`application.yml` 默认 `demo`
- **影响**：JAR 代码支持 platform（本次通过 JVM env 实证），但按交付文档 `docker compose up -d --build` 起的栈只能跑 demo；需在 compose `environment` 增加两项并在 `.env.example` 注释用途
- **判定**：部署配置缺口，非实现缺陷；不阻断本批代码验收，须写入交付说明

### Advisory-2（P2，登记）：静态 SQL 模板含 `OR 1=1` 未拒

- **事实**：`SELECT ... WHERE 'a' = 'a' OR 1=1` 静态模板返回 200；`${}`/多语句/DDL/DML 均 422 拒绝
- **判定**：无 `${}`/用户插值，参数绑定路径已证安全（DROP 串作参数不执行）；契约 §2.4 只禁插值与多语句/DDL/DML，故不判缺陷。首轮把静态 `OR 1=1` 纳入 422 期望属 QA 口径过严，已归档 `v1-results.json` 并登记修正理由

---

## 5. 回归四件套与门禁

| 项 | 命令 | 结果 |
|---|---|---|
| 后端测试 | `mvn -o test`（dimlu-core，独立跑） | EXIT=0；**Tests=192, Failures=0, Errors=0, Skipped=0**（`mvn-test.log`） |
| vitest | `npm run test` | EXIT=0；**184 files / 2528 passed / 3 skipped**（3 skip 为 HEAD 既有，见下） |
| 前端构建 | `npm run build` | EXIT=0，`tsc --noEmit && vite build` 成功（`build.log`） |
| 工程门禁 P0 | `gates_engineering.py --root . --min-sev P0` | **P0 0 · 命中 0/38**，EXIT=0（`gates/gates-run.log`） |
| 工程门禁全量 | `gates_engineering.py --root . --json` | P0 0 · **P1 47 · 命中 10/38**，EXIT=1；47 = C7 基线 44 + 3 处新文件机械误报（见下） |
| 测试反作弊 | `gates.py testdishonest` | FAIL 3 —— `tests/data-definition-authoring.test.tsx:638/668`、`tests/project-storage-acceptance.test.tsx:234` 的 `it.skip`；三处均在 HEAD 中已存在（`git show HEAD:...` 计数 2/1），本批 `git status -- tests/ dimlu-core/src/test/ scripts/gates/ docs/specs/` 全空 → **存量基线，非本批引入** |
| G 系列全量 | `gates.py` | 6/20 通过（G01/G02/G03/G07/G09/G13/G19 等均为前端存量基线；本批前端零 diff，G15 改动范围 PASS） |
| 依赖审计 | `npm audit --omit=dev --audit-level=high` | **未检查**：registry.npmmirror.com 返回 `NOT_IMPLEMENTED`，非通过（`npm-audit.log`） |
| 评审替代覆盖 | `review_coverage.py` | FAIL 25%：项目级 `evidence/qa-*.md` 缺失且门禁快照未全绿；本批对抗审查证据落 `outputs/c2-acceptance/`，未为刷指标写入 `evidence/`（`gates/gates-full-and-audit.log`） |

**3 处新增 P1 门禁误报裁决（不删规则，逐条说明安全理由）**：
1. `DataQueryController.java:40`「列表查询无上限」— #27 返回由 `DataQueryService` 限 1000 行，动态实测 1005 → 1000 + `truncated=true`（`limits.log`）。
2. `SqlTemplateExecutor.java:97`「列表查询无上限」— 命中的是 `:param` 参数名列表，非查询结果集；结果集有 `setMaxRows(1001)`。
3. `DataRowService.java:1`「offset 分页缺游标」— 契约 §4.2 固定 `{items,total,page,limit,hasMore}`、limit≤100，offset 分页为契约要求。

---

## 6. 测试完整性与改动影响

| 检测项 | 结果 | 证据 |
|---|---|---|
| 测试文件删除/断言下降 | 通过 | 本批未改任何既有测试；新增 4 个 data 测试文件共 40 处 assert |
| 新增 skip/xfail | 通过 | 新增 data 测试中 `@Disabled/@Ignore/skip` 零命中（唯一 `.skip` 是 FakeRows 的分页 API） |
| 框架配置/阈值篡改 | 通过 | `git diff` 无 test/gate/spec 文件变更 |
| 改期望值凑绿 | 通过 | 首轮 10 FAIL 原样归档 `v1-results.json`；8 项口径修正逐条附契约依据；2 项真实缺陷复验仍 FAIL，期望值未改 |
| 反作弊/对抗 | 通过 | 注入 `'; DROP TABLE data_rows; --` 作绑定参数，断言表仍存在；跨租户 token 访问 A 的数据断言 404 |

**改动影响分析**：本次仅验收 C2 新增数据面（21 个 data 包文件 + 两表 DDL + 错误码 + TenantLineConfig）。高风险旧行为为 demo 页/既有 API 逐字节一致、C7 key 态开放面、租户隔离与 bundle 验签——均有动态断言，回归率 0（未见由绿转红的旧行为）。

**best_so_far**：QA 脚本首轮 3 次启动失败均为宿主环境/QA env 口径（Tomcat tmpdir、Winsock env、容器 host 的 JDBC URL），已修正脚本（非产品代码），原始日志 `v1-*` 保留；产品行为未出现「先通过后回退」。

---

## 7. 覆盖四态声明

| 状态 | 范围 |
|---|---|
| 检查过无问题 | AC-DA-01/02/03/04/05/06/07/08/10/11/12；#22–26 全语义；三执行器；租户/API Key 隔离；bundle 边界；凭据卫生；回归四件套 |
| 已修并复检 | 本批无产品修复；后端注记 N-6 的异步线程上下文缺陷经 #27 model 查询 + 跨租户 404 验证修复有效 |
| 发现未解决 | P1-1、P1-2（§4）；Advisory-1/2 |
| 未检查 | AC-DA-09 node 深度校验（sidecar 容器网络不可达）；UI 走查/视觉/无障碍/Lighthouse（本批前端零 diff，不适用）；npm audit（registry 不支持）；5s 预算并发压测（仅单请求实测 3s 外部超时） |

**角色测试**：本批为后端 API 验收，无界面改动；「老手/新手/无障碍/找茬/手机」五镜中的 UI 走查不适用；以「找茬」视角执行了 held-out 注入/越权/跨模型用例。

---

## 8. 生产就绪记分卡（七维，取最低档）

| 维度 | 档位 | 证据 |
|---|---|---|
| 测试 + 回归 | Silver | 192 + 2528 + build + 53 项独立黑盒断言，回归率 0 |
| 契约 | **Bronze** | 2 项 P1 契约不一致（500 代 400、delete 口径），AC-DA-09 未实测 |
| 安全 | Bronze | 注入/SSRF/越权实测通过；npm audit 与 node 深度校验未检查 |
| 无障碍 | 不适用 | 无 UI 改动 |
| 性能 | Silver | 1000 行上限 + truncated，3s/5s 分层超时实测 |
| 可观测 | Bronze | 结构化日志与 requestId 存在，无 SLI/SLO/告警证据 |
| 发布安全 | Bronze | 可回退（DDL + 数据清理有脚本），但 compose 未透传 platform env |
| **总档** | **Bronze** | 未达商业生产 Silver 门槛，与 §1 裁决一致 |

---

## 9. 证据索引

```
outputs/c2-acceptance/
  QA-REPORT.md                 本报告
  qa_c2_harness.py / qa_c2_run.py / qa_c2_retest.py / qa_c2_limits.py   QA 独立脚本（不修改项目源码）
  results.json / v1-results.json / run-acceptance.log / v1-run-acceptance.log   首轮 39 项（原始保留）
  retest-results.json / v1-retest-results.json / v2-retest-results.json / retest.log / v1-retest.log / v2-retest.log   定向复验
  limits-results.json / limits.log   1000 行与超时专项
  bundle-snapshot.json / v1-bundle-snapshot.json   bundle 边界证据
  illegal-mode.log / core-platform.log / core-demo.log / core-retest.log / core-limits.log   实例日志（已脱敏）
  mvn-test.log / vitest.log / build.log / frontend-regression.log   回归四件套
  gates/gates-run.log / gates/engineering-full.json / gates/gates-full-and-audit.log   门禁原始输出
  npm-audit.log   依赖审计失败证据
  qa_c2_p1_verify.py / p1-verify.log / core-p1-verify.log   两项 P1 修复后定向复验（QA 独立）
  retest-results.json（复验版，8/8 PASS）/ v3-pre-fix-retest-results.json / v3-pre-fix-retest.log   修复前证据归档
```

---

## 10. 修复后定向复验（最终裁决）

- 复验时间：2026-12-14；基准：`dimlu-core/target/dimlu-core.jar`（mtime 23:24:42，晚于修复源码 23:23:47；class 内确认含修复字符串 `filter value must be numeric for gt operator`）。
- 独立性：**不采信后端/主控自检**，QA 用新 jar 在宿主机 JVM 独立起 platform 实例（:18085）、自签 JWT、随机 tenant/app，按原复现路径黑盒断言；原始输出 `p1-verify.log`、`core-p1-verify.log`，结果 `retest-results.json`。

| 复验项 | 期望 | 实测 | 结论 |
|---|---|---|---|
| 非数字 `filter=amount:gt:not-a-number` | 400 `VALIDATION_FAILED`（原 500） | 400 / `VALIDATION_FAILED` | PASS |
| 正常 `filter=amount:gt:1` | 200 且命中 | 200 / `total=1` | PASS |
| 跨模型 `DELETE /data/qa_order2/{qa_blob rid}` | 404 `NOT_FOUND`（原 200） | 404 / `NOT_FOUND` | PASS |
| 被拒删除后原行仍可读 | 200（未被软删） | 200 | PASS |
| 同模型正常 DELETE | 200 | 200 | PASS |
| 重复 DELETE | 404（重试安全） | 404 | PASS |
| 发布链前置 / 行存在前置 | 全链 201/200；GET 200 | 均满足 | PASS |

**结果：8/8 PASS，0 FAIL；复验日志零 `INTERNAL_ERROR` / 零 numeric cast 异常。**

### 最终裁决

**verdict = PASS，可交付。** 初验 §1 的「不通过」与 §4 的 P1-1/P1-2 状态更新为「已修并复检通过」；两项缺陷在 §7 四态中从「发现未解决」移入「已修并复检」。主控复核的 mvn 193/193 与 QA 的 8/8 定向黑盒一致，QA 按要求未做全量重测。Advisory-1（compose 未透传 C2 env）、Advisory-2（静态 `OR 1=1`）及「未检查」项保持登记，不构成 C2 交付阻断。

生产就绪记分卡更新：**契约档 Bronze → Silver**（两项契约不一致已清零，AC-DA-09 仍未实测）；安全/发布安全的 Bronze 源于项目级 `npm audit` registry 不可用与 compose env 透传缺口，均已在交付说明登记，非 C2 代码缺陷。**C2 批次代码面 PASS 可交付。**

一次性复验资源已清理：`data_rows=0`、`app_qa2=0`，JVM 已停止；修复前证据归档 `v3-pre-fix-*`，未改期望值。

— 严过关
