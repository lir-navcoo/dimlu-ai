# 部署验收报告（独立复验）

- 日期：2026-12-14（UTC 2026-12-13T16:30~16:45Z 执行）
- 验收人：测试工程师 严过关（mvp-dev-expert-team-qa）
- 性质：产品首次部署的**独立验收**——不采信运维报告，全部命令本机实跑
- 证据目录：`outputs/deploy-acceptance/`（本报告同目录；凭据零写入）
- 项目根：`D:/Projects/dimlu-ai`（部署栈全程保留运行；恢复目标全部为一次性隔离资源，用后即毁）

---

## 1. 裁决

**有条件通过（可用）**——核心链路、备份恢复、凭据卫生、持久性全部实证通过；2 个 P1 缺陷（F1/F2）**已由运维修复并经 QA 独立复检通过**；遗留 F4（P2，文档-实现契约不符）待主理人裁决。

| 缺陷 | 级别 | 摘要 | 状态 |
|---|---|---|---|
| F1 | P1 | 部署 nginx 缺 `client_max_body_size`，>1MB 草稿被抢答无信封 HTML 413 | **已修，复检通过（16:50Z）** |
| F2 | P1 | `canvas-runtime.html` 无 `Cache-Control`，存在发版后第二入口白屏风险 | **已修，复检通过（16:50Z）** |
| F4 | P2 | 文档 §10.1「后端自 enforce 2MB 结构化 413」与实现不符（structural 全放行，node 413 转 503） | **已结案（方案 A）**：§6/§10.1+两处注释已改，QA 复核通过（16:58Z），附 P3 措辞建议 |
| F3 | 未检查 | §11.5 降级三连（停 compiler → 503 → 恢复）本轮未由 QA 复跑（见 §8） | 未检查 |

按四档严重度推导：P0=0，P1=2 ≤2 且无 P0 → 「可用」；但 F1 属「契约不一致 + 真实摩擦」且被部署文档列为必须项，故升级为**交付前必须修复**。

---

## 2. 全链独立冒烟（经 Nginx :80，真实用户路径）

### 2.1 入口与边界
| 检查 | 期望 | 实测 | 证据 |
|---|---|---|---|
| `GET /` | 200 | 200 + `Cache-Control: no-cache` | curl 实测 |
| `GET /canvas-runtime.html` | 200 | 200（缓存头缺失 → F2） | curl 实测 |
| `GET /login`（SPA 回退） | 200 index | 200，返回 index.html（`<!doctype html>` zh-CN） | curl 实测 |
| `GET /qa-deep-link-404-test`（深链回退） | 200 index | 200，返回 index.html | curl 实测 |
| `GET /internal/health` 经 Nginx | 404 不暴露 | **404** | curl 实测 |
| `GET /internal/compile/health` 经 Nginx | 404 不暴露 | **404** | curl 实测 |
| `GET /assets/nonexistent.js` | 404 | 404 | curl 实测 |

### 2.2 错误信封完整性
| 检查 | 期望 | 实测 |
|---|---|---|
| `POST /api/v1/apps` appKey=`BAD KEY!` | 400 `VALIDATION_FAILED` 结构化 issues | 400，`{"code":"VALIDATION_FAILED","data":{"issues":[{"path":"/appKey",...}]},"requestId":"8142..."}` ✅ |

### 2.3 全链（appKey=qa-acc-1214，structural 模式 = .env 当前值）
| 步骤 | 结果 | 关键值 |
|---|---|---|
| 1. `POST apps` | **201** | appId=`5a153946-3afb-48a7-b306-af1f6b77955a` |
| 2. `PUT draft` If-Match:"v1" | **200** | version=1，documentHash=`d1f255fb...7be09` |
| 3. `POST revisions`（冻结） | **201** | gateResult=**structural-pass**（与 .env `DIMLU_P3_COMPILE_MODE=structural` 一致 ✅），revisionNo=1 |
| 4. `POST releases` Idempotency-Key | **201** | releaseId=`64cdf876...`，keyId=`local-k1`，bundleKey=`2d44b332...` |
| 4b. 同幂等键重放 | **201** | **同一 releaseId** ✅（04b-release-replay.json） |
| 5. `POST pointer` expectedVersion:0 | **200** | version=1，releaseNo=1 |
| 6. `GET releases/1/bundle` | **200** | `Cache-Control: max-age=60, public, stale-while-revalidate=300`（与 P1-SPEC §348-358 契约逐字一致 ✅），bundle 含 schemaHash 与 documentHash 一致 |

**冒烟结论：全链 2xx，与运维 §10.5 记录独立互证。**

---

## 3. 备份演练（restore.sh 真实演练，遗留项补做）

### 3.1 方法与纪律
- pg 备份：`restore.sh backup` **在 dimlu-postgres 容器内执行**（宿主机无 psql/pg_dump；遵守 §10.4 坑 2 纪律「严禁旁挂第二个 postmaster」——用 `docker exec` 不旁挂）。
- RustFS 备份：一次性 alpine 容器**只读挂载** `dimlu-core_rustfsdata` 卷 tar 全量（对象存储无锁文件，:ro 挂载不影响运行栈）。
- 恢复目标：**一次性隔离容器** `dimlu-qa-restore`（postgres:16.16，全新卷 `dimlu-qa-restore-vol`，默认 bridge 网络——**不在** dimlu-core_default，独立一次性凭据，127.0.0.1:5433），未触碰运行栈任何卷。
- 对象级恢复验证：一次性 rustfs:1.0.7 容器灌入备份数据（独立一次性凭据，127.0.0.1:9002），纯 Python SigV4（UNSIGNED-PAYLOAD）真读 S3 对象。
- 演练后一次性容器与卷全部删除，运行栈 6/6 healthy 无扰动。

### 3.2 备份
| 项 | 结果 |
|---|---|
| `restore.sh backup`（容器内） | ✅ `base-20261213T163759Z.dump`（26,843 B）+ WAL LSN `0/1C7FC80`，耗时 **1s** |
| dump 完整性 | `pg_restore --list` 59 个对象：8 张表全部含 TABLE + TABLE DATA 条目（dump-inventory.txt） |
| RustFS tar | ✅ 16s，56 条目 inventory **与活卷逐条一致**（inventory-diff 仅 1 空行差异） |

### 3.3 恢复（restore.sh restore 在隔离目标）
| 项 | 结果 |
|---|---|
| restore 执行 | ✅ 「还原完成：app 行数=7」（restore-run.log，<1s） |
| 逐表行数比对 | **8/8 表与活库基线完全一致**（diff 空）：app=7, deployment_pointer=3, draft=7, idempotency_key=3, release=3, revision=6, refresh_tokens=0, users=0 |
| 数据抽验 | app `qa-acc-1214` 存在 ✅；该 app 的 release 行 `release_no=1, key_id=local-k1, ir_format=application-schema@0.1` ✅；revision 门禁结果 `{deep-pass,structural-pass}` 历史保留 ✅ |
| schema 对象 | 8 表 / 88 CHECK / 33 索引全部还原 ✅ |
| 对象级交叉验证 | 恢复实例 SigV4 GET bundle 对象 → **200，584B，sha256 `e978ca26...bc53d`，与活库同对象逐字节一致** ✅；payload 含本次验收 schemaHash ✅ |

### 3.4 RPO / RTO
| 指标 | 实测 | 预算（AC-25） |
|---|---|---|
| **RPO** | 单次备份点：数据丢失窗口=距上次备份的间隔。备份本身耗时 pg **1s** / rustfs **16s**，技术上门槛极低 | ≤5min：**需配套定时调度**（当前无 cron，见建议 R-1） |
| **RTO** | 目标库已就位场景：restore.sh restore <1s + 完整性验证 **14s**（16:40:28Z→16:40:42Z）≈ **15s**；含一次性容器冷启动的全演练 ≈90s | ≤30min ✅ |
| 缩放提醒 | 本数据集 7 app/26KB dump；RTO 随 dump 体量线性增长，交付前按目标租户数复测 | — |

---

## 4. 凭据卫生
| 检查 | 结果 |
|---|---|
| `.env` gitignore | ✅ `git check-ignore`：`.gitignore:12:dimlu-core/.env` 命中 |
| `.env` 全历史未提交 | ✅ `git log --all -- dimlu-core/.env` = 0 条 |
| 6 容器日志泄密扫描 | ✅ 6 个敏感值（PG/Redis 密码、RustFS AK/SK、签名 secret、JWT secret）**全部 0 命中**，含 12 字符前缀扫描 |
| 报告/证据零凭据 | ✅ 本目录不含任何密钥明文；恢复目标凭据一次性生成、不落盘、已随容器销毁 |

## 5. 持久性验证（docker restart dimlu-core，非重建）
| 步骤 | 结果 |
|---|---|
| 重启 → healthy | ✅ 6s 内恢复 healthy（16:36:33Z→16:36:39Z），RestartCount=0 |
| 重启前建的 app/draft/release/pointer 可读 | ✅ 4 端点全 200 |
| bundle 内容不变 | ✅ 前后 canonical JSON sha256 **一致**：`4a31e210...e5643`（原始字节差异仅为 requestId，属请求元数据） |
| 编译门禁状态保持 | ✅ 重启后推 v2 再冻结 → **201 structural-pass**（mode 配置来自 .env 持久生效）；compiler 容器网络 health `{"status":"ok","compilerVersion":"node-0.1.0"}` |

## 6. 前端细节
| 检查 | 结果 |
|---|---|
| canvas-runtime.html 200 | ✅ 200，引用指纹资源 `/assets/runtime-PkS0LlUo.js` 等 |
| SPA 深链回退 | ✅ 深链 200 返回 index.html |
| `/assets/` 缓存头 | ✅ `public, max-age=31536000, immutable` |
| index.html 缓存头 | ✅ `no-cache` |
| **canvas-runtime.html 缓存头** | ❌ **无 Cache-Control**（F2） |

---

## 7. 发现项（登记不修）

### F1（P1，交付前必须修）：部署 nginx 缺 `client_max_body_size`
- **证据 1**：容器内 `grep client_max_body_size /etc/nginx/` 仅命中**注释**（`dimlu-core/nginx/default.conf:37`），无生效指令。
- **证据 2**（行为复现，两次）：1.5MB 草稿 PUT → **nginx 413，`Content-Type: text/html`，183B HTML，无信封**；2.6MB 同样。后端自 enforce 2MB 的结构化 413 信封**从未有机会触发**——1MB~2MB 区间的合法草稿保存整个不可用，且前端错误处理链路断裂。
- **对照**：`docs/deployment.md` §10.1 明文「必须显式放大」——部署物违反自身部署文档。
- **判级**：契约不一致（文档契约 vs 部署物）+ 真实摩擦（合法尺寸草稿不可保存且报错无信封）→ P1；因违反文档明确要求，**交付前必须修复**。
- **修复建议**：`dimlu-core/nginx/default.conf` 的 `server` 块加 `client_max_body_size 8m;`（该文件当前 37 行注释即为此处预留），重建 nginx 容器后用 1.5MB 草稿复验应收到后端结构化 413 信封。

### F2（P1）：`canvas-runtime.html` 无 Cache-Control —— **已修，QA 复检通过**
- **证据**：`curl -I /canvas-runtime.html` 返回 ETag/Last-Modified，无 Cache-Control；`index.html` 有 no-cache。
- **风险**：该入口 HTML 引用指纹资源；无缓存指令时浏览器按启发式缓存，发版替换 dist 后旧 HTML 可能引用已删除的旧指纹资源 → 第二入口白屏（与 §10.1 为 index.html 加 no-cache 要解决的是同一类问题）。
- **修复建议**：nginx 加 `location = /canvas-runtime.html { add_header Cache-Control "no-cache"; }`。
- **复检（2026-12-13T16:50Z，QA 独立）**：✅ `Cache-Control: no-cache` 生效；index no-cache 保持；核心冒烟子集回归通过（/、/login 200，/assets 缺失 404，/internal 404，bundle 200）。

### F1 复检（2026-12-13T16:50Z，QA 独立）—— **已修，QA 复检通过**
- ✅ 容器内 `/etc/nginx/conf.d/default.conf:21` 出现生效指令 `client_max_body_size 8m;`。
- ✅ 行为复验：1.5MB PUT → 200（version 3）；2.6MB PUT → 200（version 4）；均到达 Java（此前裸 HTML 413 消失）。
- ✅ 回归子集：/、/login、assets 404、/internal 404、bundle 200 全部不变。

### F4（P2，登记待裁决）：部署文档 §10.1 与实现的「2MB 结构化 413」契约不符
- **文档声称**：`docs/deployment.md` §10.1「后端自 enforce 2MB 上限并返回结构化 413」；修复后的 `dimlu-core/nginx/default.conf:47` 注释亦沿用此说法（「后端为 413 结构化信封的权威」）。
- **实现事实（QA 独立核实）**：Java 全源码无 2MB/413 请求体检查（grep 0 命中，除 NodeCompileGate 对 compiler 响应的处理）；2MB 上限唯一实现在 `dimlu-compiler/src/server.ts:9`（`MAX_BODY_BYTES = 2 * 1024 * 1024`，仅 node 模式可达）。
- **行为实证**：structural 模式（.env 当前值）下 2.6MB 草稿 PUT 200、冻结 **201 structural-pass**——>2MB 文档在 structural 模式全程放行；node 模式下 compiler 413 被 Java fail-closed 成 503 COMPILE_GATE_UNAVAILABLE（NodeCompileGate.java:129），客户端永远收不到结构化 413。
- **裁决候选**（需主理人定）：A. 改文档——把契约改为「structural 模式不限体量（受 nginx 8m 兜底）；node 模式 >2MB 表现为 503」，同步修 default.conf:47 注释；B. 补实现——Java 加 2MB 校验返回结构化 413。两者代价：A 一行文档改动零风险；B 涉及契约变更与全量回归。
- **结案（2026-12-13T16:58Z，方案 A 落地，QA 复核通过）**：主理人裁决 A，运维已改 `docs/deployment.md` §6（新增「发布/冻结超 2MB 文档」排查行，明确 structural 无上限拦截/node 413→503 fail-closed 属已定案已知差距，引 P3-SPEC §9 坑 7）+ §10.1（改为「nginx 8m 放行、后端 2MB 结构化 413 属已定案已知差距」）+ `dimlu-core/nginx/default.conf:17-19,47` 两处注释。QA 复核：① 措辞与已实证行为逐条一致（structural 2.6MB 冻结 201、Java 0 命中、compiler MAX_BODY_BYTES、NodeCompileGate fail-closed）；② `nginx -t` 通过、生效指令 `client_max_body_size 8m` 未动；③ 边界实测：**9MB PUT → nginx 兜底 413（text/html 无信封）**。
- **P3 措辞建议（不阻断结案）**：§10.1「（大草稿保存不受限，仅 node 模式冻结/发布受影响）」中「不受限」应改为「**不受 2MB 限制（>8m 仍被 nginx 兜底拦截，同样无信封）**」——9MB 实测证明 8m 以上仍是 F1 同款裸 413，只是阈值上移。

### R-1（建议，非缺陷）：备份定时调度缺位
- AC-25 要求 RPO≤5min，但当前无任何定时备份机制。建议交付单加入 cron/计划任务（pg dump + rustfs tar），并保留本次演练的验证步骤作为例行检查。

### R-2（建议，非缺陷）：restart 策略
- 6 服务 compose 均未设 `restart`（§10.6 已登记为私有化交付差异项）——维持登记，交付上线单须统一 `restart: unless-stopped`。

---

## 8. 覆盖四态声明

| 范围 | 状态 |
|---|---|
| 全链冒烟（§2） | **已检，通过** |
| 错误信封（§2.2） | **已检，通过**（非法 appKey 场景；运维主控探针互证） |
| 备份演练（§3） | **已检，通过** |
| 凭据卫生（§4） | **已检，通过** |
| 持久性（§5） | **已检，通过** |
| 前端细节（§6） | **已检，2 项通过 1 项不过（F2）** |
| 413 行为（F1） | **已检，不过** |
| **§11.5 降级三连（停 compiler→冻结 503→发布 503→草稿 200→重启恢复）** | **未检查**——本轮验收范围（主理人五项清单）不含此场景，且需短暂停栈组件；运维已在 §10.5 实测通过（含幂等坑 7 规避）。建议下一验收轮由 QA 独立复跑（含 v2 版本推进避开幂等假阴性）。 |
| 多角色 UI 走查（personas） | **未检查**——本轮为部署验收（API+运维面），非界面设计评审；UI 验收已在历史批次（qa-monaco-9x 等）留档 |
| 越权/A 访问 B 资源 | **未检查**——P2JWT 批次已有 qa-redis-hit-107b 等证据；本轮 .env `DIMLU_AUTH_MODE=env` 为开发态，鉴权矩阵应在切 jwt 模式的验收轮执行 |

---

## 9. 结论与建议

1. **裁决：有条件通过**。部署产物可服务开发/预发；交付私有化客户前必须修 F1（一行 nginx 配置），建议同批修 F2。
2. 备份演练闭环：restore.sh 备份→隔离恢复→抽验全链路真实走通，RTO 远低于预算；**RPO 依赖尚未存在的调度机制**，交付单要加。
3. 演练产生的 QA 测试数据（app `qa-acc-1214`）保留在库中，属验收痕迹，可在下轮清理。
4. 本轮零源码/文档改动、零 git 提交、零凭据泄漏；一次性演练资源已全部销毁（dimlu-qa-restore / dimlu-qa-restore-vol / dimlu-qa-rustfs-verify / dimlu-qa-rustfs-verify-vol）。

— 严过关
