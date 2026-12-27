# Dimlu 可观测 Bronze：SLI / SLO 与告警（D-04）

> 现状诚实口径：当前部署栈**没有 Prometheus / Grafana / Loki**（ADR-0009 锁定 6 组件足迹，不新增 sidecar）。
> Bronze 阶段以「容器健康探测 + 备份新鲜度脚本 + 结构化日志 + 可选 Webhook 告警」落地；
> 指标采集与告警去重留待独立运维批，不把脚本输出写成已具备监控平台。

## 1. SLI / SLO 表

| # | SLI | 目标（SLO） | 观测源 | 告警触发 |
|---|---|---|---|---|
| O-1 | 服务就绪 | nginx `/nginx-health` 与 core `/actuator/health` 均 200 | compose healthcheck（core 含 db/redis HealthIndicator，非 200 不切流） | 容器连续 3 次不 healthy；`docker compose ps` 非 healthy |
| O-2 | 备份新鲜度 | 最近成功备份 ≤ 600s（= 2×RPO 5min） | `outputs/backup/.last-success` 与最新 `base-*.dump` / `rustfs-*.tar.gz` mtime | `check-backup-freshness.py` exit 1；或 `scheduled-backup.sh` 输出 FAILURE |
| O-3 | 备份完整性 | 每轮 dump magic + `pg_restore --list` 通过 | `outputs/backup-log/backup-YYYYMM.log` 的 `SUCCESS` / `FAILURE` 行 | 任一 FAILURE 行；webhook 立即推送 |
| O-4 | 流程失败收敛 | deadletter 实例由 `FlowDeadletterConverger`（30s 周期）收敛至 `failed` | `flow_runs.last_error` / `status='failed'`、`flow_deployments` 台账 | 失败实例持续 >2 扫描周期未收敛，或部署 `bpmnHash` 不符 |
| O-5 | 恢复能力 | AC-25 RPO ≤ 5min / RTO ≤ 30min，演练间隔 ≤ 90 天 | `evidence/p1/ac25-*/timing.json`、`docs/deployment.md` §12.1 | 超过 90 天未演练或新 schema 变更后未复演 |

## 2. 告警通道与处置

### 2.1 备份失败即时通知（可选 Webhook）

`scheduled-backup.sh` 在任一失败分支统一走 `notify_failure`：先落 `FAILURE` 日志，再在配置了
`DIMLU_BACKUP_ALERT_WEBHOOK` 时 POST 一段 JSON（`{"text":"Dimlu backup FAILURE: ..."}`）到企业微信/飞书/自托管告警网关。
未配置时仅写日志；通知投递失败只记 `WARN`，不掩盖原备份失败（退出码仍为非 0）。

```bash
# 在宿主机调度环境（非 compose 容器）注入，例如任务计划的环境变量或包装脚本
export DIMLU_BACKUP_ALERT_WEBHOOK="https://your-alert-gateway.example/hook"
```

### 2.2 备份新鲜度巡检（建议随任务计划每 5 分钟或人工巡检执行）

```bash
python3 dimlu-core/scripts/backup/check-backup-freshness.py --max-age 600 --json
# 退出码 0 = 新鲜；1 = 过期/缺失（missing_* / stale_*）；2 = 参数错误
```

默认目录 `outputs/backup`（与 `scheduled-backup.sh` 同源），可用 `--dir` 覆盖。

### 2.3 值班动作

1. `FAILURE` 或新鲜度 ALERT → 先查 `outputs/backup-log/backup-YYYYMM.log` 最近 20 行定位失败阶段（pg_dump / WAL LSN / magic / pg_restore --list / rustfs tar）。
2. 确认 Docker Desktop 与 compose 栈运行中；若是重入锁跳过（`WARN previous run still holding lock`），检查是否有卡死进程占用 `outputs/backup/.lock`。
3. 修复后手动触发一轮 `schtasks /Run /TN "Dimlu Scheduled Backup"`（或直跑 `scheduled-backup.sh`），以 `SUCCESS` 行与 `.last-success` mtime 刷新为准。
4. 超过 2 个 RPO 窗口（10min）仍无成功备份 → 停止发布与数据变更操作，按 `docs/deployment.md` §8 恢复路径评估。

## 3. 检查命令与证据

| 项 | 命令 | 通过标准 |
|---|---|---|
| 容器就绪 | `docker compose ps` | 四服务 healthy（core 走 `/actuator/health` HTTP 200） |
| 备份新鲜度 | `python3 dimlu-core/scripts/backup/check-backup-freshness.py` | exit 0 |
| 备份告警行为 | `npx vitest run tests/backup-freshness.test.ts` | 5/5（含 webhook 真实投递与投递失败兜底） |
| 安全头 / HSTS | `npx vitest run tests/csp-policy.test.ts` | 4/4；HTTPS 转发下实测 `Strict-Transport-Security` |

## 4. 已知边界（不虚报）

- **无指标时序库与告警抑制**：当前只有健康检查与脚本判定，不能提供 P95 延迟、错误率时序或告警去重。
- **TLS 终止不在本栈内**：nginx 仅 80 端口；HSTS 仅在 `$https=on` 或 `X-Forwarded-Proto: https` 时下发，生产需前置 TLS 终止（见 `docs/deployment.md` §14）。
- **P0-2 调度未注册前**：`check-backup-freshness.py` 会如实 ALERT（`.last-success` 缺失/过期），这是预期行为，不是脚本误报。
