#!/usr/bin/env bash
# 真库 E2E 门禁编排（GLOBAL-REVIEW F-P1-1 / F-P1-7）：自包含隔离栈 → seed → 冒烟 → 清理。
# 用法：
#   bash scripts/e2e/run-e2e.sh            # 起隔离栈 + 跑全套（CI 用 node 模式）
#   E2E_BASE=http://... node scripts/e2e/live-smoke.mjs   # 只跑冒烟（对已运行栈）
# 纪律：一次性资源（容器 + 卷 + 端口），trap 保证清理；共享栈零接触；凭据只驻内存。
set -Eeuo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
CORE="$ROOT/dimlu-core"
COMP="$ROOT/dimlu-compiler"
E2E_PORT_BACKEND="${E2E_PORT_BACKEND:-55935}"
# hook 端口动态探测：Windows Hyper-V 随机保留 TCP 端口段，硬编码端口会命中 EACCES
# （实测 55405–55504 被排除）；TIME_WAIT 也会让固定端口 EADDRINUSE。探测到的空闲端口
# 同时传给 core 容器（HOOK 地址写入 flowDoc）与 live-smoke.mjs，CI(Linux) 同样适用。
if [ -z "${E2E_PORT_HOOK:-}" ]; then
  E2E_PORT_HOOK="$(node -e "const s=require('net').createServer();s.listen(0,'0.0.0.0',()=>{console.log(s.address().port);s.close();})")"
fi
PREFIX="${E2E_PREFIX:-dimlu-e2e}"
# 每次运行用唯一网络名，避免 Docker Desktop 偶发残留同名网络导致 create 失败（且支持并发隔离栈）
NET="${E2E_NET:-${PREFIX}-net-$$}"
PW='E2eTestAdmin!2026'

cleanup() {
  if [ "${E2E_KEEP:-0}" = "1" ]; then
    echo "[e2e] E2E_KEEP=1：保留容器供排障（手动清理：docker rm -f ${PREFIX}-* && docker network rm $NET）"
    return
  fi
  echo "[e2e] cleanup: 停止并删除一次性容器与网络"
  docker rm -f "${PREFIX}-core" "${PREFIX}-pg" "${PREFIX}-redis" "${PREFIX}-rustfs" "${PREFIX}-compiler" >/dev/null 2>&1 || true
  docker network rm "$NET" >/dev/null 2>&1 || true
  docker volume rm "${PREFIX}-rustdata" >/dev/null 2>&1 || true
}
trap cleanup EXIT

if [ "${E2E_SKIP_BUILD:-0}" = "1" ]; then
  echo "[e2e] E2E_SKIP_BUILD=1：跳过镜像重建（排障用）"
else
  echo "[e2e] 1/6 重建 compiler 镜像（含 C3 flow translate 端点；构建上下文=仓库根）"
  if ! docker build -q -f "$COMP/Dockerfile" -t dimlu-compiler:0.1.0 "$ROOT" >/dev/null; then
    docker image inspect dimlu-compiler:0.1.0 >/dev/null 2>&1 \
      && echo "[e2e] 警告：compiler 重建失败（网络？），回退已有镜像" \
      || { echo "[e2e] compiler 重建失败且无已有镜像"; exit 1; }
  fi
  echo "[e2e] 2/6 重建 core 镜像（当前源码；构建上下文=dimlu-core/）"
  if ! docker build -q -t dimlu-core:local "$CORE" >/dev/null; then
    docker image inspect dimlu-core:local >/dev/null 2>&1 \
      && echo "[e2e] 警告：core 重建失败（网络？），回退已有镜像" \
      || { echo "[e2e] core 重建失败且无已有镜像"; exit 1; }
  fi
fi

echo "[e2e] 3/6 起隔离网络与基础设施"
docker network create "$NET" >/dev/null
PG_PW="e2epg$(date +%s)"
REDIS_PW="e2eredis$(date +%s)"
MASTER_KEY="$(openssl rand -base64 32)"
JWT_SECRET="e2e-jwt-$(openssl rand -hex 32)"
SIGN_SECRET="e2e-sign-$(openssl rand -hex 24)"

docker run -d --name "${PREFIX}-pg" --network "$NET" \
  -e POSTGRES_DB=dimlu -e POSTGRES_USER=dimlu -e POSTGRES_PASSWORD="$PG_PW" \
  postgres:16.16 >/dev/null
docker run -d --name "${PREFIX}-redis" --network "$NET" \
  redis:7.4.12 redis-server --save '' --appendonly no --requirepass "$REDIS_PW" >/dev/null
# RustFS 凭据用固定长值（AK≥16/SK≥32，避免短值被拒）；一次性隔离栈无泄露风险。
E2E_RUST_AK="e2eak0123456789abcdef"
E2E_RUST_SK="e2esk0123456789abcdef0123456789abcdef"
# 用 named volume 并预建 /data/rustfs0（rustfs 启动要求卷内该路径存在，空卷会 FATAL Volume not found）。
# MSYS_NO_PATHCONV=1：Git Bash 会把 -v 的 /data 改写成 Windows 路径，导致挂载失败（部署文档 §12 同款坑）。
docker volume create "${PREFIX}-rustdata" >/dev/null
MSYS_NO_PATHCONV=1 docker run --rm -v "${PREFIX}-rustdata:/data" busybox:1.36 sh -c 'mkdir -p /data/rustfs0 && chmod -R 777 /data' >/dev/null
MSYS_NO_PATHCONV=1 docker run -d --name "${PREFIX}-rustfs" --network "$NET" \
  -v "${PREFIX}-rustdata:/data" \
  -e RUSTFS_VOLUMES=/data/rustfs0 -e RUSTFS_ADDRESS=0.0.0.0:9000 \
  -e RUSTFS_CONSOLE_ADDRESS=0.0.0.0:9001 -e RUSTFS_CONSOLE_ENABLE=true \
  -e RUSTFS_ACCESS_KEY="$E2E_RUST_AK" -e RUSTFS_SECRET_KEY="$E2E_RUST_SK" \
  rustfs/rustfs:1.0.7 >/dev/null
docker run -d --name "${PREFIX}-compiler" --network "$NET" \
  -e NODE_ENV=production dimlu-compiler:0.1.0 >/dev/null

echo "[e2e] 4/6 等基础设施健康"
for c in pg redis rustfs compiler; do
  for i in $(seq 1 60); do
    if docker inspect "${PREFIX}-$c" --format '{{.State.Running}}' 2>/dev/null | grep -q true; then break; fi
    sleep 1
  done
done
# PG 用 pg_isready 确认可接
for i in $(seq 1 60); do
  docker exec "${PREFIX}-pg" pg_isready -U dimlu -d dimlu >/dev/null 2>&1 && break
  sleep 1
done
# RustFS 用 /health 确认可接（core 启动探针会 HEAD bucket）
for i in $(seq 1 60); do
  docker exec "${PREFIX}-rustfs" curl -sf http://127.0.0.1:9000/health >/dev/null 2>&1 && break
  sleep 1
done

echo "[e2e] 5/6 初始化 schema + seed 用户 + 起 core（node 模式）"
docker exec -i "${PREFIX}-pg" psql -U dimlu -d dimlu -v ON_ERROR_STOP=1 < "$CORE/db/schema.sql" >/dev/null
# seed 用户 hash 是固定值（见 seed-e2e-users.sql），明文 $PW
docker exec -i "${PREFIX}-pg" psql -U dimlu -d dimlu -v ON_ERROR_STOP=1 < "$ROOT/scripts/e2e/seed-e2e-users.sql" >/dev/null

docker run -d --name "${PREFIX}-core" --network "$NET" -p "127.0.0.1:${E2E_PORT_BACKEND}:8080" \
  --add-host host.docker.internal:host-gateway \
  -e DIMLU_PG_URL="jdbc:postgresql://${PREFIX}-pg:5432/dimlu" \
  -e DIMLU_PG_USER=dimlu -e DIMLU_PG_PASSWORD="$PG_PW" \
  -e DIMLU_REDIS_URL="redis://:${REDIS_PW}@${PREFIX}-redis:6379" \
  -e DIMLU_AUTH_MODE=jwt -e DIMLU_P2_JWT_SECRET="$JWT_SECRET" \
  -e DIMLU_P1_SIGNING_ACTIVE_KID=e2e-k1 -e DIMLU_P1_SIGNING_SECRET="$SIGN_SECRET" \
  -e DIMLU_P1_SIGNING_ACCEPTED_KEYS='{}' \
  -e DIMLU_P3_COMPILE_MODE=node -e DIMLU_P3_COMPILER_URL="http://${PREFIX}-compiler:9100" \
  -e DIMLU_C2_DATA_MODE=demo \
  -e DIMLU_C2_HTTP_ALLOWLIST='host.docker.internal,127.0.0.1' \
  -e DIMLU_C2_CREDENTIALS_MASTER_KEY="$MASTER_KEY" \
  -e DIMLU_RUSTFS_ENDPOINT="http://${PREFIX}-rustfs:9000" \
  -e DIMLU_RUSTFS_ACCESS_KEY="$E2E_RUST_AK" -e DIMLU_RUSTFS_SECRET_KEY="$E2E_RUST_SK" \
  -e DIMLU_RUSTFS_BUCKET=dimlu -e DIMLU_RUSTFS_REGION=us-east-1 \
  -e DIMLU_RUSTFS_PROBE_ON_STARTUP=false \
  dimlu-core:local >/dev/null

echo "[e2e] 等 core 就绪"
for i in $(seq 1 90); do
  code=$(curl -s -o /dev/null -w '%{http_code}' -X POST "http://127.0.0.1:${E2E_PORT_BACKEND}/api/v1/auth/login" \
    -H 'Content-Type: application/json' -d '{}' 2>/dev/null || true)
  [ "$code" = "400" ] && break
  sleep 1
done

echo "[e2e] 6/6 跑真库冒烟"
E2E_BASE="http://127.0.0.1:${E2E_PORT_BACKEND}" E2E_HOOK_PORT="$E2E_PORT_HOOK" \
  E2E_CONVERGE_TIMEOUT_MS="${E2E_CONVERGE_TIMEOUT_MS:-50000}" \
  E2E_PW="$PW" node "$ROOT/scripts/e2e/live-smoke.mjs"
