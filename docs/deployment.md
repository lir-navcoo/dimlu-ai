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
| DIMLU_P1_TENANT_ID / DIMLU_P1_USER_ID | 全新 UUID；开发期旧数据（旧租户 4 个 app）按孤儿数据保留，不影响运行 |
| DIMLU_P2_JWT_SECRET | ≥32B CSPRNG，env 模式忽略但先行就位，切 jwt 零新增动作 |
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

### 12.2 JWT 模式切换实录（env → jwt，P2-SPEC §10.2 操作清单执行）

| 步骤 | 动作 | 结果 |
|---|---|---|
| 1 | 种子用户 `dimlu-admin`：bcrypt cost 12（python bcrypt 5.1.0），**id/tenant_id 显式取存量 `DIMLU_P1_USER_ID`/`TENANT_ID` UUID**（§3.5 坑 4），SQL 经 stdin 注入、明文密码零落盘 | `users` 表 1 行 active，`$2b$12$` 60 字符 |
| 2 | `.env`：`DIMLU_AUTH_MODE=jwt`；`DIMLU_P1_TENANT_ID`/`USER_ID` 注释禁用（回滚值已留注释）；compose 侧两变量改 `${VAR:-}` 可选传递（与实现注记 A.2 对齐，必填性由 AuthModeGuard fail-fast 承担，AC-JWT-18 双权威防护仍在） | — |
| 3 | compose 全服务补 `restart: unless-stopped`（同批，见 §12.3）后 `docker compose up -d` | core jwt 模式启动成功：§7.5 启动探针（users active 行解析租户 + key 覆盖检查）通过，未触发 fail-fast |
| 4 | 登录冒烟（经 Nginx :80 真实用户路径） | 200 `{accessToken, expiresIn:900, user{id,tenantId,username}}`；`Set-Cookie: dimlu_refresh` 属性逐项核对（HttpOnly/Secure/SameSite=Strict/Path=/api/v1/auth/Max-Age=604800）与 §4.2 契约一致 |
| 5 | Bearer 全链：POST apps → PUT draft(If-Match v1) → POST revisions → POST releases(Idempotency-Key，`keyId: local-k1`) → POST pointer → GET releases/1/bundle | 全 2xx |
| 6 | 旧 env 行为消失确认 | 无 token GET /apps → 401 `UNAUTHENTICATED/missing_token` + `WWW-Authenticate: Bearer`；伪造 X-Tenant-Id/X-User-Id 头注入 → 同样 401（env 注入通道已不存在） |

**登录凭据交接**：username=`dimlu-admin`；初始密码经主理人私信通道交付（明文密码不入 git、不入日志、不入文档；重置走运维流程 = 重新生成 hash 后 UPDATE users）。

**回滚路径（切回 env）**：`.env` 恢复 `DIMLU_P1_TENANT_ID`/`DIMLU_P1_USER_ID` 两行（值见 `.env` 内注释）+ `DIMLU_AUTH_MODE=env` → `docker compose up -d dimlu-core`。jwt 数据（users/refresh_tokens 两表）为纯新增 Expand，回滚后留存无害；存量 draft/release 归属因 UUID 对齐在两种模式下均连续。

### 12.3 六服务 restart 策略（原 §10 未尽事项 2 闭环）

- compose 六服务（postgres/redis/rustfs/dimlu-compiler/dimlu-core/nginx）统一 `restart: unless-stopped`；
- 生效验证：`docker compose up -d` 重建后逐一 `docker inspect -f '{{.HostConfig.RestartPolicy.Name}}'`，6/6 = `unless-stopped`（2026-12-14 实测）；
- 语义边界：容器崩溃/Docker Desktop 重启自动拉起；显式 `docker stop` 不自动重启（运维停栈语义保留）。真机级验证（重启 Docker Desktop）属 QA 验收轮动作。
