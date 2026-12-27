#!/usr/bin/env bash
# Dimlu 定时备份调度脚本（R-1 / AC-25 RPO<=5min 落地，2026-12-14 卜宕机）
#
# 语义：每 5 分钟一次 PG 全量快照（pg_dump -Fc）+ RustFS 卷快照（tar.gz）
#       + 完整性校验 + 保留策略清理 + 日志。每次运行独立可重入。
#
# 为什么是高频全量 dump 而非 WAL 归档增量：
#   - 本库为 MVP 量级（dump 实测秒级完成），全量快照 RPO = 调度间隔（5min），
#     无需引入 WAL 归档/pgBackRest 等恢复链改造（改动恢复流程 = QA 已验证路径作废）
#   - restore.sh 的备份/恢复逻辑（QA 演练已验证）原样兼容本脚本产物
#
# 纪律对齐：
#   - 坑 2：对 pgdata 卷的备份只用 `docker compose exec`（不旁挂第二个 postmaster）
#   - RustFS 卷快照用一次性容器 ro 挂载 + 流式 tar（bundle 写后不可变，
#     正在写入的单个对象存在毫秒级撕裂窗口，已登记 docs/deployment.md §12）
#   - 产物与日志不进 git（.gitignore 已覆盖 outputs/backup*/）
#
# 用法：scheduled-backup.sh            # 完整一轮（dump + rustfs + 校验 + 清理）
# 退出码：0 成功；非 0 失败（失败时日志行以 FAILURE 开头，醒目可 grep）
set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CORE_DIR="$(cd "$SCRIPT_DIR/../.." && pwd)"          # dimlu-core/
BACKUP_DIR="${DIMLU_BACKUP_DIR:-$CORE_DIR/../outputs/backup}"
LOG_DIR="${DIMLU_BACKUP_LOG_DIR:-$CORE_DIR/../outputs/backup-log}"
KEEP_PG="${DIMLU_BACKUP_KEEP_PG:-48}"                 # 保留最近 48 份 PG dump（5min 间隔 ≈ 4 小时窗口）
KEEP_RUSTFS="${DIMLU_BACKUP_KEEP_RUSTFS:-14}"         # 保留最近 14 份 RustFS 快照（发布低频，7 天量级）
LOCK_DIR="$BACKUP_DIR/.lock"

mkdir -p "$BACKUP_DIR" "$LOG_DIR"
STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
LOG_FILE="$LOG_DIR/backup-$(date -u +%Y%m).log"

log() { printf '%s %s %s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$1" "$2" >> "$LOG_FILE"; }

# 失败告警通知（D-04）：配置 DIMLU_BACKUP_ALERT_WEBHOOK 时 POST JSON 到运维通道
# （企业微信/飞书/自托管告警网关均可）；未配置则只写日志，零外部依赖。
# 通知失败不能掩盖原备份失败（|| true），仍以原退出码结束。
notify_failure() {
  local reason="$1" detail="${2:-}"
  log FAILURE "$reason stamp=$STAMP${detail:+ $detail}"
  if [ -n "${DIMLU_BACKUP_ALERT_WEBHOOK:-}" ]; then
    local safe_host payload
    safe_host="$(hostname | tr -cd 'A-Za-z0-9._-')"
    payload="$(printf '{"text":"Dimlu backup FAILURE: %s (stamp=%s, host=%s, log=%s%s)"}' \
      "$reason" "$STAMP" "$safe_host" "$LOG_FILE" "${detail:+; $detail}")"
    curl -fsS --max-time 5 -H 'Content-Type: application/json' \
      -d "$payload" "$DIMLU_BACKUP_ALERT_WEBHOOK" >/dev/null 2>&1 \
      || log WARN "alert webhook delivery failed stamp=$STAMP"
  fi
}

# 防重入：上一轮未结束（dump 卡死/宿主机休眠恢复竞态）则本轮直接退出，不并行双跑
if ! mkdir "$LOCK_DIR" 2>/dev/null; then
  log WARN "previous run still holding lock, skipping this round"
  exit 0
fi
trap 'rmdir "$LOCK_DIR" 2>/dev/null || true' EXIT

cd "$CORE_DIR"

START_TS="$(date +%s)"
log INFO "backup round start stamp=$STAMP"

# ---- 1) PG 全量快照（compose exec，走容器本地 trust 通道，凭据不出 .env 到命令行）----
DUMP_FILE="$BACKUP_DIR/base-$STAMP.dump"
if docker compose exec -T postgres pg_dump -U dimlu -d dimlu -Fc > "$DUMP_FILE"; then
  DUMP_BYTES="$(wc -c < "$DUMP_FILE")"
else
  rm -f "$DUMP_FILE"
  notify_failure "pg_dump failed"
  exit 1
fi

# WAL 位置记录（与 restore.sh 同源；审计/一致性比对用）
docker compose exec -T postgres psql -U dimlu -d dimlu -Atc \
  "SELECT pg_current_wal_lsn();" > "$BACKUP_DIR/wal-$STAMP.lsn" 2>/dev/null || {
  notify_failure "wal lsn capture failed"
  exit 1
}

# ---- 2) PG dump 校验：magic + pg_restore --list 结构完整性（坏包不过闸）----
DUMP_MAGIC="$(head -c 5 "$DUMP_FILE")"
if [ "$DUMP_MAGIC" != "PGDMP" ]; then
  notify_failure "dump magic check failed" "bytes=$DUMP_BYTES"
  exit 1
fi
if ! docker compose exec -i postgres sh -ec \
      'cat > /tmp/verify.dump && pg_restore --list /tmp/verify.dump >/dev/null && rm -f /tmp/verify.dump' \
      < "$DUMP_FILE"; then
  notify_failure "pg_restore --list verification failed" "bytes=$DUMP_BYTES"
  exit 1
fi

# ---- 3) RustFS 卷快照（一次性容器 ro 挂载流式 tar，无第二个写入者）----
RUSTFS_FILE="$BACKUP_DIR/rustfs-$STAMP.tar.gz"
RUSTFS_VOL="dimlu-core_rustfsdata"
# MSYS_NO_PATHCONV：Git Bash 会把 -v 的 /src 改写成本地 Windows 路径，导致挂载失败（§12 已登记）
if MSYS_NO_PATHCONV=1 docker run --rm -v "$RUSTFS_VOL:/src:ro" postgres:16.16 tar czf - -C /src . > "$RUSTFS_FILE"; then
  RUSTFS_BYTES="$(wc -c < "$RUSTFS_FILE")"
  RUSTFS_OBJECTS="$(tar -tzf "$RUSTFS_FILE" | grep -v '/$' | wc -l)"
  tar -tzf "$RUSTFS_FILE" > "$BACKUP_DIR/rustfs-inventory-$STAMP.lst"
else
  rm -f "$RUSTFS_FILE"
  notify_failure "rustfs volume tar failed"
  exit 1
fi

# ---- 4) 保留策略：只清理本脚本命名规约的文件，restore.sh 人工产物不受影响 ----
# 保留策略：不用 xargs（部分 Windows 环境继承超大 env 时 xargs exec 失败，§12 已登记）
while IFS= read -r f; do rm -f "$f"; done < <(ls -1t "$BACKUP_DIR"/base-*.dump 2>/dev/null | tail -n +$((KEEP_PG + 1)))
while IFS= read -r f; do rm -f "$f"; done < <(ls -1t "$BACKUP_DIR"/wal-*.lsn 2>/dev/null | tail -n +$((KEEP_PG + 1)))
while IFS= read -r f; do rm -f "$f"; done < <(ls -1t "$BACKUP_DIR"/rustfs-*.tar.gz 2>/dev/null | tail -n +$((KEEP_RUSTFS + 1)))
while IFS= read -r f; do rm -f "$f"; done < <(ls -1t "$BACKUP_DIR"/rustfs-inventory-*.lst 2>/dev/null | tail -n +$((KEEP_RUSTFS + 1)))

# ---- 5) 成功标记（新鲜度监控：.last-success mtime 即最近一次成功备份时间）----
touch "$BACKUP_DIR/.last-success"
ELAPSED="$(( $(date +%s) - START_TS ))"
log SUCCESS "stamp=$STAMP pg_bytes=$DUMP_BYTES rustfs_bytes=$RUSTFS_BYTES rustfs_objects=$RUSTFS_OBJECTS elapsed_s=$ELAPSED keep_pg=$KEEP_PG keep_rustfs=$KEEP_RUSTFS"
echo "备份完成：$DUMP_FILE ($DUMP_BYTES B) + $RUSTFS_FILE ($RUSTFS_BYTES B, $RUSTFS_OBJECTS objects, ${ELAPSED}s)"
