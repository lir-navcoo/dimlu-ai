# Dimlu 项目状态

- 更新日期：2026-12-28
- 当前阶段：P2–P6 能力补齐 + 全局评审整改已完成主要代码项；生产放行 **NO-GO**（仅剩用户侧 P0-2 调度注册与 D-05 离线封存）。
- 模式：系统模式 | 小组档（本轮：商业化对齐收口 — 决策链/证据入库/恢复演练/TT 真实 Chrome 裁决）
- 目标：打通「搭一页 → 存到后端 → 发布 → 打开 workbench 看到恰好那一版」，并对标低代码平台补齐业务能力

## 当前进展（2026-12-23）

- **已交付并推送**：全局评审整改 7 个提交（`1aa5f42` P0/P1 修复、`4a3b579` 消假绿三项、`57ec479` A-2 收敛、`77f577e` ADR-0020、`6054973` E 规则端点级 scope、`9c80f8c` 真库 E2E 入 CI、`5ade4cd` env 模式退役、`7ce94f7` F-02 回流修复）。
- **主证据路径**：`outputs/global-review/COMMERCIAL-READINESS-20261228.md`（商业化对齐总账，含放行条件）、`outputs/global-review/GLOBAL-REVIEW.md`、`outputs/global-review/REMEDIATION-20261220.md`、`outputs/global-review/FIRST-LOAD-FEASIBILITY-20261221.md`、`docs/specs/P5-SPEC-ENV-RETIREMENT.md`、`docs/decisions/ADR-0020-review-errata-20261220.md`、`docs/decisions/ADR-0021-env-retirement-errata.md`、`scripts/e2e/`、`.github/workflows/e2e.yml`。
- **验证基线**：后端 **324/324**（P2 治理批 +9）、前端全量 **213 文件 2737 通过 / 0 跳过**（it.skip 清零）、tsc 0、build 链通过、工程门禁 P0 0/38 + E 双基线 38/38 + G 21/21、真库 E2E 19/19（含 A-2 deadletter→failed 真库冒烟）、RBAC 单点检查真实仓库 OK / 假阴性夹具命中 12 处。
- **2026-12-23/24 已闭环**：后端 P2 治理批（P2-1..P2-6，`bd4e93d`，QA 变异复验 PASS）；前端 P2 治理批（一）（F-05/06/09/10/12，`8338732`）；前端 P2 治理批（二）（F-07 分期一 / F-08 / F-11，`b95fd44`）。详见 `REMEDIATION-20261220.md`。
- **2026-12-27 契约与门禁真实性收口批（未提交）**：G08 图标库锁 lucide-react 对齐 P1-SPEC AC-24（消除 RemixIcon 假红 + 3 处本地 `MaterialIcon` 误判，双向自检夹具）；`docs/api/openapi.yaml` SignedBundle 空 schema 补 11 字段 + 新增 `SignedBundleOpenApiContractTest` 2 例防漂移；新建勘误 `ADR-0022-flowhashes-contract-errata.md` 统一 `bundle.flowHashes[flowId]` 口径并修 spec/schema/Java 注释；core healthcheck 升为 HTTP `/actuator/health` 200 探测；补根目录 `ROUTER.md`。验证：后端 307/307、前端 213 文件 2737/2737（0 pending，首轮 3 项负载偶发超时，独占复跑全绿）、tsc/build EXIT=0、P0 0/38 + E 38/38 + G 21/21、RBAC OK。
- **2026-12-27 D-04 部署可靠性与故障可观测批（未提交）**：`scheduled-backup.sh` 全失败分支统一 `notify_failure` + 可选 `DIMLU_BACKUP_ALERT_WEBHOOK` JSON 告警（投递失败不掩盖原失败）；新增 `check-backup-freshness.py`（.last-success + 最新产物 mtime，默认 600s=2×RPO，exit 0/1）；nginx 条件 HSTS（仅 HTTPS / X-Forwarded-Proto）+ nosniff + Referrer-Policy，实测 HTTP 无 HSTS、HTTPS 转发有 HSTS；新增 `docs/runbooks/observability-bronze.md` SLI/SLO 与值班动作。验证：后端 307/307、前端 214 文件 2743/2743、build EXIT=0、P0 0/38 + E 38/38 + G 21/21、nginx -t 通过。当前备份新鲜度实测 ALERT（上次成功距今约 7.8 天，符合 P0-2 调度未注册的预期，非脚本误报）。
- **2026-12-27 方案 C 首屏预算契约重签 + D-05 离线封存工具**：主理人授权方案 C，新建 `ADR-0023-first-load-budget-contract.md`（旧 180KB 退役，三层契约 main ≤350KB + 入口静态图 ≤500KB + lazy 独立 ≤250KB），`check-first-load-budget.mjs` 与 `tests/first-load-budget.test.ts` 同步（4/4，真实 dist 342.2 / 494.1KB，`--strict` EXIT=0）；新增 `dimlu-core/scripts/backup/escrow-master-key.py` 并登记 `credential-vault-runbook.md` §0.2。两批（`9ed17ca`、`8479274`）已于 2026-12-28 推送 main。
- **2026-12-28 CI 门禁矩阵补齐**：新增 `.github/workflows/ci.yml`（后端 Maven 全量、前端 `npm ci` + build/三层预算 + 全量单测、P0 工程门禁 38 + E/G 双基线自检 + RBAC 单点），补齐此前 CI 只跑真库 E2E 的假绿缺口；登记进 `docs/deployment.md` §15 与 `ROUTER.md`。提交 `1b3076b` 已推送。
- **2026-12-28 真库 E2E 覆盖扩展（`0976f55`）**：`scripts/e2e/live-smoke.mjs` 从 19 checks 扩到 **33 checks**，新增 C6 导出（`X-Dimlu-Export-Total` 与 CSV 行数一致 + 中文行值）、C4 membership、C7 含写开放 API（key 读/写、数据面/连接面/授权面 404 隐藏、Bearer+X-Api-Key 400、吊销 401）、C5 加密列（`credentialSource=encrypted` 且不回明文）；`scripts/e2e/run-e2e.sh` 动态探测 hook 端口 + 唯一网络名 + `E2E_PREFIX`，规避 Windows Hyper-V 保留端口与残留网络。隔离栈实测 **33/33、EXIT=0**；登记 `docs/deployment.md` §15。
- **2026-12-28 证据入库与决策链收口（`ed9844e`、`3e1f774`）**：`.gitignore` 排除 4G `outputs/` 与 60M `evidence/` 二进制，仅放行 61 份文本评审/QA 证据入库；补 `ADR-0007-spring-cloud-bom-lock.md`（闭合 BOM 2025.0.3/Boot 3.5.14/Tomcat 10.1.59 锚定与 ADR-0004 双预留作废），为 12 份 ADR 补「关联决策」/状态勘误，同步 `P1-SPEC.md`、`pom.xml`、`docs/architecture.md`、`ROUTER.md`；C5 O1–O4 正式登记进 `P4-SPEC-INTEGRATION.md` §16.6，其中 **O4 空 revisionId 500 已修**（`@NotNull + @Valid` + 服务层空值防御 → 400 `VALIDATION_FAILED`，`ReleaseListApiTest.emptyRevisionIdReturns400Not500`）。
- **2026-12-28 当前 schema 恢复演练**：一次性 `postgres:16.16` 隔离栈执行 `schema.sql` → `pg_dump -Fc` → `dropdb` → `pg_restore --exit-on-error` → 回读，16 表、`data_connections.credential_cipher`、`ck_conn_cred_exclusive`、`flow_deployments.bpmn_hash`、加密连接行、JWT 种子用户全部无损恢复；证据 `outputs/restore-drill-20261228/DR-DRILL-REPORT.md`，闭合全局评审「恢复演练证据早于 C5/C6 schema」。
- **2026-12-28 F-07 分期二真实 Chrome 裁决**：用真实 Chrome 对构建产物下发 `require-trusted-types-for 'script'` 实测 `/` 首屏崩溃（`This document requires 'TrustedScript' assignment` + `EvalError`，根因 **Ajv `new Function` 动态编译 schema**，非 `template.innerHTML`）；结论维持 CSP 一期、二期明确不启用并记录真实证据 `outputs/global-review/TT-CHROME-EVIDENCE-20261228.md` 与 `docs/deployment.md` §14，不写「已闭合」。

## 待决策（每条带推荐项）

1. P0-2 备份调度注册 — `schtasks.exe` 受安全策略黑名单拦截（不可绕过），需用户本机管理员 CMD 执行（命令见 `REMEDIATION-20261220.md`），再用 `check-backup-freshness.py --json` 复验 RPO≤5min。
2. D-05 主密钥同域副本 — 已备 `escrow-master-key.py`（拒绝仓库/备份域、收紧 ACL、只打印指纹），需用户插离线介质执行封存 + `--check` 后手工移除 `outputs/backup-log/master-key-backup.env`。
3. F-07 分期二 Trusted Types — **已真实 Chrome 实测裁决：不启用**（Ajv `new Function` 动态编译在 TT 下直接阻断首屏；须换解释型校验器才可重开，见 `TT-CHROME-EVIDENCE-20261228.md`）。非待办，登记为已知边界。

## 下一步（≤3 条）

1. 用户侧执行 P0-2 调度注册 → 复验备份新鲜度 OK 后评估转 GO。
2. 用户侧执行 D-05 离线密钥封存 → 移除同域副本。
3. 生产 TLS 终止由前置 LB/反代承担并透传 `X-Forwarded-Proto`（nginx 条件 HSTS 已就绪）。

## 已完成（路径）

- `docs/decisions/ADR-0001-backend-stack.md` — 已被取代，保留为演进记录
- `docs/decisions/ADR-0002-java-backend-architecture.md` — Java 架构：语义权威留 TS、状态与引擎权威留 Java
- `docs/decisions/ADR-0003-infrastructure-stack.md` — Spring Cloud 技术栈、RustFS、MyBatis-Plus、服务端草稿
- `docs/routing-plan.md` — appId 前置 + mode 的路由规划
- `docs/tech-stack.md` — 完整技术栈清单
- `docs/setup-env.md` — Windows 环境搭建教程（本机已验证：JDK21/Maven3.9.16/Nginx1.31.10/Docker29.9.3/Compose5.7.1）
- `LICENSE` — Apache-2.0

## 已定决策（不再讨论）

- 后端 Java + Spring Cloud BOM，初期单 JAR，无注册中心/配置中心/网关服务
- ORM MyBatis-Plus，数据库 PostgreSQL，缓存 Redis，对象存储 RustFS（S3 兼容）
- 草稿上服务端；状态机 Draft → Revision → Release → Pointer；workbench 指向 Pointer
- 流程引擎 Flowable（最终选型待拍板，但不在 P1）
- 浏览器 CSR，无 SSR；微前端只做路由级边界，不远程加载
- 路由：`/:appId/{editor,admin}/*`、`/:appId/{workbench,preview/*}/...`、`/admin/*`；不兼容旧链接

## 待决策（每条带推荐项）

1. 流程引擎最终选型 — 推荐 Flowable；仅团队有 Camunda 7 积累才改。P1 不阻塞。
2. 后端测试栈 — 推荐 JUnit 5 + Mockito + Testcontainers。
3. CI/CD — 推荐 GitHub Actions + 容器镜像构建；P4 前定即可。

## 已拍板（2026-11-29）

- 数据库迁移工具：**P1 不引入**，用 `db/schema.sql` 手动初始化，表结构稳定后再决定 Flyway/Liquibase。
- 备份目标：**RPO ≤ 5 分钟 / RTO ≤ 30 分钟**，AC-25 为必做验收项。
- 契约产物：`docs/specs/P1-SPEC.md`（架构师签发，后端不得单方改字段）。

## P1 当前进展

- 已落地：[技术 Spec](docs/specs/P1-SPEC.md)、[后端控制面](dimlu-core/)、[前端路由](src/router/)、[Draft 与发布 API 客户端](src/api/)、[首轮 QA 证据](evidence/p1/RoleVerdict.md)。
- D-01：独立黑盒复验及证据复核均通过。匹配版本保存返回 200 和带引号的 ETag；重放旧版本返回 409 + `currentVersion=2`，最终文档仍为 V2。单项裁决与原始响应见 [D-01 复验记录](evidence/p1/d01-reverify-20261130/README.md)，不覆盖 P1 整体。
- 浏览器闭环（#21/#23/#30/#36）：前端修复 `src/api/client.ts:131` 的默认 fetch 接收者，改为通过 `globalThis.fetch(input, init)` 调用；严格 receiver 回归及关联发布链路共 26/26 通过，TypeScript 检查退出码 0，前端另报发布链路五组 39/39。历史失败裁决仍保留于 `evidence/p1/browser-112-blocked-20261130/RoleVerdict-chrome-20261201.md`。修复版 Chrome 通过文本物料获得焦点后按 Enter → 页面末尾 → 确认放置，在新建测试应用中看到 `P1 V1`。首次点击发布显示 `Failed to fetch`，此后确认隔离前后端原进程均退出，Tomcat 未记录 `POST /api/v1/apps`；Preview 原端口已恢复到 HTTP 200。恢复 §11.2 后端所需的 QA Release 只读查询被拦截后已停止；不重试、不变更原签名密钥，QA 容器及数据原样保留。旧日志仅证明未观测到本轮 POST，不能推断数据库无 Release；需在授权环境加载原签名配置，或取得获准的只读结果后决定启动配置。后续 #37 解阻且 QA 以持久前台 shell 保持后端存活后，§11.2 已真实 Chrome 六步 PASS（证据 `evidence/p1/browser-112-20261202/RoleVerdict.md`）：POST /apps 201 返回 UUID 2de5a411-65a3-45ca-88df-db65b8b7a76c；V1 发布后 Workbench 显示 V1；仅保存 V2 刷新仍 V1 且无发布写入；发布 V2 后显示 V2；Pointer/Release/bundle/schemaHash 交叉一致；本地未发布 App 负向用例通过。初始环境阻断记录保留。
- AC-25（#28/#31）：已在 Python 3.13.14 与本机 Docker 29.9.3 上完成一次全新、隔离、合成数据演练，结果 PASS：联合 RPO 4.942 秒、完整 §11.1 RTO 24.258 秒；目标分别 ≤300 秒 / ≤1800 秒。本轮证据目录为 [ac25-ea3f9f090078-drill](evidence/p1/ac25-ea3f9f090078-drill/)，计时见 `timing.json`，恢复后的 API 全流程见 `recovered-spec-11.1.log`。演练用全新 ac25-* 容器、网络和卷，不复用既有 QA/旧演练资源；通过轮次容器已停止，资源与证据保留。首轮 `ac25-335db8d36b66` 在 pg_basebackup 因隔离复制认证失败，保留以供检查；修复仅在新 run 的专用源 PostgreSQL 增加 replication pg_hba 规则并 reload 后，第二轮通过。AC-25 本地隔离验收通过；不等于生产恢复能力证明。
- 工程门禁与规格证据（#32 → #33）：#32 只读归因完成。E33–E38 双向夹具退出码 0；E01–E32 双向自测加入 E16/E29/E30 误报回归样本后仍 33/33 通过。正式 P0 门禁已用精确项目级排除项收敛：排除已确认的第三方 Taste Skill 包和 Maven `target` 生成物，不放宽 P0 等级；`outputs/gates-engineering-p0-20261202-lead2/result.json` 显示 status=completed、38/38、P0=0，退出码 0，纳入 476 / 排除 15,681 / 读取失败 0。QA 独立审计复跑 `outputs/gates-engineering-p0-20261202-qa/` 同样 exit 0，RoleVerdict 见 `evidence/p1/engineering-gate-20261202/RoleVerdict.md`，确认未降阈值、未误排除业务源码。`spec_check.py --root D:/Projects/dimlu-ai` 已修复生成 bundle 超时与 P1 模式下 S09 重复扫描（P1 跳过 collect_code/S09），44.3 秒完成，退出码 0；行为证据先在 AC-12/23 补证后达到 25/26（96%），主理人签署 AC-22 对 P1 为 N/A 并回写 DoD 后达到 26/26（100%）、exit 0；架构师按当前 SHA-256 只读审计 PASS，确认未跳过真实测试、未降阈值、未隐藏缺口。S05 数据归属、金额表示、事务边界规则已通过。后端 25/25、富文本 10/10、tsc 0 均复跑通过。


- 全量测试与构建（#34）：`mvn -B -ntp -f dimlu-core/pom.xml test` 最终 25/25 通过；`npm run build -- --outDir dist-p1-verify-203533` 通过类型检查及构建，有 chunk 大小告警。与其他命令并行的首次 `npm test` 有 1 项保存恢复测试触发 15 秒超时；该用例单跑约 5.2 秒通过，且单独重跑全量 `npm test` 得到 178 个文件通过、2,462 项通过、3 项跳过。未改测试、阈值或业务代码。见 [全量验证记录](outputs/p1-full-verification-20261130.md)；不替代端到端或门禁验收。
- #41 服务端 Draft 保存集成回归：`tests/project-storage-app.test.tsx` 完整文件 10/10 通过；QA 独立裁决已通过并落档至 `evidence/p1/draft-save-app-qa-20261202/RoleVerdict.md`（仅覆盖 #39/#41 组合层与存储层，不代表 §11.2 或生产放行）。两条 advisory：UUID 固定值区分、显式 unmount→remount 复用映射，均判定不阻断。

## 最终裁决与生产放行前置

- QA 最终裁决：`evidence/p1/final-20261202/RoleVerdict.md`，`pass_with_exception`；主理人已签署例外：AC-22（optional `compile.mode=node`）对 P1 记 N/A，已回写 `docs/specs/P1-SPEC.md` 的 AC-22 与 DoD，P1 按例外口径通过。
- 生产放行裁决：[`GO-NOGO.md`](evidence/p1/final-20261202/GO-NOGO.md)，**NO-GO**。该裁决关于 AC-22 未回写的记录是采集时快照；已核对 `P1-SPEC.md` §9 / §11 的签署回写，`python3 scripts/gates/spec_check.py --root .` 复跑通过。AC-22 是 N/A，不是已实现或已测试；这一项对账不改变 QA 放行裁决。
- 依赖审计新增生产阻断（2026-12-04）：公开 npm registry 复扫退出 1，1 高危、1 低危；锁文件为 `monaco-editor@0.57.0` → `dompurify@3.4.15`。历史 #60 的无高危仅为当时的快照。已核对 Monaco 0.58.0 仍精确依赖 DOMPurify 3.4.17，落在本轮受影响区间，不能靠单独升级解决。#89/#90 只读核对已完成：官方 Monaco 0.57.0 与 0.58.0 分发包的依赖和 ESM 内置副本分别为 DOMPurify 3.4.15 与 3.4.17；#88 构建确认实际包含 3.4.15。单升 Monaco 或单改 npm 解析均不足。用户已选择隔离试点：#91 在新隔离副本验证依赖树与实际净化器引用的双层修复，保留 Monaco 0.57.0；#92 独立验收候选，验证审计、实际产物和真实编辑器/Worker。未授权合入共享工作树、部署或重试 #80。#91 已建立 442 个文件的隔离基线，源文件与两份初始副本 SHA-256 一致；基线干净安装、TypeScript 与双入口 sourcemap 构建完成，定向回归 8 文件 166/166。#91 已完成自检并冻结 `outputs/monaco-dompurify-91/release/`（早先 `candidate/dist-verified` 不再作为验收制品）；两次独立输出共 63 个文件逐字节相同。候选锁文件只变更 DOMPurify 的版本、来源和完整性三字段；候选生产依赖审计退出 0（本次报告零漏洞），TypeScript/双入口构建退出 0，定向回归 8 文件 166/166，与基线一致。产物核验在动态编辑器块正向归因到 3.5.1，未见旧副本证据；四个 Worker 生成文件与基线一致，离线开发预打包和缓存复用通过。同配置全量对照：基线与候选各 179 文件、2,472 通过、0 失败、3 pending、退出 0；首屏均 490,474 B gzip。以上仅为隔离自检，不证明真实浏览器的编辑器和 Worker 已验收；#92 已接手冻结制品，正在独立核对审计、实际模块和 Chrome 编辑器/Worker。#92 独立裁决暂未通过（`outputs/qa-monaco-92-RoleVerdict.md`）。静态核对通过：63/63 文件与冻结指纹及重建一致，生产动态块和离线开发预打包均确认新版生成归属；候选审计为原档复核，未重新查询 registry。真实 Chrome 的普通 Markdown、JS/TSX、CSS、JSON 均通过；浏览器输出与调用链支持三类语言 Worker，通用 Editor Worker 的可见功能通过但可由主线程回退产生，线程归属未证实。推荐用同一冻结制品补通用 Worker 诊断，不放宽验收。专用服务已停止，未合入、未部署、未触及 #80。用户选择补录线程证据后，已用同一冻结制品建只读诊断页并记录 Worker 创建、请求、回复和回退警告；浏览器截图/点击与隔离桌面 DevTools 任务均超时，未取得线程证据，门槛不降。[#93 首次尝试](outputs/qa-monaco-93-thread-verification.md)受浏览器工具超时限制；随后换外部 Chrome 扩展通道，在同一冻结制品的只读诊断页观察到 editor.worker 收到 `$computeLinks` 并返回同 `seq` 回复、主线程回退警告为 0，详见 [#93 后续证据](outputs/qa-monaco-93-worker-thread-evidence.md)。QA 首轮复核指出只有叙述没有机器可读原始记录；已补交 `outputs/qa-monaco-93-thread-raw/`（原始 title、可打开截图、制品指纹和未注入入口 HTTP 日志），并修正观察器 SHA 标注：当前 SHA 不是成功运行版字节，两版 `verdict()` 逻辑经 QA 复核逐字相同。QA 最终裁决 #92 为 `pass`（仅隔离试点局部验收），唯一阻断解除；advisory 保留未注入对照未完成、线程证据单一样本。用户随后授权合入共享树；#94 已按白名单合入 package.json、package-lock.json、vite.config.ts 与 scripts/monaco-purify.ts，四文件哈希等于隔离候选。共享树生产审计退出 0、六类漏洞均 0；TypeScript、双入口构建、定向 166/166、全量 179 文件 2472/2475 通过、0 失败、3 pending，产物归因确认新版 3.5.1 且旧副本否证。npm ci 与定向测试首次均遇安全删除保护，未绕过，改用不删整棵树的 npm install 和私有缓存完成。#95 独立复验最终 `pass`（局部）：影子工作树证明其余 16 个混合改动未变，公开 registry audit 复跑 exit 0 六类全 0，lock 仅三字段变，产物 6099 段新版映射且旧版否证，定向/tsc 独立复跑 exit 0。#96 共享构建真实浏览器 smoke 两次尝试均只确认首页加载；内置/外部浏览器自动化未能切到「代码 → 页面代码 → 启用页面代码」，只读诊断注入脚本也未触发 Monaco 挂载。静态加载与 server 日志不构成真编辑器通过，缺口保留。用户随后授权「卡住的问题按最优方案执行」；#80 已按新路径重启：不再用被拦的 PowerShell 子进程启动，改由运维直接执行现有隔离构建脚本，若再次被策略拒绝则留缺口不绕过。#80 已成功启动 run ca970e0087c5：同源入口 127.0.0.1:23589、JAR 23110、PG/Redis/RustFS 隔离容器与卷均带 run 标签，健康检查与同源 404 通过。运维 agent 结束后 supervisor 被回收，已用 outputs/e2e80/reconnect.mjs 从本轮容器 env 在内存重连 JAR/前端，不打印或落盘密钥；主控复验 frontend=200、深链=200、404 NOT_FOUND 无重定向。重连进程 9oNifS 保活；#81 已由 QA 在真实 Chrome + 隔离后端完成六步 E2E 并判 pass（局部）：V1 显示、只保存 V2 刷新仍 V1 且 If-Match 正确、手动发布 V2 显示 V2、未发布应用负向、首次导入清旧错误且不自动写发布链、access.log 字段合规。列表 P95=N/A（P1 无列表 API）、Redis HIT P95 未验证、RustFS 直读 P95=45.7ms 仅诊断。#97 同库双租户 404 已通过：B 租户对 A 租户 app/draft/release/bundle/pointer 的 10 个探针（含伪造头）全部 404 NOT_FOUND、data 空、无业务 token 泄漏，B 进程和端口已清理。用户授权最优路径后 #65 蓝绿本机模拟已实跑：blue/green/edge 预检与 7 项回归通过，受管 supervisor 在进程内生成四项值且未落盘，两个独立槽位健康全绿，switch blue→green→rollback 三次入口探针 200 且 X-ProdSim-Active-Slot 匹配，internal health 经边缘 404；QA 独立复核最终 pass（局部本机模拟）：两槽 health 全绿，switch green/rollback 后入口 200 且 active header 匹配，容器标签/loopback 绑定合规，受管值未落盘。#80/#81/#65 的临时栈已由主理人按标签核对后停止，卷和证据保留，所有专用端口已释放。仍未部署、未碰 #65 蓝绿/共享 QA/生产；跨租户、P95、兼容矩阵未闭合，生产维持 NO-GO。诊断端口已释放，冻结 manifest 与 worker 指纹未变。见[风险登记](evidence/p1/production-readiness-20261202/nonfunctional/tools/DEPENDENCY-AUDIT-RISK.md)。
- 已消项：陈旧发布错误和输入可访问名称已有 QA 单元/集成复验，G18 本轮复跑通过；真实浏览器复验仍待环境。Lighthouse 静态首页结果不替代业务页数据。生产恢复与签名治理均仅有方案，真实生产环境、密钥与数据未操作。

## 当前优先级（2026-12-08）

1. #98 已完成前端调查：同一冻结构建在真实 Chrome 可从右侧页面设置进入「页面代码」；逻辑深链与重复显式定位有效，未复现持续抢占，未改源码或测试。定向 78/78、TypeScript 通过；[静态服务日志](outputs/page-code-98-baseline-server.log)。[#99 独立裁决](outputs/qa-page-code-99-RoleVerdict.md)已归档，局部 PASS：真实 Chrome 实际启用、Monaco TSX 挂载，并两次由显式定位返回逻辑、再手动切回代码；定向 70/70，类型检查、构建和生产依赖审计退出 0。专用服务已停止，未改产品代码。#96 的「持续回拉」归因撤回，Schema JSON smoke PASS 保留。全局门禁未通过，见裁决。
2. #100 修复评分物料三处字符图标：初版 G01 全局 23→20（仍退出 1，剩余均为 `tests/` 命中）；[首版 Chrome 自检](outputs/rate-100-RoleVerdict.md)验证半星、整星、清零、键盘、禁用与只读，定向 49/49。主控复核首版曾包含超出范围的 hover/active 与过渡；现已移除，[#100 最终构建与前端自检](outputs/rate-100-final-RoleVerdict.md)完成；定向 49/49、类型、双入口构建及 Chrome 自检通过，主控复算源码和两份制品指纹一致。[#101 独立复验](outputs/qa-rate-101-RoleVerdict.md)局部 PASS：在最终夹具实测左右命中、两种清零、Tab/Space、只读与禁用，Enter 未取得可判定证据；独立构建与冻结制品 63/63 文件字节一致，评分 G01 零命中、全局仍 FAIL。[#102 可达性核查](outputs/page-code-102-overview.md)：当前编辑入口传齐 `document` 与 `snapshot`，运行宿主仅用 preview；没有发现生产路由进入 13px 的备用提示分支。定向 73/73，不改源码、门禁或阈值，静态记录保留。P1 Spec 锁定 Lucide，G08 默认却要求 RemixIcon；原有裁决已区分门禁配置冲突和真实图标混用，原始门禁失败照实保留。
3. #103 仓库正式工程扫描器本轮已完成：485 纳入、62,155 排除、0 读取失败，38/38 执行、P0 0、exit 0；[原始结果](outputs/engineering-p0-103-run/result.json)及逐门事件已核对。前两轮未取得有效报告，本轮未复现超时，不能反推旧根因；#104 历史证据核对任务已完成。仅恢复当前快照的工程 P0 证据，不代表全局质量门或生产放行。#70/#71 保持冻结；编辑器 LCP、Redis HIT P95、兼容矩阵及生产侧恢复与签名治理仍未闭合。P1 服务端列表 P95 为 N/A，不以详情指标代替。

## 历史待办与验证轨迹（以当前优先级为准）

1. 继续首屏减重：[#67/#68 的验收结果](outputs/dimlu-first-load-js-budget.md)确认启动 JS 缩至 488,661 B gzip（−24.50%），仍未达 200 KB。#69 已定位首页静态加载编辑器的路径；#70 由前端实施路由内编辑视图延迟加载，保留完整物料注册、目录操作、草稿和发布数据边界。已用同配置独立重建，确认基线仍为 488,661 B gzip。拆分前定向基线 193/193；首个候选 15 个文件中有 3 个文件共 27 项失败，集中在首次异步编辑视图尚未挂载时的同步查询，尚未冻结。只允许这 3 个文件等待真实视图就绪，不改变保存、发布、请求身份或写入计数断言。首版候选独立构建含 TypeScript 已通过；由 HTML/manifest 推导的首页启动集为 355,274 B gzip，较基线少 133,387 B（约 27.3%），仍超过 200 KB。`CodePage` 及 parser 仍在静态闭包；本候选尚无 Chrome 实测。候选源码与构建结果保留在 `outputs/prod-sim-workspace/`。共享工作树已恢复到拆分前版本，独立重建确认入口 HTML 与六个启动 JS 逐字节一致；恢复后 `tests/project-storage-app.test.tsx` 独立复跑 11/11 通过。隔离副本已仅在三个测试文件内适配真实视图就绪等待，定向复跑 15/15 文件、193/193 项（`outputs/prod-sim-workspace/isolated-adapted-final.log`）；同集全量对照已完成：179 个文件、2,473 项；基线 2,458 通过／12 失败／3 跳过，候选 2,336 通过／134 失败／3 跳过。12 项共同失败，候选独有 122 项（29 文件），其中 109 项报错保留编辑视图加载提示。#70 因新增回归暂停，只保留隔离证据；#71 不执行，不继续批量迁移测试。#72 已完成只读归因：仅 `src/editor/DataPanel.tsx` 的 `SourceEditor` 可考虑局部按需加载，归因 13,107 B 未压缩生成代码，不是已实现的 gzip 收益。数据面板、列表与弹窗外壳应保持同步；同步校验链和发布读路径不动。用户已选择保持同步，不做数据源表单按需加载试点。目前未修改产品代码。#73 转查共享基线 12 项超时，用原阈值独立复跑，再决定是否需要修复。
   - #73 已核对 8 个文件的串行复跑：历史 12 项超时中 11 项通过；`tests/form-panel.test.tsx:136` 仍报 15 秒超时（历史 32.308 秒，文件复跑 17.682 秒），未出现业务断言报错。首份单用例报告实际选中 0 项，不作通过证据；修正过滤后实际执行 1 项，17.864 秒再次超时（退出 1）。[#73 独立复核](outputs/qa-shared-baseline-73/RoleVerdict.md)已完成，基线尚不全绿。[#74 Worker CPU 采样](outputs/qa-form-timeout-74/RoleVerdict.md)显示，原用例回调中 DOM 标签/角色查询占 62.69%，React 同步渲染占 26.67%；采样运行仍超时，不代表生产浏览器性能。#75 仅修改 `tests/form-panel.test.tsx` 的布尔条件用例：把弹窗控件查询限于具名弹窗，保留全局断言、操作、夹具和原阈值。无采样单例两次均通过（14.464 / 14.577 秒）；整文件 4/4（目标 13.518 秒），均退出 0。独占全量复跑已结束：179 文件、2,473 项，2,467 通过／3 失败／3 跳过，退出 1。三项仍为历史 15 秒超时（表单 19.429 秒、目标 17.955 秒、草稿恢复 17.484 秒），无新增失败或业务断言报错。保留未提交的局部测试补丁，不判全量通过、不再叠补丁；见 [#75 裁决](outputs/qa-form-scope-75/RoleVerdict.md)。
   - [#76 只读负载归因](outputs/qa-timeout-load-76/RoleVerdict.md)完成：单 worker 全量 2,469/1/3（4-worker 为 2,467/3/3），墙钟 1,366s≈4.08×。3 项超时中 2 项转绿（并发负载是重要贡献），`form-panel.test.tsx:136` 单 worker 独占仍 15.140s、超阈值 0.140s，无业务断言失败。结合 #74 CPU 采样（62.69% 在 DOM 查询、26.67% React 渲染）判为资源敏感阈值边缘用例，非产品缺陷。诊断非门禁结果；QA 建议停止叠加测试补丁，避免为绿而绿。#75 FAIL、#70 阻断、生产 NO-GO 不变。
   - #77 生产前置 2/3 本机实测（用户指示按流程推进）：编辑器业务页 Lighthouse 13.6.0 —— CLS 0.001 达标、**LCP 5.5s 不达标**（>2.5s）、TBT 1240ms、a11y 0.96。键盘 Tab/Enter/Esc 主流程 PASS、焦点环可见；**`.viewport-width` 对比度 3.53:1 < 4.5:1**（`src/editor/viewport.css:124`）不达标。列表 P95 与已发布 Workbench 因无后端（18110 未监听、5189 `/api/v1/*` 502）BLOCKED，未编指标；兼容 A/B/C 无真机，声明不支持。证据 `evidence/p1/production-readiness-20261202/nonfunctional/business-page/RoleVerdict.md`，#53 NO-GO 不变。对比度已由前端修 `#5b6779`（viewport.css:124）并经独立复测 PASS：首轮用 5189 旧构建（12-01 快照）读到旧色判 BLOCKED，改用当前源码独立构建到 `outputs/qa-contrast-recheck-78/dist`、5191 新端口实测，bundle 中新色命中/旧色归零，Lighthouse color-contrast score 1、0 FAIL、a11y 1.0。证据 `business-page/contrast-fix-recheck-RoleVerdict-newbuild.md`。mismatch（按钮「当前应用菜单」vs 文本「采购申请管理」，App.tsx:1118–1124）为 WCAG 2.5.3 轻微项，因 10 处测试依赖该可访问名，本轮只登记 advisory 未改。
   - #84 实现及自检完成：菜单的可访问名称改为「可见应用标题，当前应用菜单」，保留可见标签、交互与发布逻辑；两个相关测试文件改用精确可访问名称，保留草稿和发布断言。原配置串行跑页面管理 41/41、草稿 App 11/11，TypeScript 与 G18 退出 0；#85 独立复验 4/4 通过，另用真实 Base UI 的 jsdom 探针核对菜单开合及旧标签负对照；真实 Chrome 键盘、焦点及可访问性树仍待复验。证据 `outputs/dimlu-p1-app-menu-84.md`。
   - #86 只读架构复核完成：保留 `ProjectStorage` 对非法 fallback 先报错、再读存储的构造契约，不改恢复校验或加跨应用缓存。受控有效非活动应用的离线探针确认：待跳过的 Workbench 本地路径每次 memo 求值做 1 次目录查询、2 次编译/校验；发布 bundle 自身编译和外层 active Draft 初始化不在削减范围内。这不是 React 回归或 LCP 证据。#87 已实现：用同一 appKey 的发布深链、本地运行页、再发布、应用根页验证目标目录查询累计 `0 → 1 → 1 → 1`，并核对发布只经 UUID 读链。改前断言实得 1 次查询而失败，改后通过；相关五文件 73/73、TypeScript 和 G18 通过。#88 独立复验通过：同键非活动本地稿存在时，模拟 Pointer 404 只发 UUID Pointer GET，不查本地稿、不读 Release/bundle；手动重试后恢复发布快照，目标目录查询始终为 0。QA 路由与存储五文件 47/47、App 整文件 13/13、TypeScript 通过；主控新增用例复验 2/2。不是实际后端或 Chrome 验收。预览分支保留原行为，未新增 token 语义或 Chrome 验收结论。
   - #83 已完成历史 Lighthouse 归因（非新验收）：两份 Lighthouse JSON 的 `finalDisplayedUrl` 均为 `/editor/page/purchases`，LCP 均为采购说明段落；5189 键盘走查的 P1 V1 是另一条证据。两次模拟 LCP 各为 5,532 / 4,792 ms，均未达 2,500 ms；观察 LCP 为 729 / 749 ms，分段主要为文本渲染等待（724 / 739 ms），不能拿观察值判模拟门槛。模拟 TBT 为 1,238 / 1,271 ms；两次最长的两条加载期长任务都归到各自的 `main-*.js`，无调用栈，不能断定是具体模块、两条均在 LCP 前或具有因果关系。两次构建和主机基准指数不同、各仅一次，不能判定改善。下一次固定业务数据及入口、制品指纹与冷缓存配置，保存同轮原始 trace、JS 调用栈和匹配 sourcemap，先定位 LCP 附近的主线程活动再决定是否改代码。
   - 前置 7 的 checkpoint 无回退复核（`recovery/05-checkpoint-check-20261203.log`）：本次 0/1、历史 best 0/1，`[OK] 未变差（无进展）`，"无回退"这半满足；工具因连续 3 次分数不变触发平台期告警返回 exit 1（原地打转警告，非回退），底层 `gates.py` 仍 0/1 未全绿。不写成全绿或回退。
2. #65：用户选择本机安全注入，上次就绪核对为 0/4。只读预检和 7 项工具回归已过；仅供模拟的输入注入后按 [蓝绿 Runbook](evidence/p1/production-readiness-20261202/bluegreen/RUNBOOK.md) 实跑两槽健康、切流和回滚。目前未启动槽位或切流。
3. 用户选择先走本机单槽隔离验收（不属于 #65 蓝绿）：[#80 预检](evidence/p1/E2E80-RoleVerdict.md)确认 Docker 与所需镜像在本机，候选回环端口在采样时空闲；单槽专用输入 0/4，当前制品尚未独立构建或完成来源核验，因此未创建或启动资源。用户已明确授权仅为 #80 生成一次性测试值，并启动专用回环单槽；本轮后端从当前源码独立快照离线打包成功（`-DskipTests`，不作测试通过证据），专用 JAR 位于 `outputs/e2e80/backend/target/dimlu-core.jar`。#82 对同一后端源码快照另行补验：离线执行 24 项全部通过，未选择 1 项会连接非回环地址的 PostgreSQL 超时测试；JAR 哈希未变。原始输出 `outputs/e2e80/backend-snapshot-tests.log`，不能替代实际服务验收。隔离前端构建子进程启动被执行策略拦截，`outputs/e2e80/dist/index.html` 未生成；不换工具重试、不用旧构建替代。未生成凭据、未创建或启动服务。推荐在获准的隔离执行环境完成当前前端构建与进程托管，再复核两端制品并交接。授权不适用于 #65 蓝绿、共享 QA、AC-25 或生产。#81 等环境就绪后验证真实 Workbench 读链及首次导入错误清理。`P1-SPEC.md:337,539` 明确无服务端列表、应用目录保留本地；放行清单的列表 P95 需核对适用性，不拿应用详情替代。`P1-SPEC.md:43` 的 bundle 缓存命中 P95 与当前 `ReleaseService.java:125–135` 对象存储直读分开，不用 HTTP 缓存头冒充 Redis 命中。同库双租户隔离、生产恢复、签名与兼容矩阵不在本轮范围，生产仍为 NO-GO。
