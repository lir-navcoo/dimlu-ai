# RoleVerdict：#80 本机独立 Workbench 验收栈

## verdict（最新：本机栈已启动并保活）

**本机隔离验收栈 READY / 保活中，供 QA #81 使用。** 用户授权「卡住的问题按最优方案执行」并明确允许直接 Bash/node 执行前端构建（不同于此前被拒的 `[Diagnostics.Process]::Start`）。本轮按 `advisory` 启动单槽隔离栈，全部健康与同源证明经独立复验通过。运行轮次 `ca970e0087c5`。这是本机单槽验收，不是蓝绿、生产或对外发布；Workbench、P95、首次导入 E2E 仍待 QA 在此栈上验证；生产 NO-GO 不变。

- **入口（同源）**：`http://127.0.0.1:23589`。`/api/v1` 固定代理到本轮 JAR `127.0.0.1:23110`；strictPort、无 mock、无外部 env 文件。SPA 深链回退 `index.html`，资产缺失仍 404。
- **后端制品**：`outputs/e2e80/backend/target/dimlu-core.jar`，SHA-256 `bb471bdb1209cced22def62f98551df42db2805907ac039cee09c6f2b970b938`；schema SHA-256 `df4eb9ef81be19df69aeab92fee119e654f2762146bde77aed8c6c2687c1fee5`。JAR PID 15300，argv 仅 `-jar` + 两个非敏感参数，四项凭据只经进程 env 传入，`-e KEY` 不带值。
- **前端制品**：`outputs/e2e80/dist`，构建 UTC `2026-12-07T16:09:56.773Z`；启动图 `main-D5ZV0MPO.js → 懒加载 main-DzKnnXAi.js`，业务模块编译值 `VITE_DIMLU_SERVER_DRAFT:1`，四个文件哈希与 `frontend-proof.json` 全匹配。构建 stdout/stderr 见 `outputs/e2e80/frontend-build.{stdout,stderr}.log`。
- **隔离边界**：容器/网络/卷全部 `dimlu-e2e80-ca970e0087c5-*` 且带 `dev.dimlu.e2e80.run=ca970e0087c5`；端口 23589/23110/23440/23390/23910/23911 均仅绑定 `127.0.0.1`。未接触 18110/5189/5199、#65 蓝绿、QA、AC-25 或生产资源。
- **健康（独立复验）**：PG `23440` up、Redis `23390` PONG、RustFS `23910/health` 200、JAR `/actuator/health` UP、`/internal/health` code=0 且 `rustfsProbe=true`/tenant 为本轮合成 UUID、前端 200。
- **同源证明**：`GET /api/v1/apps/<合法不存在 UUID>` 经 23589 返回 404、`code=NOT_FOUND`、`Location` 空、响应头 `X-Dimlu-E2E80: ca970e0087c5`（证明确由本轮 JAR 应答，非 mock/重定向）；SPA 深链返回 200。
- **合成命名空间**：tenant `ef455b4d-ae7c-4ddd-8994-72d803ede71d`、user `a82dbca9-b27b-442f-bebe-4e01dda169d2`、bucket `dimlu-e2e80-ca970e0087c5-bundles`（非真实身份）。四项凭据为本轮进程内高熵随机值，不写盘、不进 argv/日志/聊天；日志已扫描确认无泄漏。
- **证据**：`outputs/e2e80/runtime-evidence.json`（去密，无凭据值）、`access.log`、`backend-runtime.log`、`frontend-proof.json`、`frontend-inputs.sha256`。保活句柄：后台 supervisor（task `qpqjMK`）前台持有 JAR + 前端监听；卷保留。停止 owner 为主理人，QA 完成 #81 前不自行停栈。停栈命令：向该 supervisor 终端发 Ctrl+C，其 SIGINT 处理会先关前端监听再停本轮容器（按 run 标签核对），不删卷。

## 历史：初次预检与策略阻断（已由上述授权解除）

### 早期 verdict（已被最新结论取代）

**BLOCKED / 独立后端制品已构建，验收栈未启动。** 本机单槽验收授权不包括生产、蓝绿或其它测试栈。已取得 #80 一次性测试值授权，但专用前端构建的启动操作被工具策略阻止；未尝试等价重试，未生成凭据或创建/启停 Docker 资源，未启动 JAR/前端，未探测其它 HTTP 系统。Workbench、P95、首次导入 E2E 仍未验证；生产 NO-GO 不变。

### 早期 blocking（历史记录）

1. 原预检的四项专用输入是 **0/4**；之后用户已授权只在 #80 supervisor 内生成全新的高熵测试值。因专用前端未通过硬前置，本轮未生成任何值。保留禁用历史/默认值、签名值只给 JAR、不写密钥文件、不在命令行或日志输出的约束。
2. 专用前端 `outputs/e2e80/dist/index.html` 不存在。用于空环境启动构建工具的 PowerShell `[Diagnostics.Process]::Start` 被安全策略明确阻止，阻止的是前端构建子进程启动，非 Vite 构建失败；本轮封存，不重试、不换工具、不委派、不用旧产物替代。`outputs/e2e80/build-frontend.mjs` 仅准备，未运行；`configFile:false`、`envDir:false` 及启动模块未获运行验证。独立后端前置已通过（见下），但仅凭后端不能创建任何运行资源。

## advisory：已执行的可逆启动计划（本次据此实施，步骤保留备查）

1. 固定本轮制品指纹，不覆盖现有 `dist`、QA 或蓝绿制品。当前前端构建 `VITE_DIMLU_SERVER_DRAFT=1` 只写 `outputs/e2e80/dist`；禁用环境文件或使用只含非密钥配置的空 env 目录，不能读取其它栈的 `.env*`。验证 `index.html`、`canvas-runtime.html`、实际启动模块（包含启动时懒加载）及该模块编译值为 `1`，保留前端 `/api/v1` 相对 URL。本条只记录前置判据，不授权本轮重新构建。
2. 按 `runtime-defensive.md` §一第 6 条，以输入只含允许变量的宿主管理进程接收新专用值；Docker 只传对应服务的环境变量名，签名值只给 JAR，不进 JS、不进 argv 或日志。Docker 有权限者仍可读取容器配置中的环境变量，不能承诺 Docker 内不持久化值。
3. 重查本地 Linux socket、镜像、制品、专用回环端口、当前轮资源名为空。资源用 `dimlu-e2e80-<唯一轮次>-<角色>` 与 `dev.dimlu.e2e80.run=<轮次>`；只建本轮网络和新空卷，不用共享 Compose。核对容器 ID、网络 ID/标签、卷属权/挂载目的和 127.0.0.1 端口映射，再启动。PG 指定独立库/用户并只对本轮空库加载 `schema.sql`；Redis `PING` 独立核验；RustFS 专用卷 `/data/rustfs0` 确认目录可写、属主 `10001:10001`，原生参数保留 Linux 路径。`--pull=never`，不隐式拉取替换镜像。
4. 专用 JAR 显式绑定 `127.0.0.1:23110`，仅用本轮 PG/Redis/RustFS 地址、专用桶和合成 UUID 上下文；仅 classpath 配置，不继承其他 Spring/服务环境。前端回环 `23589` 开 `strictPort`，同源 `/api/v1` 仅固定写死转发 `http://127.0.0.1:23110`，不依赖其它栈的代理/默认目标、不自动跟随重定向。
5. 交接证据：按容器 ID 核实有效监听及 PID、端口映射和本轮网络/卷；认证 SQL 核实本轮数据库/表与初始行数，Redis `PONG`、RustFS `/health`、JAR `/actuator/health` 和 `/internal/health`（专用 tenant 与 `rustfsProbe=true`）；从这一前端 origin 读合成不存在 UUID 的有效 API 路径，匹配 JAR 预期 JSON `404 NOT_FOUND` 并确认无重定向。仅使用本轮合成标识，不执行跨租户探测，不代 QA 运行 Workbench/P95/首次导入。结论、入口和证据只经主控交给 QA。
6. 按 `runtime-defensive.md` §一第 4 条首关前端监听，等待拥有的子进程实际退出，再按已验证 ID 依次停止本轮容器，确认 `.State.Running=false` 和专用端口释放。异常或归属不匹配即停并留证，不凭名称或 stale PID 杀进程；保留本轮卷，待单独授权与一致性核验再清理。不会移除历史资源。

## evidence：独立后端构建（无服务启动）

- 从当前树复制 `dimlu-core/{pom.xml,src,db}` 到 `outputs/e2e80/backend`，没有读取/复制根 `.env*`，不覆盖原 `target`。当前 HEAD `6c6b0236d3d22c1ce23e39ca24f4bb4b630d6396`，以实际文件指纹为准，不宣称是干净提交构建。
- `mvn -o -B -f D:/Projects/dimlu-ai/outputs/e2e80/backend/pom.xml -DskipTests package`（任务 `hhepon`，`BUILD SUCCESS`，Maven 9.953 s，编译 70 个主源码与 8 个测试源码；测试未运行，不作为测试通过证据）。主理人已独立核对 `hhepon`、JAR 哈希及专用前端入口缺失；保留 `outputs/e2e80/backend` 快照和制品。
- `outputs/e2e80/backend-inputs.sha256`：`3f35fa3237a746d2563c9bf4290eb63ed1ffefb457ed3a62038e2a430eca4a1a`；按输入清单重新比较原树与副本，80/80 项一致、0 个哈希差异。
- `outputs/e2e80/backend/target/dimlu-core.jar`：`dev.dimlu:dimlu-core:0.1.0` / Spring Boot 3.4.13，Java release 21，`54042963` bytes，UTC `2026-12-03T14:53:29.6727220Z`，SHA-256 `bb471bdb1209cced22def62f98551df42db2805907ac039cee09c6f2b970b938`；专用 schema SHA-256 `df4eb9ef81be19df69aeab92fee119e654f2762146bde77aed8c6c2687c1fee5`。
- `outputs/e2e80/build-frontend.mjs` SHA-256 `89d8d4fae8027bee0d442b19e5fc6c41f637facce8a807dea302d96a89beb65a`；进程启动在工具权限层被阻止，没有构建进程退出码。只读检查确认专用 `dist/index.html` 不存在。

## #82 补验：独立后端快照测试（2026-12-03）

- 从同一专用快照运行 Maven 离线定向测试，7 个测试类共执行 **24 项**，失败 0、错误 0、Maven 退出码 0。覆盖 Spring 装配、Draft ETag/CAS、内存端口发布链、回环 S3 测试及超时配置；未选择原套件中会连接非回环地址的 PostgreSQL 超时用例，未修改测试或阈值。
- 测试前后 `dimlu-core.jar` SHA-256 同为 `bb471bdb1209cced22def62f98551df42db2805907ac039cee09c6f2b970b938`。证据：`outputs/e2e80/backend-snapshot-tests.log` 与 `outputs/e2e80/backend/target/surefire-reports/`。
- 专用 `dist/index.html` 仍缺失；没有重试被拦截的构建，也未启动验收栈。上述结果不是实网 PostgreSQL/RustFS、Workbench Chrome 或 P95 验收。

## evidence：先前只读、去密观察

| 检查 | 实际结果 |
|---|---|
| 专用 Process env 非空判断 | `dedicated_inputs=0/4`，每项 False |
| 独占 loopback bind 后立即关闭 | 前端 23589、JAR 23110、PG 23440、Redis 23390、RustFS 23910/23911 均 True；只证明采样时空闲 |
| `docker context show`、`context inspect`、受限 `docker --host … info` | 只接受本地 Windows named pipe，拒绝外部 Docker 覆盖；Linux Engine 29.9.3 |
| `docker image inspect --format '{{.Id}}'` | `postgres:16.16` `ce8115080264…`；`redis:7.4.12` `6b645a37f49b…`；`rustfs/rustfs:1.0.7` `69bd3c4d8d79…` |
| RustFS 白名单镜像元数据 | User `rustfs`，声明 `/data`，入口 `/etc/rustfs/entrypoint.sh`，Cmd `rustfs`；实际空卷初始化和 S3 未跑 |
| `docker {container,network,volume} ls --filter name=dimlu-e2e80-` | 仅查本轮前缀；`0 / 0 / 0` |
| `Get-FileHash` / 文件存在检查 | JAR `54042963` bytes，2026-11-29T16:17:17.9406318Z，SHA-256 `80418c5a01acebf240acc75281898431e6dd507fc1ae084c6a14d6d09e052bb3`；schema `7340` bytes，SHA-256 `df4eb9ef81be19df69aeab92fee119e654f2762146bde77aed8c6c2687c1fee5` |
| `test ! -e outputs/e2e80/dist/index.html` 与 `git check-ignore` | 组合退出 0；专用构建缺失且该路径受忽略规则覆盖 |
| 静态配置核对 | `application.yml` 的 JAR 依赖地址/凭据要显式配置，端口缺省为 8080；根 Compose 的固定名称/默认凭据/端口不使用。`vite.config.ts` 仅显式设置 dev proxy，不能未经验证依赖 preview 继承，前端缺开关会关闭服务端草稿。 |

按 `production-readiness-scorecard.md` §2–3：此记录只说明本机预检可用性，测试行为与发布/回退实证尚未取得，不据此评定 Bronze 或 Silver。没有修改产品、共享 Compose 或数据库契约，没有提交代码。
