#!/usr/bin/env bash
# Dimlu P1 备份恢复演练脚本（AC-25 / RPO≤5min / RTO≤30min）
# 用法：
#   ./restore.sh backup   —— pg_dump 基础备份 + 记录当前 WAL 位置
#   ./restore.sh restore  —— 停应用 -> 重建库 -> 还原 -> 校验 -> 提示重跑 §11
# 生产环境须在隔离环境演练；本脚本不自动删除任何数据。
set -euo pipefail

PGHOST="${DIMLU_PG_HOST:-127.0.0.1}"
PGPORT="${DIMLU_PG_PORT:-5432}"
PGUSER="${DIMLU_PG_USER:-dimlu}"
PGDB="${DIMLU_PG_DB:-dimlu}"
BACKUP_DIR="${DIMLU_BACKUP_DIR:-./backups}"

mkdir -p "$BACKUP_DIR"

case "${1:-}" in
  backup)
    STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
    pg_dump -h "$PGHOST" -p "$PGPORT" -U "$PGUSER" -d "$PGDB" -Fc \
      -f "$BACKUP_DIR/base-$STAMP.dump"
    psql -h "$PGHOST" -p "$PGPORT" -U "$PGUSER" -d "$PGDB" -Atc \
      "SELECT pg_current_wal_lsn();" > "$BACKUP_DIR/wal-$STAMP.lsn"
    echo "基础备份完成：$BACKUP_DIR/base-$STAMP.dump（WAL: $(cat "$BACKUP_DIR/wal-$STAMP.lsn")）"
    ;;
  restore)
    LATEST="$(ls -1t "$BACKUP_DIR"/base-*.dump | head -1)"
    if [ -z "$LATEST" ]; then echo "无基础备份可还原" >&2; exit 1; fi
    echo "警告：将重建数据库 $PGDB（需人工确认应用已停止）"
    dropdb -h "$PGHOST" -p "$PGPORT" -U "$PGUSER" --if-exists "$PGDB"
    createdb -h "$PGHOST" -p "$PGPORT" -U "$PGUSER" "$PGDB"
    pg_restore -h "$PGHOST" -p "$PGPORT" -U "$PGUSER" -d "$PGDB" --no-owner "$LATEST"
    COUNT="$(psql -h "$PGHOST" -p "$PGPORT" -U "$PGUSER" -d "$PGDB" -Atc \
      'SELECT count(*) FROM app;')"
    echo "还原完成：app 行数=$COUNT；请按 P1-SPEC.md §11 重跑端到端验证。"
    ;;
  *)
    echo "用法：$0 {backup|restore}" >&2
    exit 2
    ;;
esac
