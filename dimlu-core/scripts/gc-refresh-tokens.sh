#!/usr/bin/env bash
# 清理过期 refresh_tokens 行（P2-SPEC-JWT §3.2：idx_refresh_expiry 支撑的手动 GC）。
# 默认 dry-run，加 --apply 才真正删除；仅删除 expires_at 已过且已轮换/已吊销的行——
# 过期但从未轮换/吊销的行保留 30 天再删（供重用检测与审计追溯）。
set -euo pipefail

APPLY="${1:-}"
PGHOST="${DIMLU_PG_HOST:-127.0.0.1}"
PGUSER="${DIMLU_PG_USER:-dimlu}"
PGDB="${DIMLU_PG_DB:-dimlu}"

# 参数化查询（E02：禁止字符串拼接进 SQL），:grace 控制保留窗口
SQL="DELETE FROM refresh_tokens
     WHERE expires_at < now() - (:grace || ' days')::interval
       AND coalesce(rotated_at, revoked_at) IS NOT NULL
     RETURNING id;"
GRACE="${DIMLU_REFRESH_GC_GRACE_DAYS:-30}"

if [ "$APPLY" = "--apply" ]; then
  COUNT="$(psql -h "$PGHOST" -U "$PGUSER" -d "$PGDB" -v grace="$GRACE" -Atc "$SQL" | wc -l)"
  echo "已删除过期 refresh_tokens 行数=$COUNT（grace=${GRACE}d）"
else
  COUNT="$(psql -h "$PGHOST" -U "$PGUSER" -d "$PGDB" -v grace="$GRACE" -Atc \
    "SELECT count(*) FROM refresh_tokens
     WHERE expires_at < now() - (:grace || ' days')::interval
       AND coalesce(rotated_at, revoked_at) IS NOT NULL;")"
  echo "待清理过期 refresh_tokens 行数=$COUNT（dry-run，grace=${GRACE}d；加 --apply 执行）"
fi
