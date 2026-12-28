# 全局评审：部署、运维与生产就绪（只读）

- 评审人：卜宕机（mvp-dev-expert-team-devops）
- 评审时间：2026-12-19T09:38Z（宿主 2026-12-19 17:38 +0800）
- 评审对象：`D:/Projects/dimlu-ai`（HEAD／origin/main `30ff0b3`，2026-12-18T08:32:25+08:00）
- 纪律：全程只读；未改任何代码/配置/运行栈，未 git 提交，未重启容器。
- **密钥纪律**：`outputs/backup-log/master-key-backup.env` 仅核存在性/元数据（size=218、mtime=2026-12-18 08:28、mode=644），**未读取、未回显任何密钥值**；运行容器环境变量仅提取键名与长度，值全部抑制。

## Verdict（生产就绪判定）

**不可交付给真实用户（NO-GO）。** 存在 2 项 P0：定时备份从未注册导致「RPO≤5min」是不成立的承诺（备份已断档约 5.7 天）；C5 加密列 DDL 未落运行库，代码在用 `credential_cipher` 而库里没有该列/约束——应用却显示 healthy，属典型「假绿」。另有 3 项 P1，其中可观测性仍为 Bronze 且新用户无法用模板起栈。

**Top3（按不可逆性/数据风险排序）**

1. **定时备份调度未注册，RPO 承诺失真**（D-02）——数据丢失窗口已按「天」计，AC-25 未达成。
2. **C5 `credential_cipher` DDL 未落运行库，健康探测假绿**（D-01）——加密凭据写入路径不可用且无人被告警。
3. **`.env.example` 无法起栈 + 可观测性 Bronze**（D-03 / D-04）——「复制模板→启动」的交付承诺断裂，且上线即近失明。

生产就绪记分卡：可观测维度 **Bronze**（`docs/deployment.md:374` 自评，缺 SLI/SLO 与告警证据），低于商业级最低 Silver；总档取各维最低档 ⇒ 当前不达 Silver。

---

## 发现清单（按级别）

### P0 — 阻断交付

#### D-01 P0 C5 加密列 DDL 未落运行库，应用假绿
- **证据**
  - `dimlu-core/db/schema.sql:305-321`：`CREATE TABLE data_connections` 含 `credential_cipher text NULL`（313）与 `CONSTRAINT ck_conn_cred_exclusive CHECK (num_nonnulls(...)=1)`（320）；`:331-335` 登记存量库需执行 3 条幂等 ALTER。
  - 运行库只读查询（`information_schema`）：`data_connections` 仅有 `credential_env is_nullable=NO`；`credential_cipher` 列不存在；`pg_constraint` 仅 `ck_conn_env / ck_conn_kind / pkey / fk_conn_app`，无 `ck_conn_cred_exclusive`；行数 0。直接查询 `credential_cipher` 返回 `ERROR: column "credential_cipher" does not exist`。
  - 代码确在用该列：`ConnectionService.java`、`ConnectionCredentialResolver.java`、`DataConnectionDo.java`、`DataConnectionMapper.java`、`DataConnectionRepositoryImpl.java`、`CredentialVault.java`。
  - 运行容器 `dimlu-core` 已注入 `DIMLU_C2_CREDENTIALS_MASTER_KEY`（len=44，非空）与 `_PREVIOUS`（len=0），health=healthy；HEAD 之前的 C5 提交 `5f51916` 已在代码层。
- **影响**：C5 外部集成的加密凭据写入/解密路径在运行库上会失败（`BadSqlGrammar`/缺列）；`docs/runbooks/credential-vault-runbook.md` 的迁移与轮换脚本不可执行。当前 `data_connections` 0 行、C2 模式=demo，故尚未触发用户可见故障——这正是风险：问题被 healthy 掩盖，上线后首次建加密连接才炸。
- **修复建议**：先 `pg_dump` 备份 → 按 `schema.sql:331-335` 执行 3 条幂等 ALTER（加 `credential_cipher`、`credential_env DROP NOT NULL`、加互斥 CHECK）→ 校验列/约束存在且存量行数不变 → 再做一次真实恢复演练（见 D-08）。补一个启动期列/约束存在性探针，缺失即 fail-fast，不许 healthy。

#### D-02 P0 定时备份调度未注册，RPO≤5min 不成立
- **证据**
  - `docs/deployment.md:252` 原文：「**本机尚未注册**：会话沙箱安全策略拦截 schtasks.exe，注册动作用户侧执行或解禁后由运维补注册」；`:261` 自称「可达 RPO = 5min（调度在跑的前提下）」。
  - `outputs/backup-log/backup-202612.log` 最后一条 SUCCESS 为 `2026-12-13T17:12:34Z`（`stamp=20261213T171231Z`）；`outputs/backup/.last-success` mtime=`2026-12-14 01:12:34 +0800`。评审时 `2026-12-19T09:38Z` ⇒ **约 5.7 天无成功备份**。
  - `outputs/backup/` 仅有 3 份 PG dump（12-13）+ 3 份 rustfs 快照；脚本 `KEEP_PG=48` 的窗口从未被填满，反证调度未跑。
  - 本机 `schtasks /query` 被沙箱安全策略拦截（Program Blacklist），我未重试、未绕过；但文档已自述未注册，日志断档与之吻合。
- **影响**：RPO 实际无上界（=距最近一次成功备份的时间），已按天计；AC-25「RPO≤5min」证据链断裂。且现存备份早于 C5/C6 schema（12-17/12-18），即便恢复也拿不到当前结构。
- **修复建议**：用户侧按 `deployment.md:255` 注册 `schtasks /Create ... /SC MINUTE /MO 5`，`/Query` 验证后 `/Run` 手动触发一轮，确认 `.last-success` mtime 前进、日志出现新的 SUCCESS；把「`.last-success` 陈旧 > 10min」纳入告警（见 D-04）。D-01 修完后立即补一次真实恢复演练。

---

### P1 — 高危

#### D-03 P1 `.env.example` 无法起栈，C5 同类缺口复发
- **证据**：`docker compose --env-file .env.example config`（只读渲染）输出两处 `required variable DIMLU_REDIS_PASSWORD is missing a value: set DIMLU_REDIS_PASSWORD in .env`（对应 compose `:22` / `:40` / `:50`）。`grep DIMLU_REDIS_PASSWORD .env.example` 无命中。模板 `:14` 为 `DIMLU_REDIS_URL=redis://127.0.0.1:6379`（回环、无密码），而运行容器该变量 len=68、含 `@`、host=服务名 `redis`；PG/RustFS 模板同样写回环（`:8`/`:30`），运行态均为容器服务名。
- **影响**：README/compose 注释承诺的「cp .env.example .env → docker compose up -d --build」路径直接失败。这是 C5「compose 未透传主密钥」同一类缺陷的复发（上次靠 HEAD `30ff0b3` 补了主密钥，Redis 密码仍漏）。私有化交付方照文档操作会卡在启动。
- **修复建议**：模板补 `DIMLU_REDIS_PASSWORD=CHANGE_ME...`；把三种连接 URL 改为容器网络服务名写法并带密码；明确区分「宿主机直跑 Java」与「compose 全栈」两套 env 模板，或只保留 compose 一套。加一条 CI 门禁：`docker compose --env-file .env.example config` 必须通过。

#### D-04 P1 可观测性仍为 Bronze：无 SLO／无告警／健康语义弱
- **证据**：`SLO.md`/`alerts.yml`/`RUNBOOK.md`（仓库根与 `dimlu-core/` 多处候选）全部 MISSING；`docs/deployment.md:374` 自评「可观测 **Bronze**：有结构化日志/requestId，缺 SLI/SLO 与告警证据」，补救计划列为「需主理人/用户定优先级与期限」。备份脚本失败仅写 `FAILURE` 日志行（`:54/:61/:68/:74/:88`），无通知出口；日志中确有 `FAILURE rustfs volume tar failed`（`backup-202612.log:2`）但无人被叫醒。健康探测：`docker-compose.yml:154` core 用 `bash -c "exec 3<>/dev/tcp/127.0.0.1/8080"`——仅 TCP 建连，不校验 HTTP 语义；对外 `GET /api/v1/health` 与 `/api/health` 均 401；`/internal/health`（`StorageProbeController.java:26`）仅容器网络可达且 compose 未用它。
- **影响**：上线即近失明（无 5xx 率/P95/备份失败告警）；本次 D-01 的库结构漂移在 healthy 下静默存在，正是该缺口的实证。
- **修复建议**：每服务 1–2 条带数字的 SLO；最小告警集=5xx>2%、P95>1s、健康检查失败、`.last-success` 陈旧>10min、备份 `FAILURE`；core healthcheck 改探 `http://127.0.0.1:8080/internal/health` 并校验响应体关键字段；告警接企微/邮件，接不到就是没有。

#### D-05 P1 主密钥离线备份「存在但未按 runbook 落位」
- **证据（仅存在性与治理，未读值）**：`outputs/backup-log/master-key-backup.env` 存在，size=218、mtime=2026-12-18 08:28、mode=644；`git check-ignore -v` → `.gitignore:19:outputs/backup-log/`，`git ls-files` → untracked（**git 忽略生效，未入库，此项通过**）。`docs/runbooks/credential-vault-runbook.md:18-23` 要求离线介质/离线密码管理器、至少两份独立介质、登记持有人与变更日期，且明确「不要存入数据库备份域/仓库/日志/IM」；`:21` 要求「密钥与密文不共备份域」。
- **影响**：密钥文件位于仓库工作树内，且与密文备份域 `outputs/backup/` 同在 `outputs/` 根下——若运维为交付/迁移整包归档 `outputs/`，密钥与密文共域，泄露即全部连接凭据泄露（runbook 自评该风险不可逆，补救仅手工重录）。未见双介质与持有人登记证据。
- **修复建议**：把离线备份移出仓库工作树（纸质保险柜/离线密码管理器），在 `outputs/` 归档清单里显式排除该文件；补两份介质 + 持有人/日期登记；轮换时按 runbook §2 关窗后销毁旧介质。注：本次**未读取该文件内容**，无法判定其是否为有效密钥格式，只确认落位方式不合规。

---

### P2 — 中危

#### D-06 P2 仓库卫生：`outputs/` 4.0GB 未忽略 + 构建快照膨胀
- **证据**：`du -sh` → `outputs/` **4.0G**；根目录多个 `dist-*` 快照（`dist-ui-check` 60M、`dist`/`dist-release`/`dist-ui-check-final`/`dist-p1-verify` 各 15M）、`.build-*` 多目录（`.build-verify-20261124` 与 `-storage` 各 15M 等）；`.gitignore` 已覆盖 `.build-*/` 与 `outputs/backup/`、`outputs/backup-log/`，但 `outputs/` 整体未忽略；`git status --short` 显示 `?? outputs/`、`?? evidence/`、`?? dist-p1-verify-203533/`、`?? PROJECT_STATE.md`。根 `.p0-gates.log`（约 7.1M）、`.full-test.log`、`.retest-full.log` 等 `git check-ignore` 均为 NOT IGNORED。
- **影响**：一次手滑 `git add .` 可能把 4GB 产物与敏感 evidence 提交/推送；交付包体量失真，仓库克隆与审计成本高。
- **修复建议**：`.gitignore` 增加 `outputs/*`（仅白名单保留必需文本证据，如各 `QA-REPORT.md`）、`/*.log`、`dist-*/`；清理已完成使命的 `.build-*`／`dist-*` 快照；交付包只含 `dist/`+compose+env 模板+文档。

#### D-07 P2 Runbook 覆盖不足
- **证据**：`docs/runbooks/` 仅 1 个文件：`credential-vault-runbook.md`（4559 B）。`evidence/p1/production-readiness-20261202/bluegreen/RUNBOOK.md` 为历史证据，非现行交付物。缺 DB 不可达、备份失败、密钥缺失、5xx 飙升、发布回滚等故障处置文档；缺复盘模板（时间线+根因+行动项）。
- **影响**：P0 能力无五段式（症状/确认/止血/升级/owner）处置，值班无能力；D-01/D-02 发生时现场靠临时判断。
- **修复建议**：补 `RUNBOOK.md`（每 P0 能力一页、≤1 页）+ 复盘模板；至少覆盖：DB 不可达、备份失败/断档、主密钥缺失/解密失败、错误率飙升、回滚步骤（含「等真正就绪」）。

#### D-08 P2 恢复演练早于 C5/C6 schema，证据不覆盖当前结构
- **证据**：演练证据目录 `evidence/p1/ac25-drill-20261130`（mtime 11-30）、`outputs/n2-ac25-drill`（12-12）；`db/schema.sql` mtime 12-17 20:45（含 `credential_cipher`），C5 提交 `5f51916`（12-17 23:17）、C6 提交 `62fb35b`（12-18 02:23）。演练之后发生了 C4/C5/C6 的 schema 与代码变更。
- **影响**：「restore.sh 恢复路径已演练」只对旧 schema 成立；`docs/deployment.md:106` 要求「每季度至少真实演练」且大改后必须补演练——当前不满足。与 D-01 叠加，无法证明当前库结构可恢复。
- **修复建议**：D-01 修完后对当前 schema 做一次真实恢复演练（备份→破坏→restore→校验列/约束/行数/业务端点），留存带时间戳证据；把演练日期写进交付说明。

#### D-09 P2 对外仅 HTTP :80，无 TLS/HSTS
- **证据**：`docker-compose.yml:172` `- "80:80"`；`nginx/default.conf:10` `listen 80`，无 443 server 块、无 HTTPS 重定向/HSTS。6 容器中 `dimlu-nginx` 以 `0.0.0.0:80` 发布，其余 PG/Redis/RustFS/compiler 均为回环或仅容器网络（此项边界控制通过）。
- **影响**：本机/私有化内网场景可接受（`deployment.md §2` 已登记），但「交付给真实用户」若经公网/LAN 暴露，认证凭据与 API 流量明文。
- **修复建议**：私有化交付若出本机，前置 TLS 终止（反代或云负载均衡）并加 HSTS；交付说明写明「当前仅 HTTP，公网暴露需自行加证书」。

---

### P3 — 低危 / 观察项

#### D-10 P3 无对外认证健康端点的语义说明
- **证据**：`GET /api/v1/health`、`/api/health` 均 401；`/nginx-health` 200（nginx 静态 200）；`/internal/compile/health` 404（nginx 正确拒绝反代，`default.conf:62-64`）；compose core 探活为 TCP 建连（见 D-04）。
- **影响**：外部监控/LB 没有可无认证探测的应用级健康端点；排障者易把 nginx 200 误当后端健康。
- **修复建议**：明确一个 `/health`（返回应用+依赖状态，无敏感字段）供 LB 与告警使用；文档写清 `/nginx-health` 只代表反向代理存活。

### 已验证通过项（不作为发现）
- **运行栈与 origin/main 一致**：HEAD=origin/main=`30ff0b3`；`dimlu-core:local` 镜像 created `2026-12-18T00:26:46Z`，晚于 C6 源码提交（12-18 02:23 +0800 内容已落盘于 00:18-00:34 +0800），`:80` 服务的 `dist/`（mtime 12-18 01:20 +0800）含 C6 `admin-console` 产物；C3–C6 代码与前端产物均已进运行栈。
- **DDL 增量（任务点名项）已落**：运行库存在 `app_membership`、`app_membership_audit`、`flow_deployments`、`flow_webhooks`、`data_rows`、`data_connections`、`flw_*`、`act_*`（ACT 系列）等表；`dimlu-core` 启动曾因「旧 schema 不补列→BadSqlGrammar」的 fail-fast 设计通过验收。唯一缺口是 C5 `credential_cipher`（D-01）。
- **凭据透传主密钥已在运行容器生效**（键名与长度核验，未读值），上次 C5 缺口的 compose 侧已补。
- **git 忽略生效**：`dimlu-core/.env`、`outputs/backup-log/*`、`outputs/backup/*` 均命中 `.gitignore`，`git ls-files` 均 untracked。
- **6 服务全部 healthy、restart=unless-stopped、无隔离栈/临时容器/端口残留**（`docker ps -a` 仅 6 个预期容器；对外仅 :80，其余回环/容器网络）。
- **网络边界正确**：compiler 9100 不发布宿主机、Nginx 不反代 `/internal/**`（返回 404）。

---

## 交付前门禁建议（顺序）
1. 注册定时备份并实跑一轮（D-02）→ 看到新的 SUCCESS 与 `.last-success` 前进。
2. 补 C5 三条款 ALTER + 启动期列/约束探针（D-01）→ 真实恢复演练（D-08）。
3. 修 `.env.example` 并让 `docker compose --env-file .env.example config` 通过（D-03）。
4. 主密钥离线介质落位 + 双份登记（D-05）；把密钥移出 `outputs/` 归档域。
5. 补 SLO/告警/RUNBOOK，接上备份失败与 `.last-success` 陈旧告警（D-04/D-07）。
6. 清理仓库/产物卫生（D-06），明确 TLS 责任（D-09）。

上述 1–4 完成前，不建议把本栈交给真实用户。

署名：卜宕机（mvp-dev-expert-team-devops）
