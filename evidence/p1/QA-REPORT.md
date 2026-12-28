# 质量报告 — Dimlu P1 最小发布闭环（独立验收）

评审人：QA 严过关 | 日期：2026-11-30 | 性质：独立验证，不复述开发自报 | 裁决：**FAIL（P0 缺陷 1 项 D-01）**

## 概览

| 指标 | 值 | 目标 | 结论 |
|---|---|---|---|
| 冒烟测试（后端 mvn test） | 13/13，exit 0 | 通过 | ✅ |
| 冒烟测试（前端 npm test） | 176 文件 / 2451 通过 / 3 skipped，exit 0 | 通过 | ✅ |
| npm run build（tsc+vite） | exit 0 | 通过 | ✅ |
| P0 缺陷 | 1（D-01 ETag 契约） | 0 | ❌ |
| P1 缺陷 | 0 | — | ✅ |
| 回归率 | 0（5 个 P1 新测试文件 0 skip，存量 3 skip 未变） | 0 | ✅ |
| 测试完整性反作弊 | 通过（无新增 skip/删断言/改期望） | 通过 | ✅ |
| 工程门禁 P0（dimlu-core） | 38/38 PASS，exit 0 | 0 命中 | ✅ |
| 契约 11 API 一致性 | 9 条调用一致；2 条后端有前端没用（flag-gated） | — | ✅ |
| 状态机 4 允许/7 禁止 | 全部符合 | 通过 | ✅ |
| E2E §11（真实 PG/Redis/RustFS，18080） | 9 步全过；step5 脚本因 D-01 得到 400（期望 409） | 全过 | ❌ |
| 前端可见性（三选一/导入提示/会话挂载） | 挂载 + DOM 测试通过 | 通过 | ✅ |
| 备份恢复演练（AC-25） | 未执行（脚本存在，无演练记录） | 需演练 | ⚠️ advisory |

## 独立执行命令与真实输出（均在 evidence/p1/ 留痕）

| 命令 | 输出文件 | 结果 |
|---|---|---|
| `cd dimlu-core && mvn test` | mvn-test.log | Tests run: 13, Failures: 0, Errors: 0, Skipped: 0; BUILD SUCCESS |
| `npm test` | npm-test.log | 176 passed / 2451 passed \| 3 skipped |
| `npm run build` | npm-build.log | built in 5.55s, exit 0 |
| `gates_engineering.py --root <core> --min-sev P0` | gates-engineering-backend-p0.log | 38 PASS, exit 0 |
| `gates_engineering.py --root <monorepo> --min-sev P0` | gates-engineering-p0.log | E29/E30/E33 命中（误报，见 gate-adjudication.md）|
| `gates.py --root <项目根>` | gates-ui.log | 5/20 PASS（存量问题，见裁决文件）|
| `docker compose up -d postgres redis rustfs` | docker-up.log | 3 容器 healthy |
| `psql -f drop.sql && psql -f schema.sql` | db-reset.log | 6 表 + 索引建成 |
| `mvn spring-boot:run`（18080）| backend-run.log | Started；RUSTFS_PROBE 必需项全 true，含 AnonymousGetDenied=true |
| §11 E2E curl 链 | e2e-full.log / e2e-errors.log / e2e-import.log | 见下 |
| AC-17 fail-fast | failfast.log | 缺 DIMLU_P1_TENANT_ID → APPLICATION FAILED TO START，指名 dimlu.tenant-id |
| AC-04 非法 schema | e2e-errors.log | 422 + issues（JSON Pointer `$.schemaVersion`）|
| AC-20/21 导入冲突/noop | e2e-import.log | 409 附 serverHash+localHash+serverVersion；重放 200 noop |
| §11 step5 原样脚本 | etag-contract.log | `ETAG=[v4]` → `HTTP=400`（期望 409）|

## P0 缺陷清单

### D-01（P0 致命·契约）PUT draft 的 ETag 缺引号，违反 §4.2/AC-02，并使 §11 step5 脚本失败

- **违反项**：P1-SPEC §4.2 #3「200 ... + `ETag`」与 §4.1「`If-Match: "v<version>"`」、AC-02「返回 `ETag: "v<n>"`」，要求 ETag 形如 `"v1"`（带双引号）。
- **证据 1（代码）**：`dimlu-core/src/main/java/dev/dimlu/core/draft/api/DraftController.java:50` = `.header(HttpHeaders.ETAG, "v" + result.version())`，无引号；GET 分支同文件:66 也无引号。
- **证据 2（curl 原始头）**：`evidence/p1/put-headers.txt` 与 `etag-contract.log`：`ETag: v1$`（cat -A 显示无引号）。
- **证据 3（§11 step5 原样脚本）**：`etag-contract.log`：脚本 `ETAG=$(curl -sD - ... | grep -i '^etag:' | awk '{print $2}')` 得到 `v4`，再 `If-Match: $ETAG` → `HTTP=400`，响应体 `expected If-Match: "v<version>"`。契约 §11 期望 409。
- **期望**：`ETag: "v<n>"`（带双引号），从而 §11 step5 脚本把该值原样回传时，`DraftService.parseIfMatch`（DraftService.java:38-44，正则 `"v\\d+"`）能解析，触发 AC-03 的 409 `REVISION_CONFLICT` + currentVersion。
- **影响**：规格 §11 是其自身 DoD（"规格收尾即验收"），按字面执行即失败；任何依赖标准 ETag 语义（把返回 ETag 原样回传 If-Match）的客户端都得到 400 而非 409。前端当前用 `versionFromETag` 宽松正则 + 自造 `"vN"` 绕过，掩盖了该缺陷，但契约本身被破坏。
- **修复建议**：DraftController.java:50 与 :66 改为 `.header(HttpHeaders.ETAG, "\"v" + result.version() + "\"")`，并补一条断言返回头为带引号 ETag 的回归测试。
- **复现步骤**：见 `evidence/p1/repro-D01.sh`。

（无其他 P0/P1 缺陷。）

## Advisories（不阻断）

- **A-01**：§4.2 #1/#2（POST/GET apps）前端无客户端。当前 `VITE_DIMLU_SERVER_DRAFT` 默认关闭，前端 app 走本地 ApplicationDirectory；联调开通前需决定是补 apps 客户端还是维持本地权威。
- **A-02**：前端 appId 为 `application-N` 等字符串，后端 `{appId}` 绑定 UUID；serverDraft 模式下需先做 appKey→UUID 映射（调 #1），当前无此映射。默认关闭故不触发。
- **A-03**：AC-25 备份恢复演练无执行记录（scripts/restore/ 脚本存在）。交付前应实际演练一次并把输出留痕。
- **A-04**：`packages/editor/project-storage.ts` 535 行 > AC-24 的 300 行上限（既有文件本次改造）。需拆分或登记豁免。
- **A-05**：G 系列 UI 门禁 5/20，存量技术债（emoji/硬编码色/圆角/字号/响应式），非本次 P1 新增；建议单独立项。

## 生产就绪评级（7 维）

| 维度 | 档 | 证据 |
|---|---|---|
| 测试 + 回归 | Silver | 独立跑 mv/npm 全绿；回归率 0；但 D-01 无回归测试 |
| 契约 | **Bronze** | D-01 破坏 AC-02/§11；9 条调用一致但 ETag 不符 |
| 安全 | Silver | 后端 E29/E30/E33 P0 零命中；tenant 6 表单租户、fail-fast、日志不泄敏、匿名探测拒绝 |
| 无障碍 | Silver | 三选一弹窗为原生 button、焦点可见、DOM 测试覆盖（8 tests）|
| 性能 | Bronze | 未跑 Lighthouse/P95（本次范围外，声明未检查）|
| 可观测 | Silver | requestId 贯穿，日志带 MDC，响应不泄堆栈 |
| 发布安全 | Bronze | AC-25 演练未执行 |
| **总档（取最低）** | **Bronze** | 契约 Bronze 阻断商业生产 |

## 上线建议
**不通过** — 存在 1 项 P0 契约缺陷 D-01，规格 §11 DoD 脚本按字面执行失败；须修复 + 补回归测试后复验。生产就绪总档 Bronze，未达 Silver。
