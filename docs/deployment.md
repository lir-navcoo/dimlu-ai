# Dimlu 私有化部署与交付清单（P3 版）

- 日期：2026-12-13
- 作者：运维 卜宕机
- 依据：`docs/specs/P3-SPEC-NODECOMPILE.md`（§2 足迹选型、§5 服务契约、§8 配置契约）、`docs/decisions/ADR-0009-node-compiler-sidecar.md`（足迹 5→6 组件，主理人 2026-12-13 签字）、ADR-0002 部署形态、ADR-0003
- 本清单对应代码状态：P3 批次（Node 编译 sidecar）编排已落地，`dimlu-compiler` 服务代码由前端并行实现中

---

## 1. 部署足迹：6 组件

| # | 组件 | 版本（写死，禁 latest/浮动 tag） | 端口与暴露面 | 状态 | 内存预算 |
|---|---|---|---|---|---|
| 1 | dimlu-core（Java 单 JAR） | JDK 21.0.13 / Spring Boot 3.4.13（见 dimlu-core/README.md） | 8080，仅经 Nginx 对外 | 依赖 PG/Redis/RustFS | 见 ADR-0002 运维结论 |
| 2 | dimlu-compiler（Node sidecar） | 基础镜像 `node:22.23.4-slim`（Docker Hub 已核实，P3-SPEC §0.2）；应用镜像 `dimlu-compiler:0.1.0` | 9100，**仅容器网络可达**（§5.1 / AC-13） | 无状态、无盘、无 DB | ~150MB（compose `mem_limit: 150m`） |
| 3 | PostgreSQL | 16.16 | 5432（开发映射宿主机） | 卷 `pgdata` | 按宿主机规划 |
| 4 | Redis | 7.4.12 | 6379（开发映射宿主机） | 无持久化（save 空 + AOF 关） | 按宿主机规划 |
| 5 | RustFS | 1.0.7 | 9000/9001（开发映射宿主机） | 卷 `rustfsdata`；非 root 运行（ADR-0003） | 按宿主机规划 |
| 6 | Nginx | 宿主机安装（docs/setup-env.md §3） | 80/443 对外 | 托管前端静态资源 + `/api/**` 反代 dimlu-core | 按宿主机规划 |

> ADR-0003「单 JAR」的精确含义：后端**控制面**单 JAR，不上注册中心/网关/流程引擎；不排除编译 sidecar。足迹 5→6 的完整权衡见 ADR-0009。

## 2. 网络边界纪律（核对结论，无新路由）

- dimlu-compiler 由 Java 在容器网络内直调 `http://dimlu-compiler:9100`（compose 默认网络按服务名解析），**Nginx 不需要也禁止新增任何 `/internal/**` 或 9100 相关路由**。
- 依据：P1-SPEC §4.2「内部端点仅容器网络可达，Nginx 不暴露 `/internal/**`」；P3-SPEC §5.1/AC-13 进一步明确 9100 不发布宿主机。ADR-0002 部署形态一节「`/internal/compile` → compiler」的表述已被上述契约收紧，以新契约为准。
- compose 侧事实核对（2026-12-13）：`dimlu-core/docker-compose.yml` 中 dimlu-compiler 服务无 `ports` 映射；postgres/redis/rustfs 的宿主机映射仅服务于「Java 在宿主机直跑」的开发场景，私有化交付时若 Java 一并容器化，这三个映射应同步收紧到回环或移除。

## 3. 首次部署步骤

```bash
# 0) 前置：Docker Desktop + JDK 21 + Maven + Nginx（docs/setup-env.md）

# 1) 配置环境变量
cd dimlu-core
cp .env.example .env        # 填入真实值；P3 新增 DIMLU_P3_COMPILE_MODE / DIMLU_P3_COMPILER_URL（见 §5）

# 2) 构建编译服务镜像（仓库根执行；上下文必须是仓库根，§5.4 import 语义权威代码）
docker build -f dimlu-compiler/Dockerfile -t dimlu-compiler:0.1.0 .
#    镜像内两层 npm 安装（实现侧已确认）：
#    a. 仓库根 package.json + npm ci --omit=dev（契约集传递依赖从根 node_modules 解析）
#    b. dimlu-compiler/ 独立锁文件 npm ci（sucrase 3.35.1 / ajv / jsep 精确 pin，防 §9 已知坑 2）

# 3) 起基础设施栈（postgres/redis/rustfs 必须全部 healthy）
cd dimlu-core
docker compose up -d postgres redis rustfs dimlu-compiler
docker compose ps           # 四个服务 healthy；dimlu-compiler 由 healthcheck 自检

# 4) 初始化数据库（手动，幂等可重复执行）
psql -h 127.0.0.1 -U dimlu -d dimlu -f db/schema.sql

# 5) 构建并启动后端（env 必填清单见 dimlu-core/README.md §3 + .env.example）
mvn package
java -jar target/dimlu-core.jar   # 或 mvn spring-boot:run
#    mode=node 时观察启动日志 COMPILER_PROBE：探测 /internal/compile/health，
#    连接 1s / 读取 3s，重试 3 次，失败进程退出（AC-03）

# 6) Nginx：托管前端静态资源 + /api/** → 127.0.0.1:8080；禁止反代 /internal/**
```

## 4. 健康检查

| 端点 | 归属 | 期望 |
|---|---|---|
| `GET /internal/health` | dimlu-core | 200 `{status, tenantContext, rustfsProbe}` |
| `GET /internal/storage/capabilities` | dimlu-core | 200 `{"HeadBucket":true,...}` |
| `GET /internal/compile/health` | dimlu-compiler | 200 `{"status":"ok","compilerVersion":"node-0.1.0"}`（§5.3） |
| `docker compose ps` | 编排 | 四服务 healthy（dimlu-compiler 的 healthcheck 用 node fetch 探测上述端点，不真编译，§9 已知坑 6） |

以上均为内部端点，仅容器/本机网络可达，不对外。

## 5. 编译模式（P3 配置契约，§8）

| 变量 | 必填 | 语义 |
|---|---|---|
| `DIMLU_P3_COMPILE_MODE` | 否，默认 `structural` | `structural` = 现行为逐字节不变；`node` = 深度校验生效；非法取值启动失败 |
| `DIMLU_P3_COMPILER_URL` | mode=node 时必填 | 如 `http://dimlu-compiler:9100`；缺失/非法启动失败；mode=structural 时不校验 |

Java→node 超时为**固定值**：连接 1s / 读取 3s（P3-SPEC §7.1，AC-12 已锁 compile ≤3s），按 §15.2 写死在 `application.yml`，**无 env 调节口**——设置 `DIMLU_P3_COMPILER_*_TIMEOUT_MS` 类变量不会生效，如需调整走发版。

切换方式：改 env + 重启 Java，无 API/前端/DB 变更。node 挂掉时 fail-closed（见 §6），**没有自动降级回 structural 的路径**。

## 6. 故障排查

| 现象 | 判定 | 处置 |
|---|---|---|
| 冻结/发布返回 503 `COMPILE_GATE_UNAVAILABLE`，编辑、草稿保存、已发布应用读取**正常** | node 编译服务不可用，fail-closed 拒绝写路径（ADR-0009 决定 5，设计行为非故障误报） | `docker compose ps` 看 dimlu-compiler 是否 healthy → `docker compose logs dimlu-compiler` → `docker compose restart dimlu-compiler`；恢复后**用户重按发布**（无自动重试是契约，避免 3s 等待放大成 9s 卡顿，§7.2） |
| Java 启动即退出，日志 `COMPILER_PROBE {"ok":false,...}` | 启动探测 3 次失败：URL 配错 / compiler 未构建 / 未就绪 | 核对 `DIMLU_P3_COMPILER_URL` 与 compose 服务名拼写（`dimlu-compiler`），确认镜像已构建（§3 步骤 2） |
| 发布/冻结超 2MB 文档 | **定案（F4 方案 A，P3-SPEC §9 坑 7 已登记为已接受差距）**：structural 模式无上限拦截，冻结/发布 201 通过（Java 侧无 2MB 检查）；node 模式 compiler 413 → Java fail-closed → 503 `COMPILE_GATE_UNAVAILABLE`（core 日志 `reason=http status 413`）——**属已定案已知差距，非故障误报** | 拆分页面/资源；切 node 模式前预清理 >2MB 文档；node 模式超限按 503 排查（看 core 日志 reason 区分 413 与真宕机） |
| 冻结/发布 422 `VALIDATION_FAILED` + issues | 深度门禁正常拦截（悬空引用/编译不过/类型不匹配，issue code 与前端编辑器一致） | 按返回的 `path/code/message` 修文档；这是门禁在工作，不是故障 |
| dimlu-compiler 反复重启 | healthcheck 连续失败或容器超 150MB 被 OOM kill | `docker compose logs`；`docker stats dimlu-compiler` 看内存；异常内存增长报架构侧回归 |

**可用性边界（ADR-0009）**：node 无状态无盘，故障只影响「冻结/发布」低频写路径；编辑、读取、已发布应用渲染完全不受影响，重启即恢复，无需数据修复。

## 7. 回滚

- 编译服务：镜像 tag 回退（`dimlu-compiler:0.1.0` → 上一版本 tag）+ `docker compose up -d dimlu-compiler`；无数据卷，无清理负担。
- 模式回退：`DIMLU_P3_COMPILE_MODE=structural` 重启 Java。node 模式产生的 `deep-pass` revision 在 structural 模式下**仍可发布**（`deep-pass` 严格强于 `structural-pass`，P3-SPEC §9.5），切回不产生孤儿数据。
- Java 侧：替换 JAR 回上一版本，env 不变。

## 8. 备份与数据

- 需要备份的只有两处持久化：PG 卷 `pgdata`、RustFS 卷 `rustfsdata`。dimlu-compiler 无状态无卷，Redis 无持久化——挂了重启即可，不进备份范围。
- PG 备份/恢复脚本：`dimlu-core/scripts/restore/restore.sh backup|restore`（PG 基础备份 + WAL 位置记录）。孤儿 bundle 清理：`scripts/restore/gc-orphan-bundles.sh --apply`（默认 dry-run）。
- **定时备份调度（2026-12-14 加固落地）**：`dimlu-core/scripts/backup/scheduled-backup.sh` 每 5 分钟自动一轮（PG 全量快照 + RustFS 卷快照 + 校验 + 保留策略 + 日志），实现与调度注册见 §12.1。
- 备份未演练过不算备份：恢复脚本每季度至少真实演练一次。

## 9. 内存预算与启动顺序

- 内存：足迹 5→6 组件净增约 150MB（dimlu-compiler），compose 已用 `mem_limit: 150m` 硬限。
- 启动顺序：compose `depends_on` 不跨 Java（Java 在宿主机跑，见 §10）；mode=node 时 Java 启动自带探测重试（3 次失败退出），不依赖 compose 编排顺序。

## 10. 本机 Docker 全栈部署实录（2026-12-13，卜宕机）

> 6 组件全部容器化首次落地；dimlu-core 容器化后 §10（原未尽事项 1）闭环。本节是实测记录，私有化交付可直接复用，差异清单见 §10.6。

### 10.1 部署拓扑

```
宿主机 :80 → [nginx:1.28.0] ── /            → 前端静态（宿主机 dist/ 只读挂载）
                            └─ /api/       → [dimlu-core:local]（Java 21 JRE，非 root，mem_limit 1g）
                                             ├─ postgres:16.16（卷 pgdata，回环 5432）
                                             ├─ redis:7.4.12（--requirepass，无持久化，回环 6379）
                                             └─ rustfs:1.0.7（卷 rustfsdata，回环 9000/9001）
[d dimlu-compiler:0.1.0]（node:22.23.4-slim，9100 仅容器网络，mem_limit 150m）
```

- 前端 baseUrl：client.ts 默认 `/api/v1`（相对路径），Nginx `location /api/` 原样反代即匹配，无需改前端。
- 前端路由为自研 history 路由（`/{appId}/workbench`、`/apps`、`/login`），Nginx `try_files ... /index.html` SPA 回退。
- `/assets/` 指纹资源长缓存；`index.html` no-cache（发版即生效）。
- `client_max_body_size 8m`：nginx 放行至 8m 使 >1m 草稿 PUT 到达后端（大草稿保存**不受 2MB 限制，但 >8m 仍被 nginx 兜底拦截且同样无信封**，仅 node 模式冻结/发布受影响）；后端 2MB 结构化 413 属已定案已知差距（P3-SPEC §9 坑 7），暂由文档预警兜底。Nginx 默认 1m 会抢先返回无 envelope 的 HTML 413，破坏前端错误处理——必须显式放大。
- 镜像 tag 全部锚定：nginx:1.28.0 / maven:3.9-eclipse-temurin-21 / eclipse-temurin:21-jre / node:22.23.4-slim / postgres:16.16 / redis:7.4.12 / rustfs:1.0.7。
- dimlu-core/Dockerfile 为 multi-stage：maven 构建（依赖走 BuildKit `~/.m2` cache mount，首次构建约 40min，二次构建走缓存）→ 21-jre 运行（非 root，UID 10001）。
- nginx healthcheck 用 `curl /nginx-health`（nginx:1.28.0 debian 版自带 curl）。
- dimlu-core healthcheck 用 `bash /dev/tcp` 发 `GET /actuator/health` 并只认 `HTTP/1.1 200`（JRE 镜像无 curl）；Actuator 暴露 `health,info`、`show-details: never`，含 db/redis HealthIndicator，依赖未就绪时返回 503 不 healthy，nginx 不提前切流（D-04 升级，取代原纯 TCP 建连）。

### 10.2 部署步骤（本机实测顺序）

```bash
# 0) 前置：Docker Desktop；前端构建需宿主机 Node
cd dimlu-core
cp .env.example .env          # 填入一次性凭据（openssl rand -hex 32 生成，见 .env 注释）

# 1) 前端构建（仓库根）
npm run build                 # 产出 dist/（含 index.html + canvas-runtime.html 两个入口）

# 2) 镜像构建
docker build -f dimlu-compiler/Dockerfile -t dimlu-compiler:0.1.0 .   # 仓库根执行
cd dimlu-core && docker build -t dimlu-core:local .

# 3) 存量卷适配（全新卷跳过本步）
#    3a) PG 密码轮换：临时起一个 postgres 容器挂同一卷，用本地 trust 通道
#        ALTER USER dimlu WITH PASSWORD '<.env 中的强密码>'，再停掉临时容器
#    3b) Schema Expand 迁移（先 pg_dump 备份，再按 db/schema.sql 内登记的 DDL）：
#        ALTER TABLE app ADD COLUMN IF NOT EXISTS version bigint NOT NULL DEFAULT 1;  -- + ck_app_version 判重后加
#        release.key_id 四步（ADD COLUMN / UPDATE legacy-v1 / SET NOT NULL / idx_release_key）
#    3c) 起栈后补建 P2 表：docker compose exec -T postgres psql -U dimlu -d dimlu < db/schema.sql

# 4) 起全栈（全部 healthy 才算完成）
docker compose up -d
docker compose ps             # 6 服务全部 healthy

# 5) 冒烟（经 Nginx :80，与真实用户路径一致）
#    前端 / 与 /canvas-runtime.html 200；SPA /login 回退 200；/internal/** 经 Nginx 必须 404
#    全链：POST apps → PUT draft(If-Match v1) → POST revisions → POST releases(Idempotency-Key)
#          → POST pointer → GET releases/1/bundle，全 200/201；同幂等键重放返回同一 releaseId
#    node 模式：改 DIMLU_P3_COMPILE_MODE=node + up -d dimlu-core，新冻结 gateResult 应为 deep-pass
#    降级演练：stop dimlu-compiler → 新草稿版本冻结 503 COMPILE_GATE_UNAVAILABLE（草稿保存仍 200）
#              → start dimlu-compiler → 重按冻结 201（无自动重试，用户重按，§6 契约）
#    演练完切回 structural（稳态默认），两者行为均为实测通过
```

### 10.3 凭据清单（.env，gitignore 已覆盖，不进日志）

| 变量 | 要求 |
|---|---|
| DIMLU_PG_PASSWORD | openssl rand -hex 24；存量卷先 trust 通道 ALTER 后生效 |
| DIMLU_REDIS_PASSWORD | compose 侧 `--requirepass` + healthcheck AUTH；应用侧 URL 写 `redis://:<pw>@redis:6379` |
| DIMLU_RUSTFS_ACCESS_KEY/SECRET_KEY | 新凭据对存量卷实测生效（RustFS 根凭据启动时轮换，无需重建卷）；bucket 复用 `dimlu` |
| DIMLU_P1_SIGNING_ACTIVE_KID/SECRET | kid=`local-k1`（格式 ^[a-z0-9][a-z0-9_-]{0,31}$）；secret ≥32B CSPRNG |
| DIMLU_P2_JWT_SECRET | ≥32B CSPRNG（jwt 模式必填，P5 env 退役后唯一模式） |
| DIMLU_P3_COMPILE_MODE / COMPILER_URL | structural（默认）/ `http://dimlu-compiler:9100`（structural 模式允许配置不启用） |

### 10.4 实测踩坑（每条都已复现并验证处置）

| # | 坑 | 现象 | 处置 / 纪律 |
|---|---|---|---|
| 1 | 存量 pgdata 卷是旧 P1 schema，schema.sql 全 `IF NOT EXISTS` 不补列 | dimlu-core 启动即退出：SigningKeyCoverageProbe 查 `release.key_id` 报 BadSqlGrammar（E07 启动即炸按设计工作） | 按 schema.sql 内登记的 Expand DDL 手工补列（先备份）；全新库无此步 |
| 2 | 备份/迁移容器与运行中 postgres 共用同一卷 | 双 postmaster 争 `postmaster.pid` → 主库 immediate shutdown；主库共享缓冲看不到另一实例提交的 DDL | **纪律：对卷做备份/迁移必须停栈或用 `docker compose exec`，严禁旁挂第二个 postmaster** |
| 3 | compose healthcheck 里的 shell 变量被 compose 插值吃掉 | `redis-cli -a "$REDIS_PASSWORD"` 中 `$REDIS_PASSWORD` 被 compose 插值成空串 → 健康检查假阴 | 写成 `$$REDIS_PASSWORD` 交给容器内 shell |
| 4 | core 镜像首次构建极慢 | Maven 依赖全量下载，实测 ~40min | BuildKit cache mount 二次构建走缓存；CI 上用依赖缓存层兜底 |
| 5 | core 重启后首次 bundle 读偶发 `bundle_cache_degrade` WARN | Redis 连接池冷启动瞬时超时 | 按设计降级回源 S3，响应 200；后续读 12~28ms 无降级，不需处置 |
| 6 | 宿主机 8080 被无关进程（Steam）占用 | 与部署无关（core 不发布宿主机端口） | 回环联调需临时映射时先 `netstat -ano` 查占 |
| 7 | 降级冒烟的假阴性 | 重复冻结同一 draftVersion 走幂等路径返回 201，看起来像 fail-open | 必须先推进草稿到新版本（v2）再冻结，才会真触发编译门禁（503） |
| 8 | **QA 验收 F1（2026-12-14 修复）**：部署时 `client_max_body_size 8m` 只写进了注释、指令漏配 | 1~2MB 草稿 PUT 被 nginx 默认 1m 上限抢答无信封 HTML 413，后端从未收到请求 | server 块补指令并重载（nginx -t + nginx -s reload）；复测 1.5MB/2.6MB PUT 均 200 到达后端 |
| 9 | **QA 验收 F2（2026-12-14 修复）**：canvas-runtime.html 无 Cache-Control | 发版后旧入口 HTML 引用已删指纹资源 → 第二入口白屏 | 补 `location = /canvas-runtime.html { add_header Cache-Control "no-cache"; }`，curl -I 复测 no-cache |

### 10.5 冒烟结果（2026-12-14 全部通过）

| 项 | 期望 | 实测 |
|---|---|---|
| `docker compose ps` | 6 服务 healthy | 6/6 healthy |
| Nginx `/`、`/canvas-runtime.html`、SPA `/login` | 200 | 200 |
| `/internal/**` 经 Nginx | 404（不暴露） | 404 |
| `/internal/health`（容器网络） | UP + rustfsProbe:true | 符合 |
| P1 全链（建 app→草稿→冻结→发布→指针→bundle，经 Nginx） | 全 2xx | 全通过；bundle 读 12~28ms |
| 发布签名 kid | local-k1 | release 响应 `keyId: local-k1` |
| 幂等重放（同 Idempotency-Key） | 同一 releaseId | 一致 |
| node 模式冻结 | deep-pass | 通过（COMPILER_PROBE 启动探测亦通过） |
| 停 compiler 后冻结新版本 | 503 COMPILE_GATE_UNAVAILABLE，草稿保存不受影响 | 符合（fail-closed 按契约） |
| 重启 compiler 后重按冻结 | 201 | 通过 |

### 10.6 与私有化交付清单的差异（上线单要改的）

| 项 | 本机部署 | 私有化交付 |
|---|---|---|
| 前端产物 | 宿主机 `npm run build` 产 dist/ 只读挂载进 nginx（本机即源码树，构建分钟级，免镜像内重复 monaco 工具链） | 改多阶段构建进 nginx 镜像，或 CI 产物复制进镜像——部署物不得依赖交付机上的源码树 |
| pg/redis/rustfs 宿主机映射 | 保留 127.0.0.1 回环（本机联调/备份脚本用） | 移除（§2 收紧结论），仅容器网络可达 |
| restart 策略 | **已闭环（2026-12-14，§12.3）**：六服务统一 `restart: unless-stopped`，`docker inspect` 全部验证 `unless-stopped` | 同本机配置 |
| 数据卷 | 沿用开发期卷，已做 Expand 迁移 + P2 表补建；迁移前备份 `outputs/deploy-backup/pg-pre-migration-20261213.sql` | 交付时全新卷，schema.sql 一次建齐，无迁移步骤 |
| 凭据 | 本机 `.env` 一次性生成 | 按同清单现场生成，写交付单交接 |
| 备份演练 | **定时备份已落地（2026-12-14，§12.1）**；restore.sh 恢复路径 QA 已演练走通 | 交付前必须真实演练一次（§8 纪律）；定时调度注册命令见 §12.1 |

## 11. 未尽事项（交付前要闭环）

1. ~~**dimlu-core 尚未进 compose**~~：已闭环（2026-12-14，见 §10）。compose 现为完整 6 服务：`docker compose up -d --build` 一键起全栈，core 镜像由 `dimlu-core/Dockerfile` multi-stage 构建。
2. ~~**重启策略**~~：已闭环（2026-12-14，§12.3）：compose 六服务统一 `restart: unless-stopped` 并经 `docker inspect RestartPolicy` 逐一验证。
3. **RustFS 数据卷目录权限**：容器以非 root（UID 10001）运行，宿主机挂载目录需 chown 10001（ADR-0003 要求，私有化交付文档最终版须保留此条）。
4. `dimlu-compiler/Dockerfile` 由前端并行交付（已对齐：路径、`node:22.23.4-slim`、0.0.0.0:9100、health 端点、两层 npm 安装）；其 FROM tag 或启动命令变更会知会运维同步本文。
5. 真实起栈验证不在本批：由 QA 验收轮执行（含 §6 降级三连：停 compiler → 冻结 503 → 发布 503 → 草稿保存仍 200 → 重启恢复）。

## 12. 部署加固（2026-12-14，卜宕机）

> 部署验收登记缺口 R-1（定时备份缺失）与 restart 策略未设的闭环实录，附 JWT 模式切换（env → jwt）运维操作记录。三项均为在线执行，栈未停机。

### 12.1 定时备份调度（R-1 / AC-25 RPO≤5min 落地）

**产物**：`dimlu-core/scripts/backup/scheduled-backup.sh`（单轮独立可重入）+ `backup-task.cmd`（Windows 任务计划入口包装）。

**单轮语义**（脚本自带注释为权威）：

1. PG 全量快照：`docker compose exec -T postgres pg_dump -Fc`（坑 2 纪律：不旁挂第二个 postmaster）+ WAL LSN 记录；
2. PG dump 校验：`PGDMP` magic + 回灌容器 `pg_restore --list` 结构完整性（坏包不过闸）；
3. RustFS 卷快照：一次性容器 ro 挂载流式 tar（bundle 写后不可变，撕裂窗口毫秒级，已接受）+ 对象清单 inventory；
4. 保留策略：默认 PG 48 份（5min 间隔 ≈ 4h 窗口）/ RustFS 14 份，`DIMLU_BACKUP_KEEP_PG`/`KEEP_RUSTFS` 可调；
5. 日志：`outputs/backup-log/backup-YYYYMM.log`，成功行 `SUCCESS`、失败行 `FAILURE`（可 grep 醒目）；成功触 `.last-success`（新鲜度监控锚点：mtime 即最近成功备份时间）。

**调度选型：Windows 任务计划（schtasks），理由**：

- 6 组件足迹由 ADR-0009 契约锁定，cron sidecar 容器 = 改足迹，需回 ADR，不做；
- 本机部署宿主机即 Windows，schtasks 原生零新依赖；备份仅在宿主机开机 + Docker Desktop 运行时执行（本机语义下如实接受此边界）；
- 注册命令（**本机尚未注册**：会话沙箱安全策略拦截 schtasks.exe，注册动作用户侧执行或解禁后由运维补注册）：

```powershell
schtasks /Create /TN "Dimlu Scheduled Backup" /SC MINUTE /MO 5 `
  /TR '"D:\Projects\dimlu-ai\dimlu-core\scripts\backup\backup-task.cmd"' /F
schtasks /Query /TN "Dimlu Scheduled Backup" /V /FO LIST    # 验证注册
schtasks /Run /TN "Dimlu Scheduled Backup"                  # 手动触发一轮走调度链路
```

**RPO 实测（如实值）**：单轮全链（dump+校验+rustfs tar+inventory+清理）实测 3~5s（dump 38~40KB、rustfs 8KB、21 对象），远小于 5min 调度间隔 → **可达 RPO = 5min**（调度在跑的前提下；数据库量级增长后复测，dump 耗时必须 ≪ 300s，脚本防重入锁保证超时场景自动跳过并记 WARN，不会双跑）。真实增量方案（WAL 归档）评估结论：需改造恢复链，QA 已验证的 restore.sh 恢复路径作废，MVP 量级下收益不成比例——选高频全量快照，不虚报 WAL 级 RPO。

**验证记录（2026-12-14）**：手动三轮全绿（含 `FAILURE→修复→SUCCESS` 的完整失败路径观察）；保留策略以 `KEEP=2` 实测裁剪到位；inventory 与真实 bundle 数一致（冒烟发布后 20→21 对象）。QA 复验 RPO 时可直接读 `outputs/backup-log/` 时间线。

**坑（本轮新登记）**：Git Bash 的 MSYS 会改写 `docker run -v` 的 `/src` 挂载参数为本地 Windows 路径 → 脚本内以 `MSYS_NO_PATHCONV=1` 前缀修复；部分 Windows 环境继承超大 env 时 xargs exec 失败 → 脚本改用 `while read` 循环。备份产物/日志已加入 `.gitignore`（`outputs/backup/`、`outputs/backup-log/`），凭据与数据零泄漏。

**失败通知与新鲜度告警（D-04）**：宿主机调度环境设 `DIMLU_BACKUP_ALERT_WEBHOOK` 后，任一 FAILURE 分支统一走 `notify_failure` POST JSON 到运维通道（未配置仅写日志；通知失败记 WARN 且不掩盖原失败退出码）。新鲜度巡检 `python3 dimlu-core/scripts/backup/check-backup-freshness.py --max-age 600`（0 新鲜 / 1 断档，默认 600s = 2×RPO）。SLI/SLO、告警通道与值班动作见 `docs/runbooks/observability-bronze.md`。

### 12.2 JWT 模式落地实录（P2-SPEC §10.2 操作清单执行；P5 env 退役后为唯一模式）

| 步骤 | 动作 | 结果 |
|---|---|---|
| 1 | 种子用户 `dimlu-admin`：bcrypt cost 12（python bcrypt 5.1.0），**id/tenant_id 显式取存量 `DIMLU_P1_USER_ID`/`TENANT_ID` UUID**（§3.5 坑 4），SQL 经 stdin 注入、明文密码零落盘 | `users` 表 1 行 active，`$2b$12$` 60 字符 |
| 2 | `.env`：`DIMLU_AUTH_MODE=jwt`；`DIMLU_P1_TENANT_ID`/`USER_ID` 注释禁用（回滚值已留注释）；compose 侧两变量改 `${VAR:-}` 可选传递（与实现注记 A.2 对齐，必填性由 AuthModeGuard fail-fast 承担，AC-JWT-18 双权威防护仍在） | — |
| 3 | compose 全服务补 `restart: unless-stopped`（同批，见 §12.3）后 `docker compose up -d` | core jwt 模式启动成功：§7.5 启动探针（users active 行解析租户 + key 覆盖检查）通过，未触发 fail-fast |
| 4 | 登录冒烟（经 Nginx :80 真实用户路径） | 200 `{accessToken, expiresIn:900, user{id,tenantId,username}}`；`Set-Cookie: dimlu_refresh` 属性逐项核对（HttpOnly/Secure/SameSite=Strict/Path=/api/v1/auth/Max-Age=604800）与 §4.2 契约一致 |
| 5 | Bearer 全链：POST apps → PUT draft(If-Match v1) → POST revisions → POST releases(Idempotency-Key，`keyId: local-k1`) → POST pointer → GET releases/1/bundle | 全 2xx |
| 6 | 旧 env 行为消失确认 | 无 token GET /apps → 401 `UNAUTHENTICATED/missing_token` + `WWW-Authenticate: Bearer`；伪造 X-Tenant-Id/X-User-Id 头注入 → 同样 401（env 注入通道已不存在） |

**登录凭据交接**：username=`dimlu-admin`；初始密码经主理人私信通道交付（明文密码不入 git、不入日志、不入文档；重置走运维流程 = 重新生成 hash 后 UPDATE users）。

**P5 env 退役（不再有认证模式回滚）**：`auth.mode` 仅接受 jwt，`DIMLU_P1_TENANT_ID`/`USER_ID` 注入项已删除（见 P5-SPEC-ENV-RETIREMENT）。上表步骤 2 的「env 回滚值留注释 / 可选透传」为 P2 历史实况，现已失效——`.env` 不得再定义 tenant/user 两行，`DIMLU_AUTH_MODE` 仅 jwt（env 启动失败）。部署回滚只能回退镜像版本，不存在「切回 env」路径。

### 12.3 六服务 restart 策略（原 §10 未尽事项 2 闭环）

- compose 六服务（postgres/redis/rustfs/dimlu-compiler/dimlu-core/nginx）统一 `restart: unless-stopped`；
- 生效验证：`docker compose up -d` 重建后逐一 `docker inspect -f '{{.HostConfig.RestartPolicy.Name}}'`，6/6 = `unless-stopped`（2026-12-14 实测）；
- 语义边界：容器崩溃/Docker Desktop 重启自动拉起；显式 `docker stop` 不自动重启（运维停栈语义保留）。真机级验证（重启 Docker Desktop）属 QA 验收轮动作。

---

## 13. C2 数据面部署透传与模式切换（P4，2026-12-14，卜宕机）

> 背景：C2 代码随 `99fa4a1` 已交付，运行库 `data_rows`/`data_connections` 已落成零行；但旧运行镜像构建于 C2 落地前，且 compose / `.env.example` 未透传 C2 变量——按交付文档起栈只能跑 demo 页面。本节登记透传契约、镜像更新、模式切换与回滚，闭环 QA 报告 Advisory-1。

### 13.1 配置项与默认值

| 变量 | 登记位置 | 默认值 | 语义 | 失败语义 |
|---|---|---|---|---|
| `DIMLU_C2_DATA_MODE` | `dimlu-core/docker-compose.yml` 的 `dimlu-core.environment` + `.env.example` | `demo` | `demo`：既有页面 / transport 逐字节不变；`platform`：启用服务端查询 adapter（#27） | 非法值启动即失败，`DataModeGuard` 日志指名字段 |
| `DIMLU_C2_HTTP_ALLOWLIST` | 同上 | 空字符串 | 外部 HTTP 查询目标 host 白名单，逗号分隔、只写 host（不含 scheme/端口）；空 = 全拒 | 非白名单 host 在 #27 返回 422 `DATA_QUERY_INVALID` / `query.ssrf` |

- `application.yml` 取值为 `${DIMLU_C2_DATA_MODE:demo}` / `${DIMLU_C2_HTTP_ALLOWLIST:}`，与 compose 默认值一致：`.env` 不写这两项时行为与 C2 交付前完全相同（零行为变化）。
- 稳态默认保持 `demo`，与 `P4-SPEC-DATA.md` §14 第 4 项主理人签定（Expand→Migrate→Contract）一致；不因本批部署改成 platform。
- 数据 API 只走 `auth.mode=jwt` 用户态：`env` 模式或 `X-Api-Key` 调用返回 404（P4 §4.1 / §12）。当前栈已是 jwt 模式（§12.2）。
- platform 模式可用前提：①当前 active release 内含 `extensions["dimlu:dataModels"]` / `["dimlu:connections"]` 声明；②外部 HTTP 连接须显式配置上表 allowlist；③外部连接凭据 env 名满足 `^DIMLU_C2_[A-Z0-9_]+$`，值须注入容器环境（缺失时在**查询时**报错，不在启动时校验）；凭据值永不进 schema / bundle / 日志。

### 13.2 数据库变更性质

两表均为纯新增 Expand：`data_rows`、`data_connections` 无既有表 DDL 变更，已落成零行。旧代码不读这两表，因此镜像/模式回滚都无需删表；仅本地或测试环境需要时可执行 `DROP TABLE`（属单向门，先备份）。

### 13.3 镜像更新（把含 C2 的代码打进运行镜像）

```bash
cd dimlu-core
docker compose up -d --build dimlu-core     # 只重建 core，其余 5 服务不动
docker compose ps                            # 6/6 healthy
docker inspect -f '{{.HostConfig.RestartPolicy.Name}}' dimlu-core   # unless-stopped（保留）
docker inspect -f '{{range .Config.Env}}{{println .}}{{end}}' dimlu-core | grep '^DIMLU_C2_'
# 期望：DIMLU_C2_DATA_MODE=demo / DIMLU_C2_HTTP_ALLOWLIST=（空）
```

`up -d --build` 发出后必须等 healthcheck 真正 `healthy` 再宣布完成；nginx 的 `depends_on` 以 core healthy 为条件，重建期间对外有秒级不可用窗口，操作选低峰。

### 13.4 模式切换与回滚

```bash
# demo → platform（低峰窗口）
cd dimlu-core
# 编辑 .env：DIMLU_C2_DATA_MODE=platform（HTTP 需要时同时填 DIMLU_C2_HTTP_ALLOWLIST=host1,host2）
docker compose up -d dimlu-core              # env 变化触发容器重建
until [ "$(docker inspect -f '{{.State.Health.Status}}' dimlu-core)" = "healthy" ]; do sleep 2; done
docker compose ps                            # 6/6 healthy 才算切换完成
```

- 回滚：`.env` 改回 `DIMLU_C2_DATA_MODE=demo`（allowlist 清空）→ 同一条 `up -d` + 等待 healthy 循环。platform 模式产生的数据行 / 连接行是普通业务数据，切回 demo 后留存无害（demo 不读它们），无需删表。
- 镜像回滚：把 `dimlu-core/Dockerfile` 与源码回退到上一版后重新 `up -d --build dimlu-core`；两表纯新增，旧 JAR 可直接启动。
- 不自动降级：非法 mode 启动失败、外部依赖不可达按契约报错，不做静默回落（运维侧需按 §13.7 定位，不靠重启掩盖配置错误）。

### 13.5 上线冒烟（经 :80 真实入口）

脚本：`outputs/deploy-c2-smoke/deploy_c2_smoke.py`（证据留在 `outputs/deploy-c2-smoke/`，不进源码与门禁），两阶段执行：

```bash
python3 outputs/deploy-c2-smoke/deploy_c2_smoke.py demo       # 基线：前端入口 200、/internal/** 404、未授权 401、既有 API + 数据 API 快照
# 按 §13.4 切 platform
python3 outputs/deploy-c2-smoke/deploy_c2_smoke.py platform   # #22–27、越权 404、注入 422、bundle 边界、与 demo 快照逐字节比对、清理
# 按 §13.4 切回 demo 并复查
```

- 认证：脚本用 `.env` 中 `DIMLU_P2_JWT_SECRET` 自签一次性租户 JWT，密钥只驻进程内存，结果 JSON 不含凭据。
- 数据卫生：只用 `deploy-c2-<随机>` 一次性 app / 行；platform 阶段结束按 app_id 删除两表行、指针、release、revision、draft、app 与该租户 idempotency_key，并复查 `data_rows=0 / data_connections=0 / 冒烟 app=0`。存量发布历史与审计表不动。

### 13.6 本次部署验证记录

| 项 | 实测结果 | 证据 |
|---|---|---|
| 基线 | `origin/main=99fa4a1`；栈 6/6 healthy；升级前 core 镜像构建于 `2026-12-14T13:48Z`，不含 C2 | `docker compose ps`（升级前） |
| env 透传 | `docker compose config` 渲染 `DIMLU_C2_DATA_MODE=demo` / `DIMLU_C2_HTTP_ALLOWLIST=""`；容器内两变量命中 | `gate-p0.log` 之外的 `outputs/deploy-c2-smoke/` 目录：`platform-restart.log` / `demo-restore-restart.log` |
| 镜像更新 | `docker compose up -d --build dimlu-core` exit 0，新镜像 `sha256:3ec1d9c9…`；6/6 healthy；6/6 `unless-stopped` | 本次执行输出（见 §13.3 命令） |
| demo 冒烟（:80） | **8/8 PASS**：前端 `/`、`/canvas-runtime.html`、`/login`、`/nginx-health` 均 200；`/internal/**` 404；未授权 API 401；建 app→草稿→冻结→发布→指针全 2xx；7 个 GET 端点快照记录 | `outputs/deploy-c2-smoke/results-demo.json`、`state.json` |
| platform 冒烟（:80） | **36/36 PASS**：#22–26 全语义（建行 / filter / CAS 409 / ETag / 软删 / 重复删 404）；#27 model 查询 200 + `source=model`，4 种 SQL 注入模板均 422 `query.template`，非白名单 HTTP host 422 `query.ssrf`；越权 404 ×3；bundle 含两声明且无业务行 marker；与 demo 快照 7/7 逐字节一致（剥 requestId） | `outputs/deploy-c2-smoke/results-platform.json` |
| 冒烟数据清理 | `data_rows=0`、`data_connections=0`、冒烟 app=0、该租户 idempotency_key 已删；存量发布/审计历史未动 | 末次 psql 复查输出 `0|0|0` |
| 恢复稳态 | `.env` 回 `demo` 并重启，等 healthy 后才宣布完成；容器内 `DIMLU_C2_DATA_MODE=demo`、6/6 healthy；入口复验 200/404/401 | `outputs/deploy-c2-smoke/demo-restore-restart.log` |
| 冒烟脚本两处自纠（非产品缺陷） | 首轮 bundle 路径误用 UUID（端点要求 release 序号）、bundle envelope 路径误写 `data.ir`（实为 `data.bundle.ir`）、`app` 表清理列误写 `app_id`（实为 `id`）；均为 QA 证据与端点实查后修正，修正后重跑全绿；产品行为未变 | `results-demo.json` / `results-platform.json` 原始结果已保留最终版，修正理由记录于此 |

**生产就绪记分卡（本批部署后复评，沿用 QA 验收 §8 基线）**

| 维度 | 档位 | 依据 / 离下一档差什么 |
|---|---|---|
| 测试 + 回归 | Silver | QA 192 单测 + 2528 vitest + 本批 8/8、36/36 冒烟，回归率 0 |
| 契约 | Silver | 两项 P1 已修并复检；本批 demo/platform 7/7 逐字节一致 |
| 安全 | **Bronze** | npm audit registry 不可用、node 模式深度 issue code 未实测（QA 未检查项） |
| 无障碍 | 不适用 | 本批无 UI 改动 |
| 性能 | Silver | 1000 行上限 + 分层超时，QA 实测 |
| 可观测 | **Bronze** | 有结构化日志/requestId，缺 SLI/SLO 与告警证据 |
| 发布安全 | Silver | 本批闭环 compose 透传缺口；demo↔platform 切换 + 等待 healthy + 回滚路径实测通过；未达 Gold（无自动回滚触发/特性开关） |
| **总档** | **Bronze** | 取最低档；安全、可观测仍 Bronze，**未达商业级 Silver 门槛** |

补救计划（不在本批范围，需主理人/用户定优先级与期限）：可观测补 SLI/SLO 与最小告警集（5xx 率、P95、健康检查失败、备份失败）；安全换可用 registry 补 npm audit、在容器网络实测 node 模式深度校验。本批只做配置透传与镜像更新，不把 Bronze 说成商业级就绪。

**门禁如实登记**：全仓工程门禁裸跑会被 `.workbuddy/` 生成物与 `outputs/` 历史产物拖住（rglob 6 万+ 文件）；按源码范围（排除生成物）跑 `--min-sev P0` 扫描 597 文件，命中 47 处（E29 36 + E30 10 + E33 1），全部位于 HEAD `99fa4a1` 原有 `src/` / `dimlu-core/` 文件，本批只改 `docker-compose.yml`、`.env.example`、`docs/deployment.md`（均不在门禁扫描扩展名内），**未引入新 P0**；QA 在同 HEAD 的项目门禁配置下记录 P0 0。原始输出：`outputs/deploy-c2-smoke/gate-p0-source.log`。

### 13.7 C2 故障排查

| 现象 | 判定 | 处置 |
|---|---|---|
| 启动即退出，日志含 `DIMLU_C2_DATA_MODE` | DataModeGuard 拒绝非法取值（E18 按设计工作） | 把 `.env` 改为 `demo` 或 `platform` 后重启，不要删守卫或用默认值掩盖 |
| #27 返回 422 `query.ssrf` | 目标 host 不在 allowlist（空 = 全拒，SSRF 防护生效） | 在 `.env` 显式列 host → 重启 core；不要为图方便放开通配 |
| #27 返回 503 / 422 `connection.missing` | 连接声明的 `credential_env` 指向的变量未注入容器 | 按变量名补 env 并重启；值不写进 schema/bundle/日志 |
| 数据 API 全部 404 | 调用方用 `X-Api-Key`（数据面不进 C7 开放面） | 用 jwt 用户态 Bearer；env 模式已退役（P5），不存在模式切换 |
| 切模式后前端正常但数据 API 行为不符 | active release 未含数据声明 / 用了草稿态模型 | 按 P4 §6 发布含声明的新 release 并移动 pointer；草稿态不接收写入 |

## 14. CSP 纵深防御（F-07，2026-12-24）

`dimlu-core/nginx/default.conf` 统一注入 `Content-Security-Policy`（通过 `set $dimlu_csp` + server 与所有带 `Cache-Control` 的 location 显式 `add_header ... always`，规避 nginx `add_header` 不继承的坑）：

- `default-src 'self'`、`script-src 'self'`、`object-src 'none'`、`base-uri 'self'`、`form-action 'self'`
- `frame-ancestors 'none'`（防点击劫持）、`frame-src 'self'`（仅允许同源 `canvas-runtime.html` iframe）
- `worker-src 'self' blob:`（Monaco workers）、`img-src 'self' data: blob:`、`font-src 'self' data:`、`connect-src 'self'`
- `style-src 'self' 'unsafe-inline'`（首屏静态 shell 内联样式与运行时样式注入）

**实测**：`nginx -t`（`nginx:1.28.0`，compose 同版本）通过；临时容器对 `/`、`/index.html`、`/canvas-runtime.html`、`/nginx-health`、`/assets/main-*.js` 五个路径均返回完整 CSP 头。门禁 `tests/csp-policy.test.ts` 4/4。

**D-04 安全头与 TLS 口径**：server 与所有带 `add_header` 的 location 同时挂 `Strict-Transport-Security $dimlu_hsts always`、`X-Content-Type-Options: nosniff`、`Referrer-Policy: strict-origin-when-cross-origin`。`$dimlu_hsts` 由两段 `map` 依据 `$https` / `X-Forwarded-Proto: https` 条件生成：本地 HTTP 部署为空值（nginx 跳过该头，不误导浏览器记 HSTS），经 HTTPS 或反代 TLS 终止时下发 `max-age=31536000; includeSubDomains`。**本栈 nginx 仅监听 80，生产 TLS 终止须由前置 LB/反代承担并正确透传 `X-Forwarded-Proto`**；实测 HTTP 无 HSTS、带 `X-Forwarded-Proto: https` 有 HSTS，`/index.html` 与 `/nginx-health` 均符合。

**分期二（未启用，已真实 Chrome 实测否决直接启用）**：2026-12-28 用 Chrome（headless + puppeteer-core）对真实构建产物下发 `require-trusted-types-for 'script'; trusted-types dimlu-inert-html`，实测 `/` 首屏直接报 `This document requires 'TrustedScript' assignment` 与 `EvalError: Evaluating a string as JavaScript violates ...`，页面显示「应用启动失败」——根因是 **Ajv 通过 `new Function` 动态编译 JSON Schema**（`Error compiling schema, function code: const schema2 = ...`），并非 `src/materials/rich-text-view.tsx:162` 的 inert `template.innerHTML`（后者可包装命名 policy 解决）。要启用 TT 二期须先替换 Ajv codegen 为解释型校验器或重构全部动态 schema 编译链，并再验 Monaco/PlateJS 与 Worker；该代价超出当前增量，故**明确维持一期 CSP，不把「未启用」写成已闭合**。实测日志见 `outputs/global-review/TT-CHROME-EVIDENCE-20261228.md`。

## 15. CI 门禁矩阵（消假绿收尾，2026-12-28）

`push`/`PR` 到 `main` 时 GitHub Actions 跑两条工作流，任一失败即阻断合入：

| 工作流 | 检查项 |
|---|---|
| `.github/workflows/ci.yml` | 后端 `mvn -B -ntp -f dimlu-core/pom.xml test`；前端 `npm ci` → `npm run build`（含 tsc 与三层首屏预算）→ `npm run gate:first-load` → `npm test`；工程门禁 P0 38 条 + E 双基线自检 38/38 + G 双基线自检 21/21 + RBAC 单点检查 |
| `.github/workflows/e2e.yml` | 自包含隔离栈（一次性 PG/Redis/RustFS/compiler/core）+ 真库冒烟 **33 checks**（核心发布/数据行 CRUD、C6 CSV 导出与 total 头核对、C4 membership、C7 含写开放 API/404 隐藏/双凭据 400/吊销 401、C5 加密列不回明文、A-2 deadletter→failed 与 at-most-once） |

**本机跑 E2E 的 Windows 坑**：Hyper-V 会随机保留 TCP 端口段（本机实测 `55405–55504`，固定 hook 端口 55441/45678 分别命中 `EACCES` / `TIME_WAIT EADDRINUSE`）。`scripts/e2e/run-e2e.sh` 已改为动态探测空闲 hook 端口、每次运行唯一网络名（`$PREFIX-net-$$`），并支持 `E2E_PREFIX` / `E2E_PORT_HOOK` / `E2E_PORT_BACKEND` 覆盖。`docker build` 在 Docker Desktop 无 HTTPS 代理时会回退本地已有镜像，排障可用 `E2E_SKIP_BUILD=1` 跳过重建。

**边界**：`scripts/gates/gates.py --root .` 是设计门禁双基线自检工具（测试夹具内含 emoji/反例），不作为真实仓库门禁；真实仓库门禁以 `gates_engineering.py --min-sev P0` 与 G 自检为准。P0-2 备份调度注册与 D-05 离线密钥封存为用户本机动作，不在 CI 覆盖范围。
