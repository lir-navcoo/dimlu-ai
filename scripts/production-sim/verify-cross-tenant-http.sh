#!/usr/bin/env bash
# 生产模拟跨租户 HTTP 404 验证：默认 dry-run，只有显式 --execute 才发请求/写数据。
# A/B 必须是两个独立后端进程，连接同一 prod-sim DB，但 DIMLU_P1_TENANT_ID 不同。
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
DEFAULT_OUT="$REPO_ROOT/evidence/p1/production-readiness-20261202/nonfunctional"
DEFAULT_SCHEMA="$REPO_ROOT/dimlu-core/src/test/resources/fixtures/page-one.json"
MODE=dry-run
OUT_DIR="${OUT_DIR:-$DEFAULT_OUT}"
SCHEMA_FILE="${SCHEMA_FILE:-$DEFAULT_SCHEMA}"

usage() {
  printf '%s\n' \
    'Usage: verify-cross-tenant-http.sh [--dry-run|--execute] [--out-dir DIR] [--schema FILE]' \
    '' \
    'Required env (both modes): A_BASE_URL B_BASE_URL A_TENANT_ID B_TENANT_ID A_USER_ID B_USER_ID A_PG_URL B_PG_URL' \
    'Execute also requires: PROD_SIM_CROSS_TENANT_AUTHORIZED=1' \
    'A_PG_URL and B_PG_URL must be identical; only their SHA-256 is written to evidence.' \
    'Default mode is dry-run: no HTTP, no data mutation, no evidence files.'
}

fail() { printf 'ERROR: %s\n' "$*" >&2; exit 2; }

validate_env() {
  local missing=0 name
  for name in A_BASE_URL B_BASE_URL A_TENANT_ID B_TENANT_ID A_USER_ID B_USER_ID A_PG_URL B_PG_URL; do
    if [[ -z "${!name:-}" ]]; then
      printf 'MISSING ENV: %s\n' "$name" >&2
      missing=1
    fi
  done
  [[ $missing -eq 0 ]] || fail 'preflight env validation failed'
  [[ "$A_TENANT_ID" != "$B_TENANT_ID" ]] || fail 'A_TENANT_ID and B_TENANT_ID must differ'
  [[ "$A_PG_URL" == "$B_PG_URL" ]] || fail 'A_PG_URL and B_PG_URL must point to the same prod-sim DB'
  [[ -f "$SCHEMA_FILE" ]] || fail "schema fixture not found: $SCHEMA_FILE"
  if [[ "$MODE" == execute && "${PROD_SIM_CROSS_TENANT_AUTHORIZED:-}" != "1" ]]; then
    fail 'execute requires PROD_SIM_CROSS_TENANT_AUTHORIZED=1'
  fi
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --dry-run) MODE=dry-run; shift ;;
    --execute) MODE=execute; shift ;;
    --out-dir) OUT_DIR="$2"; shift 2 ;;
    --schema) SCHEMA_FILE="$2"; shift 2 ;;
    -h|--help) usage; exit 0 ;;
    *) fail "unknown argument: $1" ;;
  esac
done

validate_env

json_get() {
  python3 - "$1" "$2" <<'PY'
import json, sys
with open(sys.argv[1], encoding='utf-8') as f:
    obj = json.load(f)
for part in sys.argv[2].split('.'):
    obj = obj[part]
print(obj)
PY
}

http_request() {
  local name="$1" method="$2" url="$3" body="${4:-}"
  shift 4 || true
  local -a args=(-sS -o "$OUT_DIR/$name.body" -D "$OUT_DIR/$name.headers" -w '%{http_code}' -X "$method")
  if [[ -n "$body" ]]; then
    args+=(-H 'Content-Type: application/json' --data "$body")
  fi
  local header
  for header in "$@"; do args+=(-H "$header"); done
  local code
  code="$(curl "${args[@]}" "$url" || true)"
  printf '%s' "$code" > "$OUT_DIR/$name.status"
  printf '%s' "$code"
}

expect_http() {
  local name="$1" expected="$2" actual
  actual="$(cat "$OUT_DIR/$name.status")"
  [[ "$actual" == "$expected" ]] || fail "$name: HTTP $actual, expected $expected; body=$(cat "$OUT_DIR/$name.body")"
}

expect_api_code() {
  local name="$1" expected="$2"
  python3 - "$OUT_DIR/$name.body" "$expected" "$name" <<'PY'
import json, sys
with open(sys.argv[1], encoding='utf-8') as f:
    obj = json.load(f)
if str(obj.get('code')) != str(sys.argv[2]):
    raise SystemExit(f'{sys.argv[3]}: api code={obj.get("code")}, expected={sys.argv[2]}')
PY
}

assert_tenant() {
  local name="$1" expected="$2" actual
  actual="$(json_get "$OUT_DIR/$name.body" data.tenantContext)"
  [[ "$actual" == "$expected" ]] || fail "$name: tenantContext=$actual, expected=$expected"
}

assert_not_found() {
  local name="$1"
  python3 - "$OUT_DIR/$name.body" "$OUT_DIR/$name.status" "$OUT_DIR/secrets.txt" "$name" <<'PY'
import json, sys
body_path, status_path, secrets_path, name = sys.argv[1:5]
raw = open(body_path, encoding='utf-8').read()
status = open(status_path, encoding='utf-8').read().strip()
if status != '404':
    raise SystemExit(f'{name}: HTTP {status}, expected 404')
try:
    obj = json.loads(raw)
except Exception as exc:
    raise SystemExit(f'{name}: non-JSON response: {exc}')
if obj.get('code') != 'NOT_FOUND':
    raise SystemExit(f'{name}: code={obj.get("code")}, expected NOT_FOUND')
if obj.get('data') != {}:
    raise SystemExit(f'{name}: data leaked={obj.get("data")!r}')
if obj.get('message') != '资源不存在或不属于当前租户':
    raise SystemExit(f'{name}: unexpected message={obj.get("message")!r}')
if not obj.get('requestId'):
    raise SystemExit(f'{name}: missing requestId')
secrets = [s.strip() for s in open(secrets_path, encoding='utf-8') if s.strip()]
leaked = [s for s in secrets if s in raw]
if leaked:
    raise SystemExit(f'{name}: business data leaked: {leaked}')
PY
}

build_body_files() {
  python3 - "$SCHEMA_FILE" "$OUT_DIR/create-app-body.json" "$APP_KEY" <<'PY'
import json, sys
json.dump({'appKey': sys.argv[3], 'title': 'Cross-tenant HTTP probe'}, open(sys.argv[2], 'w', encoding='utf-8'))
PY
  python3 - "$SCHEMA_FILE" "$OUT_DIR/draft-body.json" <<'PY'
import json, sys
schema = json.load(open(sys.argv[1], encoding='utf-8'))
json.dump({'schema': schema}, open(sys.argv[2], 'w', encoding='utf-8'))
PY
  python3 - "$OUT_DIR/revision-body.json" <<'PY'
import json, sys
json.dump({'draftVersion': 1}, open(sys.argv[1], 'w', encoding='utf-8'))
PY
}

build_secrets() {
  python3 - "$OUT_DIR/create_app.body" "$OUT_DIR/draft.body" "$OUT_DIR/revision.body" \
           "$OUT_DIR/release.body" "$SCHEMA_FILE" "$OUT_DIR/secrets.txt" <<'PY'
import json, sys
paths = sys.argv[1:5]
schema_path, out_path = sys.argv[5:7]
tokens = []
for path in paths:
    obj = json.load(open(path, encoding='utf-8'))
    data = obj.get('data') or {}
    for key in ('appId', 'appKey', 'documentHash', 'revisionId', 'schemaHash', 'releaseId', 'bundleKey'):
        value = data.get(key)
        if isinstance(value, str) and value:
            tokens.append(value)
schema = json.load(open(schema_path, encoding='utf-8'))
if isinstance(schema.get('title'), str) and schema['title']:
    tokens.append(schema['title'])
with open(out_path, 'w', encoding='utf-8') as f:
    for token in dict.fromkeys(tokens):
        f.write(token + '\n')
PY
}

probe_b() {
  local label="$1" path="$2"
  http_request "b_${label}_plain" GET "$B_BASE_URL$path" "" >/dev/null
  assert_not_found "b_${label}_plain"
  http_request "b_${label}_spoof" GET "$B_BASE_URL$path" "" \
    "X-Tenant-Id: $A_TENANT_ID" "X-User-Id: $A_USER_ID" >/dev/null
  assert_not_found "b_${label}_spoof"
}

print_plan() {
  printf '%s\n' \
    'MODE=dry-run (no HTTP, no data mutation, no evidence files)' \
    "A_BASE_URL=$A_BASE_URL B_BASE_URL=$B_BASE_URL" \
    "A_TENANT_ID=$A_TENANT_ID B_TENANT_ID=$B_TENANT_ID (must differ)" \
    'shared DB: A_PG_URL and B_PG_URL must be identical; only SHA-256 is recorded' \
    '' \
    '1) GET both /internal/health; assert tenantContext equals each process env tenant' \
    '2) A only: POST /apps; PUT /draft (If-Match "v1"); POST /revisions; POST /releases; POST /pointer' \
    '3) B: GET /apps/{appId}, /draft, /releases/1, /releases/1/bundle, /pointer' \
    '4) Repeat every B GET with spoof headers X-Tenant-Id and X-User-Id set to A context' \
    '5) Every B response must be HTTP 404, code NOT_FOUND, empty data, no A business token in body' \
    '' \
    'Execute command:' \
    "  PROD_SIM_CROSS_TENANT_AUTHORIZED=1 $0 --execute --out-dir '$OUT_DIR' --schema '$SCHEMA_FILE'"
}

if [[ "$MODE" == dry-run ]]; then
  print_plan
  exit 0
fi

[[ -d "$OUT_DIR" ]] || mkdir -p "$OUT_DIR"
APP_KEY="xtenant$(date -u +%Y%m%d%H%M%S)$(printf '%04x' $((RANDOM % 65536)))"
IDEM_KEY="xtenant-idem-$(date -u +%s)-$RANDOM"
{
  printf 'mode=execute\n'
  printf 'A_BASE_URL=%s\nB_BASE_URL=%s\n' "$A_BASE_URL" "$B_BASE_URL"
  printf 'A_TENANT_ID=%s\nB_TENANT_ID=%s\n' "$A_TENANT_ID" "$B_TENANT_ID"
  printf 'A_USER_ID=%s\nB_USER_ID=%s\n' "$A_USER_ID" "$B_USER_ID"
  printf 'shared_db_sha256=%s\n' "$(printf '%s' "$A_PG_URL" | sha256sum | awk '{print $1}')"
  printf 'app_key=%s\n' "$APP_KEY"
  printf 'idempotency_key=%s\n' "$IDEM_KEY"
} > "$OUT_DIR/run-manifest.txt"

http_request a_health GET "$A_BASE_URL/internal/health" "" >/dev/null
expect_http a_health 200
expect_api_code a_health 0
assert_tenant a_health "$A_TENANT_ID"
http_request b_health GET "$B_BASE_URL/internal/health" "" >/dev/null
expect_http b_health 200
expect_api_code b_health 0
assert_tenant b_health "$B_TENANT_ID"

build_body_files
http_request create_app POST "$A_BASE_URL/api/v1/apps" "$(cat "$OUT_DIR/create-app-body.json")" >/dev/null
expect_http create_app 201
expect_api_code create_app 0
APP_ID="$(json_get "$OUT_DIR/create_app.body" data.appId)"

http_request draft PUT "$A_BASE_URL/api/v1/apps/$APP_ID/draft" "$(cat "$OUT_DIR/draft-body.json")" 'If-Match: "v1"' >/dev/null
expect_http draft 200
expect_api_code draft 0

http_request revision POST "$A_BASE_URL/api/v1/apps/$APP_ID/revisions" "$(cat "$OUT_DIR/revision-body.json")" >/dev/null
expect_http revision 201
expect_api_code revision 0
REVISION_ID="$(json_get "$OUT_DIR/revision.body" data.revisionId)"

python3 - "$OUT_DIR/release-body.json" "$REVISION_ID" <<'PY'
import json, sys
json.dump({'revisionId': sys.argv[2]}, open(sys.argv[1], 'w', encoding='utf-8'))
PY
http_request release POST "$A_BASE_URL/api/v1/apps/$APP_ID/releases" "$(cat "$OUT_DIR/release-body.json")" "Idempotency-Key: $IDEM_KEY" >/dev/null
expect_http release 201
expect_api_code release 0
RELEASE_ID="$(json_get "$OUT_DIR/release.body" data.releaseId)"

python3 - "$OUT_DIR/pointer-body.json" "$RELEASE_ID" <<'PY'
import json, sys
json.dump({'releaseId': sys.argv[2], 'expectedVersion': 1}, open(sys.argv[1], 'w', encoding='utf-8'))
PY
http_request pointer POST "$A_BASE_URL/api/v1/apps/$APP_ID/pointer" "$(cat "$OUT_DIR/pointer-body.json")" >/dev/null
expect_http pointer 200
expect_api_code pointer 0

build_secrets
probe_b app "/api/v1/apps/$APP_ID"
probe_b draft "/api/v1/apps/$APP_ID/draft"
probe_b release "/api/v1/apps/$APP_ID/releases/1"
probe_b bundle "/api/v1/apps/$APP_ID/releases/1/bundle"
probe_b pointer "/api/v1/apps/$APP_ID/pointer"

printf 'PASS: 10 B-side probes returned 404 NOT_FOUND with no business data leakage\n' > "$OUT_DIR/summary.txt"
printf 'cross-tenant HTTP verification PASS; evidence=%s\n' "$OUT_DIR"
