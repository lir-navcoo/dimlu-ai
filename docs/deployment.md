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
| 发布/冻结 413 | 文档超 2MB 上限（§5.2） | 拆分页面/资源，属正常拒绝，不调大上限 |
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
- 备份未演练过不算备份：恢复脚本每季度至少真实演练一次。

## 9. 内存预算与启动顺序

- 内存：足迹 5→6 组件净增约 150MB（dimlu-compiler），compose 已用 `mem_limit: 150m` 硬限。
- 启动顺序：compose `depends_on` 不跨 Java（Java 在宿主机跑，见 §10）；mode=node 时 Java 启动自带探测重试（3 次失败退出），不依赖 compose 编排顺序。

## 10. 未尽事项（交付前要闭环）

1. **dimlu-core 尚未进 compose**：现状 Java 以宿主机 JAR 运行（无 Dockerfile），故 Java 侧对接 env（`DIMLU_P3_COMPILER_URL` 等）落在 `.env.example` + 本文，而非 compose 服务定义。Java 容器化批次需在 compose 新增 dimlu-core 服务并注入该组 env。
2. **重启策略**：当前 compose 全部服务未设 `restart`（与既有服务一致，本地开发语义）。私有化交付上线单应统一加 `restart: unless-stopped`（六个服务一起加，不只加 compiler）。
3. **RustFS 数据卷目录权限**：容器以非 root（UID 10001）运行，宿主机挂载目录需 chown 10001（ADR-0003 要求，私有化交付文档最终版须保留此条）。
4. `dimlu-compiler/Dockerfile` 由前端并行交付（已对齐：路径、`node:22.23.4-slim`、0.0.0.0:9100、health 端点、两层 npm 安装）；其 FROM tag 或启动命令变更会知会运维同步本文。
5. 真实起栈验证不在本批：由 QA 验收轮执行（含 §6 降级三连：停 compiler → 冻结 503 → 发布 503 → 草稿保存仍 200 → 重启恢复）。
