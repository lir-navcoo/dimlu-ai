#!/usr/bin/env bash
# 清理孤儿 bundle（P1 手动 GC；§5.3 release PG 提交失败会留孤儿 blob）。
# 做法：列出 buckets/rustfs 下 bundles/{tenant}/*.json，反查 release.bundle_key，
# 不在库中的对象视为孤儿。默认 dry-run，加 --apply 才真正删除。
set -euo pipefail

APPLY="${1:-}"
AWS="${AWS:-aws}"
BUCKET="${DIMLU_RUSTFS_BUCKET:-dimlu}"
PGHOST="${DIMLU_PG_HOST:-127.0.0.1}"
PGUSER="${DIMLU_PG_USER:-dimlu}"
PGDB="${DIMLU_PG_DB:-dimlu}"
ENDPOINT="${DIMLU_RUSTFS_ENDPOINT:-http://127.0.0.1:9000}"

TMP="$(mktemp)"
trap 'rm -f "$TMP"' EXIT

$AWS s3api list-objects-v2 --endpoint-url "$ENDPOINT" --bucket "$BUCKET" \
  --prefix 'bundles/' --query 'Contents[].Key' --output text | tr '\t' '\n' | \
  grep '\.json$' > "$TMP" || true

ORPHANS=0
while read -r KEY; do
  [ -z "$KEY" ] && continue
  BUNDLE_KEY="$(basename "$KEY" .json)"
  # 参数化查询（E02：禁止字符串拼接进 SQL）
  FOUND="$(psql -h "$PGHOST" -U "$PGUSER" -d "$PGDB" -v bk="$BUNDLE_KEY" -Atc \
    "SELECT 1 FROM release WHERE bundle_key = :'bk' LIMIT 1;" 2>/dev/null || true)"
  if [ -z "$FOUND" ]; then
    echo "ORPHAN $KEY"
    ORPHANS=$((ORPHANS+1))
    if [ "$APPLY" = "--apply" ]; then
      $AWS s3api delete-object --endpoint-url "$ENDPOINT" --bucket "$BUCKET" --key "$KEY"
    fi
  fi
done < "$TMP"

echo "孤儿对象数=$ORPHANS（${APPLY:-dry-run}）"
