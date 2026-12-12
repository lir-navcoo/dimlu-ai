# Dimlu Core — P1 最小发布闭环后端

Spring Boot 3.4.13 单 JAR 控制面，实现 Draft → Revision → Release → Pointer 发布状态机。
契约见 `docs/specs/P1-SPEC.md`（架构师签发，字段不可单方改）。

## 技术栈与版本（写死，禁 latest）

| 组件 | 版本 |
|---|---|
| JDK / Maven | 21.0.13 / 3.9.16 |
| Spring Boot parent | 3.4.13 |
| Spring Cloud BOM | 2024.0.3 |
| MyBatis-Plus（Boot3 starter + jsqlparser） | 3.5.14 |
| PostgreSQL driver | 42.7.7 |
| AWS SDK S3 | 2.29.29 |
| networknt json-schema-validator | 1.5.9 |

## 目录与依赖方向

`src/main/java/dev/dimlu/core/` 下 9 个包：`common / app / draft / revision / release / pointer / capability / storage / infra`。
每上下文内依赖单向：`api → application → domain → port ← infra`。领域层不 import Spring/MyBatis。

- 单文件 ≤ 300 行；入口 `DimluApplication` 只装配
- 所有 SQL 在 `src/main/resources/mapper/*.xml` 用 `#{}` 参数化（E02）
- 租户隔离由 `TenantLineInnerInterceptor` 统一注入 `tenant_id`（E09 / AC-16）
- 幂等键 `Idempotency-Key` + 乐观锁 `If-Match` / `expectedVersion`

## 本地启动

### 1) 起基础设施

```bash
cd dimlu-core
docker compose up -d postgres redis rustfs
docker compose ps   # 三个服务 healthy
```

### 2) 初始化数据库（手动，P1 无迁移工具）

```bash
psql -h 127.0.0.1 -U dimlu -d dimlu -f db/schema.sql
# 提示密码 dimlu；脚本幂等可重复执行
psql -h 127.0.0.1 -U dimlu -d dimlu -c '\dt'   # 应见 6 张表
```

### 3) 配置环境变量（缺失即启动失败）

```bash
export DIMLU_PG_URL='jdbc:postgresql://127.0.0.1:5432/dimlu'
export DIMLU_PG_USER=dimlu
export DIMLU_PG_PASSWORD=dimlu
export DIMLU_REDIS_URL='redis://127.0.0.1:6379'
export DIMLU_P1_TENANT_ID='11111111-1111-1111-1111-111111111111'
export DIMLU_P1_USER_ID='22222222-2222-2222-2222-222222222222'
export DIMLU_P1_SIGNING_SECRET='change-me-in-real-env-32chars-min'
export DIMLU_RUSTFS_ENDPOINT='http://127.0.0.1:9000'
export DIMLU_RUSTFS_ACCESS_KEY=dimluaccess
export DIMLU_RUSTFS_SECRET_KEY='dimlusecret0123456789'
export DIMLU_RUSTFS_BUCKET=dimlu
```

### 4) 启动后端

```bash
mvn spring-boot:run
# 观察 RUSTFS_PROBE 每行 supported:true；任一必需操作 false 则进程退出
```

### 5) 端到端 curl（从空库）

如需测试 fixture，可用 `src/test/resources/fixtures/page-one.json`（合法 ApplicationSchema）。

```bash
APP=$(curl -s -X POST localhost:8080/api/v1/apps -H 'Content-Type: application/json' \
  -d '{"appKey":"demo","title":"演示"}' | jq -r .data.appId)

# 首次存草稿 v1（返回 ETag: "v1"）；请求体须把 schema 包在 {"schema":...} 里
python3 -c "import json;json.dump({'schema':json.load(open('src/test/resources/fixtures/page-one.json'))},open('/tmp/draft.json','w'))"
curl -s -X PUT "localhost:8080/api/v1/apps/$APP/draft" \
  -H 'Content-Type: application/json' -H 'If-Match: "v1"' \
  --data-binary @/tmp/draft.json

# 冻结 Revision
REV=$(curl -s -X POST "localhost:8080/api/v1/apps/$APP/revisions" \
  -H 'Content-Type: application/json' -d '{"draftVersion":1}' | jq -r .data.revisionId)

# 发布（幂等键固定，重放返回同一 release）
REL=$(curl -s -X POST "localhost:8080/api/v1/apps/$APP/releases" \
  -H 'Idempotency-Key: p1-e2e-001' -H 'Content-Type: application/json' \
  -d "{\"revisionId\":\"$REV\"}" | jq -r .data.releaseId)

# 切 Pointer → 读 bundle
curl -s -X POST "localhost:8080/api/v1/apps/$APP/pointer" \
  -H 'Content-Type: application/json' \
  -d "{\"releaseId\":\"$REL\",\"expectedVersion\":1}"
curl -s "localhost:8080/api/v1/apps/$APP/releases/1/bundle" | jq '.data.bundle.schemaHash'
```

> 注意：错误流（老 ETag 再存）需先成功把草稿推进到 v2 再用 v1 的 If-Match，
> 否则 v1 == 当前版本属于合法 CAS（见 P1-SPEC 实现注记）。

## 测试与自检

```bash
mvn test        # 13 用例：canonical / 结构校验 / 全链路 / 幂等 / 冲突 / 越权 / 上下文装配
mvn package     # 生成 target/dimlu-core.jar
```

## 备份与 GC

- `scripts/restore/restore.sh backup|restore` —— PG 基础备份 + WAL 位置记录 / 还原
- `scripts/restore/gc-orphan-bundles.sh [--apply]` —— 反查 release 表清理孤儿 bundle（默认 dry-run）

## 内部端点（仅容器网络，Nginx 不暴露）

- `GET /internal/health` —— `{status, tenantContext, rustfsProbe}`
- `GET /internal/storage/capabilities` —— `{"HeadBucket":true,...}`
