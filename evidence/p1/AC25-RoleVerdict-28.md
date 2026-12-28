# RoleVerdict: AC-25 第 28 项复核

## verdict

**AC-25：PASS（本地隔离合成复演通过）。生产恢复能力：NOT PROVEN。** 运行 `ac25-ea3f9f090078` 已完成物理 PostgreSQL base backup + WAL 归档/重放、post-base marker 恢复、RustFS bundle 空目标恢复与字节校验，并在恢复实例执行完整 Spec §11.1。实测联合 RPO **4.942 秒**、RTO **24.258 秒**，均满足 RPO ≤300 秒、RTO ≤1800 秒。该结论仅适用于本轮本地隔离故障模型，不证明生产异地副本、保留策略、监控告警、宿主机/可用区故障或持续生产 SLO。

## blocking

- 本轮 AC-25 隔离演练的验收阻断已解除：恢复证据完整且 RPO/RTO 达标。P1 总体仍受 §11.2、其他工程门禁和主理人总验收约束。

## prior-blocking-resolved

- 旧轮 `recovered-api-11.1.json` 只有 GET 读回，不能作为本轮验收证据；本轮 `recovered-spec-11.1.log` 已覆盖新 app、Draft v1、Revision、Release 幂等重放、Pointer 404 后激活、v2 保存、旧 ETag `409` 和 Pointer/bundle 仍指向 v1。
- 旧轮 `rustfs-bundle.tgz` 不含 marker bundle；本轮已保存真实 marker 对象并在全新 RustFS bucket 恢复，完成字节、长度、SHA-256、清单及匿名 403 校验。

## advisory

- 联合点为 `min(05:23:11.773990 named WAL record, 05:23:10.745014 RustFS source snapshot completion) = 05:23:10.745014 UTC`；两者均早于保守故障采样 `05:23:15.686615 UTC`。RPO = `15.686615 - 10.745014 = 4.942s`。
- RTO 单调起点为首个源基础设施停止前 `138914.2444151`，终点为完整 §11.1 PASS 后 `138938.5022667`，差值 `24.258s`，包含源基础设施停止、PG/RustFS/Redis 目标恢复、恢复应用启动和 §11.1。
- `recovery-postgres.log` 显示归档段 `...0003`、`...0004`、`...0005` 被恢复，命名恢复点停止、`archive recovery complete` 及最终 `lsn=0/4001F28`；`restored-post-base-sql.txt` 显示 `pg_is_in_recovery=false`、所有五类业务表各 1 行及 post-base app marker。
- 本轮只模拟新建本地专用源服务停止，不证明生产异地副本、保留策略、归档失败告警、持续 RPO/RTO、宿主机/磁盘/可用区故障恢复。旧轮 `archive-stats` 的累积失败计数不影响本轮；本轮 `archive-stats.json` 为 `failed_count=0`。
- 原轮 PostgreSQL 于 `20:14:37.457 UTC` 就绪，距故障采样约 **2 分 51 秒**；原轮 **约 10 分 44 秒**只称恢复及已归档验读时间，不包含完整 §11.1，不作为完整 RTO。
- 原轮 `archive-stats.txt` 最终为 `archived_count=7`、`failed_count=34`（累积计数）。本机演练只模拟隔离源服务停止，不模拟宿主机、Docker 主机磁盘或可用区丢失。未验证生产异地备份、保留策略、归档失败告警或生产 RPO/RTO 保证。
- 旧 `dimlu-core/scripts/restore/restore.sh` 原样保留，未执行；共享 Compose、数据库契约和既有数据未修改。新入口仅对本次新建、有相同专用标签且通过校验的资源操作；失败即退出并保留证据。没有提交。

## evidence

本轮主证据保留在 `evidence/p1/ac25-ea3f9f090078-drill/`；旧轮原始文件继续保留在 `evidence/p1/ac25-drill-20261130/`：

- `base-proof.json` + `pg-basebackup.log` + `pg-verifybackup.log`：`pg_basebackup -Fp -Xs` 完成，`backup successfully verified`。
- `post-base-marker.json` + `source-post-base-counts.txt`：基础备份后真实 API 写入并发布 marker，源表计数为 `1|1|1|1|1`。
- `archive-stats.json` + `archive.sha256` + `recovery-postgres.log`：归档 `failed_count=0`，归档段被恢复，命名恢复点实际重放并完成归档恢复。
- `restored-post-base-sql.txt` + `restored-marker-readback.json`：恢复数据库退出 recovery，post-base marker、Draft、Release、Pointer 和 bundle 交叉一致。
- `rustfs-manifest.json` + `rustfs-manifest-final.json` + `rustfs-restored.json`：源 bucket 仅含 marker 对象；目标 bucket 初始为空，恢复后 key、621 bytes、SHA-256 `a4d16039806f605239e3a62c76974d901fc3a9f105a24785297069e242f01937` 一致，匿名 GET 为 403。
- `recovered-spec-11.1.log`：完整写路径通过，末行 `PASS: appKey=p1-e2e-ff64b803169e403eaaf7d5529c5e1be9`。
- `timing.json` + `fault-window.json`：保存联合点、两侧原始时间、故障边界、RPO/RTO 公式及单调计时。

新入口：`dimlu-core/scripts/restore/ac25_drill.py`，辅以 `ac25_local.py`（隔离与进程边界）及 `ac25_storage.py`（S3、marker 和 §11.1）。本轮已在获准环境完成执行；复跑前提仍为 Python 3.10+、Java 21、已构建 `dimlu-core/target/dimlu-core.jar`、支持 SigV4 的 curl、准备好的本地镜像 `postgres:16.16`、`rustfs/rustfs:1.0.7`、`redis:7.4.12`。

```text
本轮实际运行：ac25-ea3f9f090078；完整命令和 stdout 由主控运行会话保留。
```

本轮证据目录为 `evidence/p1/ac25-ea3f9f090078-drill/`，上述文件均已生成并通过独立只读核对。`#28` 的 AC-25 恢复脚本及 API 证据工作已完成；生产能力和 §11.2 仍单列，不由本裁决替代。
