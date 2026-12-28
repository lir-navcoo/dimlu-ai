# AC-25 恢复演练报告（N2）

- 演练人：卜宕机（运维工程师）
- 演练时间：2026-12-12 13:19–13:21 UTC
- 演练类型：**真实执行的隔离环境恢复演练**（起栈→写入→制造故障→PITR 恢复→对象恢复→端到端验证；非只读审脚本，非模拟）
- run_id：`ac25-65fe19ceb8d9`
- 结论：**PASS**。RPO **5.075s**（目标 ≤300s，达标 59 倍）；RTO **27.754s**（目标 ≤1800s，达标 65 倍）
- **时效提示（P0-C，已闭合）**：本次演练于 13:20 UTC 完成，使用 JAR `f869aa637e…`（本地 20:55），不覆盖 P0-C 恢复风险点。按 team-lead 裁定「选项 A」已重编 JAR（`daf157ca…`）并重跑 AC-25（run `ac25-3ba771aca176`，RPO 4.693s / RTO 22.860s，PASS），补做恢复库 key_id 正向覆盖查询、正向启动、负向拒绝启动并列缺失 kid 三项验证，全部通过。见 `p0c-run/P0C-DRILL-REPORT.md`。

---

## 1. 结论

脚本 `ac25_drill.py` 一次跑通，退出码 0，原始输出：

```
PASS AC-25 isolated drill: RPO=5.075s RTO=27.754s; evidence=D:\Projects\dimlu-ai\evidence\p1\ac25-65fe19ceb8d9-drill
```

脚本内置断言 `0 <= rpo <= 300 and rto <= 1800` 通过。所有证据文件由脚本在断言通过后写出，无手工补写、无改脚本、无放宽阈值。

## 2. 演练环境（隔离性）

| 项 | 做法 |
|----|------|
| 网络 | 专用 bridge 网络 `ac25-65fe19ceb8d9-net`，仅本 run 使用 |
| 端口 | `-p 127.0.0.1::<随机>`，Docker 自动分配一次性宿主端口，只绑 loopback |
| 卷 | 8 个一次性命名卷，均带标签 `dev.dimlu.ac25.run=ac25-65fe19ceb8d9`，源头与恢复目标分离 |
| 凭据 | PG 口令 / RustFS AK-SK / tenant / user / signing secret 全部由 `secrets.token_hex` 与 `uuid4` 在进程内生成，只经进程环境传递，未打印、未落盘 |
| 镜像 | `postgres:16.16` / `rustfs/rustfs:1.0.7` / `redis:7.4.12`，`--pull=never` 复用本地镜像 |
| 边界 | 未触碰默认 `docker-compose` 服务（`dimlu-postgres/redis/rustfs`）、未碰 QA 栈、未碰生产、无 git 提交 |

演练拓扑：`source-pg`（WAL 归档开启）→ `pg_basebackup` 基础备份 → source JAR 发布唯一 marker（app/draft/revision/release/pointer 各 1 行）→ RustFS bundle 对象 + Redis；故障注入为停止 3 个专用源服务；恢复到全新 `target-*` 卷/容器。

## 3. 时间线与 RPO/RTO（UTC 2026-12-12）

| 时刻 (UTC) | 事件 |
|---|---|
| 13:19:55.828620 | 基础备份完成，pg_basebackup 1.027s（含校验 1.589s），pg_verifybackup 通过 |
| 13:20:05.406799 | RustFS 对象快照完成（621 bytes，sha256 933e…a501f） |
| 13:20:06.494711 | 命名 WAL 恢复点 `ac25-65fe19ceb8d9`，LSN `0/4001F28`，段 `000000010000000000000004` |
| 13:20:07.047246 | WAL 归档完成：archived_count=5 / failed_count=0，恢复前 `sha256sum -c` 五个段全 OK |
| 13:20:08.106838 | 开始停止源服务 |
| 13:20:10.481638 | 全部源服务停止（故障采样点，RPO 保守边界） |
| 13:20:16.270 | PG 日志 `recovery stopping at restore point`；13:20:16.314 `archive recovery complete` |
| 13:20:20.266552 | 目标 PG 验证为已 promote（in_recovery=false，LSN≥目标，行数 1|1|1|1|1，marker 行在） |
| 13:20:23.103877 | 目标 RustFS 对象恢复校验通过（字节/SHA 一致，匿名 GET=403） |
| 13:20:35.860423 | 恢复后 Spec §11.1 端到端 PASS |

**RPO = 故障采样 13:20:10.481638 − 联合恢复点 13:20:05.406799 = 5.075 s**（联合恢复点取 PG 命名恢复点与对象快照完成时刻的较早者，保守计）。目标 ≤300 s，实测达标。

**RTO = 13:20:35.860423 − 13:20:08.106838 之前的计时起点 = 27.754 s**（含源服务停止、PITR、对象恢复、应用启动、完整 §11.1 验证）。目标 ≤1800 s，实测达标。§11.1 单独耗时 0.644 s。

**最少可丢数据量**：本合成模型下约 5 秒（联合恢复点到故障点之间，源 JAR 已在恢复点前静默，故实际丢 0 条已发布 marker；数据完整性校验 1|1|1|1|1 与 marker 行均在即证明）。

## 数据完整性证据
- 基础备份完成 13:19:55.828620，`pg_basebackup` 1.027 s（含校验 1.589 s），`pg_verifybackup` 两次均 `backup successfully verified`。
- 行数：基础前 `0|0|0|0|0` → 源发布后 `1|1|1|1|1` → 恢复后 `1|1|1|1|1`（app/draft/revision/release/deployment_pointer 各 1）。
- 恢复后 marker：`5664ef73-b66a-4f09-b272-a331bcb63f2a|ac25-65fe19ceb8d9`，与源一致。
- WAL 重放：日志明确 `restored log file "...000004" from archive`、`recovery stopping at restore point "ac25-65fe19ceb8d9"`、`archive recovery complete`；`pg_last_wal_replay_lsn() >= '0/4001F28'::pg_lsn` 为 true。
- RustFS：目标桶恢复前为空，恢复后仅 1 个对象、字节 621、SHA-256 与清单一致、匿名 GET 403（权限未被恢复破坏）。
- 恢复后业务可用性：在恢复出的库 + 对象 + 新 Redis 上启动 JAR，跑 Spec §11.1 精确脚本，末行 `PASS: appKey=p1-e2e-…`（草稿/修订/发布/pointer/bundle 全链路一致）。

## 可复用恢复步骤（本次真实执行）
1. 停应用/源服务（本次按脚本静默源 JAR 后依次停 source-pg / source-rustfs / source-redis），记录故障时刻。
2. 校验基础备份与 WAL 归档：`pg_verifybackup` + `sha256sum -c`（archive.sha256）。
3. 新建空卷，复制基础备份、touch `recovery.signal`，用 `restore_command=cp /archive/%f %p`、`recovery_target_name=<run_id>`、`recovery_target_action=promote` 启 PG。
4. 等 promote，核对行数与 marker 行、WAL LSN。
5. 新 RustFS 桶按 `rustfs-manifest.json` 的 SHA-256/字节数恢复 bundle，校验匿名 403。
6. 新 Redis，起应用，跑 Spec §11.1 端到端验证。
7. 确认通过后按标签清理一次性容器/卷/网络。

## 失败模式与处置
- 备份坏包：恢复前 `pg_verifybackup` + `sha256sum -c` 双校验拦截；失败则停止恢复，换备份，不强行导入。
- WAL 断档（归档失败）：`pg_stat_archiver.failed_count != 0` 直接断言失败；WAL 保留期必须 ≥ 两次全量间隔。
- 对象缺失/篡改：目标桶字节、SHA-256、清单三方比对 + 匿名 403 权限断言。
- 恢复库未 promote：`pg_is_in_recovery()` 必须为 false 且 LSN≥目标，否则判失败。
- 业务不可用：恢复后必须跑 §11.1 PASS 才算成功，仅"导入成功"不算。
- 清理阶段工具链问题：Git Bash 下 `xargs` 因环境变量过大报 `environment is too large for exec`，本次清理第一次未生效；改用 shell `for` 循环逐个 `docker rm/volume rm/network rm` 后全部删除成功（见 cleanup.log）。**属宿主工具链问题，非演练脚本缺陷，不影响结果。**

## 六类资产覆盖（依据备份恢复基线）
| 资产 | 本次覆盖 | 说明 |
|---|---|---|
| 数据库 | 是 | PG 物理基础备份 + WAL 归档 PITR，已演练 |
| 对象存储文件 | 是 | RustFS bundle 字节级 + SHA-256 + 权限校验，已演练 |
| 配置与环境变量 | 部分 | 演练用一次性进程环境并证明不落盘；真实生产配置导出/恢复未在本次范围 |
| 密钥/证书 | 部分 | signing secret 一次性生成、只走进程环境；真实密钥的独立保管与恢复未演练 |
| 定时任务/队列定义 | 否 | 当前合成拓扑无定时任务/队列，范围外 |
| 第三方侧数据 | 否 | 当前合成拓扑无支付/短信等第三方，范围外 |

## 未闭合缺口（如实记录，未绕过）
1. **合成数据、非生产实库**：marker 为唯一合成记录，证明的是"恢复机制有效"，不等于对真实生产数据的恢复承诺。生产落地仍需按真实数据量/索引/扩展再演练一次。
2. **故障模型为前提静默**：源 JAR 在备份前已 quiesced，故障为停专用服务；未覆盖"写入中崩溃 / 半事务 / 并发写"的恢复边界。
3. **真实备份调度未验证**：每日全量 + WAL 归档保留策略、异地副本、备份新鲜度告警（超过 2×RPO 无新备份告警）不在本脚本范围内，属生产化待办。
4. **历史残留资源**：另两批更早的 ac25 资源（`ac25-ea3f9f090078` 全套 6 容器+8 卷+网络、`ac25-335db8d36b66` 仅 source 3 容器+5 卷+网络，均已停止 11 天）本次未清理（非本 run 创建，避免误删他人证据）。如需腾空间可由 team-lead 决定是否清理。
5. **RPO/RTO 目标来源**：目标值取自 P1-SPEC（300s/1800s），非本次由业务方重新确认；若涉及收费场景，按基线应为 RPO 5min/RTO 1h 并由用户签字。
6. **P0-C 签名 kid 契约时效缺口 —— 已闭合**：原演练（13:20 UTC）用 JAR `f869aa637e…` 不覆盖 P0-C。按 team-lead 裁定选项 A，已重编 JAR（`daf157ca…`）并重跑 AC-25（run `ac25-3ba771aca176`，RPO 4.693s / RTO 22.860s，PASS），并补做三项验证全部通过：恢复库 `DISTINCT key_id={drill-v1}` 被 active 覆盖；正向 active=drill-v1 恢复实例启动成功；负向 active/accepted 不含 drill-v1 时拒绝启动并列出缺失 kid（不回显密钥）。详见 `p0c-run/P0C-DRILL-REPORT.md`。全程未改源码/脚本/门禁/阈值，未 git 提交。

## 证据索引（outputs/n2-ac25-drill/）
- `drill-console.log`：演练原始控制台输出（含 PASS 行）
- `evidence/timing.json`：RPO/RTO 计算与时间线（权威数值）
- `evidence/fault-window.json`：故障窗口与计时定义
- `evidence/base-proof.json`：基础备份证明与 JAR SHA-256
- `evidence/pg-basebackup.log` / `base-verify-at-capture.log` / `pg-verifybackup.log`：备份与校验
- `evidence/archive-stats.json` / `archive.sha256` / `restore-checksums.log` / `wal-switch.txt`：WAL 归档与恢复前校验
- `evidence/recovery-postgres.log`：命名恢复点重放与 promote
- `evidence/restored-post-base-sql.txt`：恢复后行数与 marker
- `evidence/rustfs-manifest.json` / `rustfs-restored.json` / `rustfs-bundle.json`：对象恢复校验
- `evidence/restored-marker-readback.json` / `source-marker-readback.json`：源/恢复后业务对象一致
- `evidence/recovered-spec-11.1.log` / `spec-11.1.py.txt`：恢复后端到端 PASS
- `evidence/source-endpoints.json` / `restored-endpoints.json`：隔离拓扑与端口/卷
- `cleanup.log`：清理与验证记录
