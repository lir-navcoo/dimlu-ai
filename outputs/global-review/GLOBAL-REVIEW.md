# Dimlu 全局代码评审 · 主理人汇编结论

> 评审日期：2026-12-19 · 五维度并行（后端/前端/架构/质量/运维）· 主理人交叉核实关键断言。
> 五份底稿：`outputs/global-review/{backend,frontend,architecture,qa,devops}-review.md`。
>
> **整改状态（2026-12-20）**：见 [`REMEDIATION-20261220.md`](REMEDIATION-20261220.md)。
> 第 0 步：P0-1 列级 schema 漂移已闭环（真库 ALTER + 写入/读回/解密验证）；P1 三项（F-01 / P1-1 / P1-2）全闭环。
> 第 2 步：F-02 首屏预算假绿已消除（脚本按入口依赖图精确报 572.9KB，与评审一致；strict 供 CI 阻断）、F-03 AST policy 绕过已修、F-04 导出错误态可清空。
> 第 3 步：三项拍板批中 A-2 收敛批（deadletter→failed 扫描 job + run 失败态可达）、ADR 勘误批（ADR-0020）已闭环；env 移除批待独立执行（需先契约处理降级语义替代）。
> 第 2 步补充：E08/E25/E26/E29 文件级 scope → 端点级，消除结构性假阴性（E 双基线 38/38、真库 P0 0/38）。
> 第 2 步补充：真库 E2E 入 CI（`.github/workflows/e2e.yml`）+ A-2 真库冒烟，隔离栈 19/19 全过（含 failed 态可达 + at-most-once）。
> 第 3 步：env 移除批已闭环——P5-SPEC 契约先行 + ADR-0021 留痕，auth.mode 仅 jwt，删 12 个 env 用例（327→315）。
> 验证：后端 315/315、前端全量 211 文件 2724 通过/3 跳过、tsc 0、build 链通过、真库 E2E 19/19。
> **P0-2 备份断档部分闭环**：已实跑一轮刷新 `.last-success`，但 `schtasks` 受沙箱安全策略拦截无法注册调度（需用户本机执行），
> 故整体仍维持 **NO-GO**，阻断仅剩 P0-2 调度注册（及 D-05 主密钥备份同域）。
> F-02 的**首屏达标**（→180KB）是独立性能债：2026-12-21 已实施回流修复（方案 A，提交 `7ce94f7`——advancedChunks 不递归吸纳共享模块），首屏 572.9→494KB、flow-editor 独立 chunk 175→46.6KB、懒加载真实生效；但 494KB 仍超 180KB，main 340KB 为工作台首屏必需，达标需架构级拆分 + 预算口径裁决（见 `FIRST-LOAD-FEASIBILITY-20261221.md`）。

## 一、总裁决

**NO-GO（不可交付给真实用户）**——不是因为产品功能，而是**两项 P0 部署数据风险 + 质量基础设施系统性缺口**。

| 维度 | 裁决 | P0 | P1 | P2 | P3 |
|---|---|---|---|---|---|
| 运维 | NO-GO | **2** | 3 | 4 | 1 |
| 前端 | fail | 0 | 4 | 8 | 1 |
| 后端 | 需整改 | 0 | 2 | 6 | 4 |
| 架构 | fail（治理级） | 0 | 3 | 7 | 2 |
| 质量 | 需返工 | 0 | 8 | 7 | 0 |
| **去重后合计** | **NO-GO** | **2** | **14** | **~26** | ~8 |

产品功能面 P0 全清（各批 QA 复验有独立证据）；架构永久边界（TS 语义权威/无 UEL/单一 JSON 作者面/bundle 不可变）机读通过；安全面（SQL 注入/越权/凭据/CSV/日志脱敏）后端逐项有代码证据闭合。**阻断来自部署态与基础设施**。

## 二、P0（必修，主理人已独立核实成立）

### P0-1 列级 schema 漂移（运维 D-01）
- **证据**：运行库 `data_connections` 无 `credential_cipher` 列、无 `ck_conn_cred_exclusive` 约束、`credential_env` 仍 NOT NULL；代码 `ConnectionService`/`DataConnectionDo` 等 7 类在用；容器主密钥已注入（len=44）、health=healthy ⇒ 假绿。
- **主理人核实**：`information_schema.columns` 实查确认。
- **根因**：我上轮部署轮只验“六张表存在”未验列级 schema；schema.sql:313/320 的 C5 ALTER 从未在运行库执行。
- **修复**：执行 C5 三条款 ALTER（幂等）+ 约束 + `credential_env DROP NOT NULL`，真库复验写入→读回→解密。

### P0-2 定时备份断档（运维 D-02）
- **证据**：最后 SUCCESS 2026-12-14 01:12，评审时 2026-12-19 09:43 UTC ⇒ **5.4 天无备份**；deployment.md:252 自述 schtasks 注册被沙箱拦截、从未注册；AC-25「RPO≤5min」是纸面承诺。
- **主理人核实**：`outputs/backup/.last-success` mtime + 文档自述确认。
- **修复**：用户侧注册 schtasks（文档已给命令）或解禁后运维补注册 → 实跑一轮 → 恢复演练证据覆盖当前 schema。

## 三、P1 交叉去重后的整改清单（14 条，按影响排序）

### 部署态（运维，除 P0 外）
- D-03 `.env.example` 无法起栈（required REDIS_PASSWORD 缺失 + URL 回环 vs 服务名）——C5 透传缺口复发。
- D-04 可观测 Bronze 无 SLO/告警、备份 FAILURE 仅写日志无通知、core healthcheck 仅 TCP 建连。
- D-05 主密钥离线备份落在仓库工作树 outputs/ 下、与密文备份同域、mode 644——违反 runbook §0.2 不共备份域。

### 前端（4 条）
- F-01 `FlowEditorDialog.tsx:70,98-127,261-270` 源码视图 onTextChange 只改 sourceText 不改 payload → **保存静默丢用户编辑**；主理人定性：数据丢失风险，优先修。
- F-02 `vite.config.ts:35-49` 入口块静态 import flow-editor chunk，index.html modulepreload → 首屏静态 JS 572.8KB(gz) = 180KB 预算 3.18×；预算脚本只查 chunk 自身大小——**假绿**（主理人已独立核实在 dist/index.html）。
- F-03 `extension-sdk/src/policy/source.ts:40-79` AST policy 可被 `globalThis["eval"]`/`el["innerHTML"]`/计算属性绕过（Node 22 探针零 issue），CLI 只扫顶层——E-EXT-01..04 未真闭合。
- F-04 导出失败后 exportError 无法清空，整页卡错误态。

### 后端（2 条）
- P1-1 `DataRowService.java:68-71/113-114` + `FlowTriggerService.java:26-27` 注释称“同事务原子启动”但全链路无 `@Transactional`——业务写成功而触发失败无法回滚（主理人已核实零事务注解）。
- P1-2 `ReleaseService.java:146` 的 `nextReleaseNo()` 在 `AppRepositoryImpl` 独立事务先提交，注释称“同事务”——并发败者序号空洞（主理人已核实）。

### 架构（3 条，其中 2 条需主理人拍板）
- F1 **A-2 deadletter→failed 收敛无归属批次**——C5 §16.5 判必做、C6 登记“C3 后续批次”，路线已收官无此批次；代码 `FlowRunAccessService.java:121-124` 的 failed 态对失败实例不可达（unfinished 无 deleteReason）⇒ 触发条件已满足。**需拍板归属**。
- F2 **P2-JWT「P3 移除 env 模式」承诺悬空**——P2-SPEC-JWT.md:259/58/427 签发，P3 spec 零命中，AuthModeGuard 告警仍称“P3 将移除”、deployment.md 仍留 env 回滚——口径相反。**需拍板存废**。
- F3 ADR-0010 状态自相矛盾（正文已接受 vs 头部残留提议措辞）。

### 质量（8 条系统性）
- 真库 E2E 未纳入 CI（无 .github/workflows，主理人核实）；E08/E25/E26/E29 文件级 scope 假阴性（主理人核实 E25 全文 SIGN_VERIFY 即放行）；E 规则无假阴性自测夹具；无变异测试实跑；QA 口径修正无 held-out 断言；P2D 报告正文停在 FAIL 与复验证据矛盾（主理人核实）；vitest 负载超时无 retry；测试规模无时长预算。

## 四、P2 要点（治理类，~26 条去重后）

- 后端：草稿 PUT 首建并发 500（应 409）；`check-rbac-single-point.py` 正则漏报（制造虚假安全感）；`FlowRunAccessService.variablesOf` 无 tenantId；JwtCodec `getAudience()` null NPE→500；flow_webhooks 隔离注释与实现方向相反（误导可引入入站全挂 P0 回归）。
- 前端：admin-console/rich-text-view 同样被主块静态引用；冲突弹层实现重复（单一形态语义一致但代码重复）。
- 架构：bpmnHash→flowHashes 字段漂移；七份 ADR 缺关联决策；ADR-0007 待补+编号冲突；openapi SignedBundle 空 schema；无 ROUTER.md；「36 paths」口径混淆（实为 30 paths/43 ops/36 机读校验，与 QA 报告一致）。
- 运维：outputs/ 4.0G 未忽略；恢复演练证据早于 C5/C6 schema 变更；无 TLS/HSTS。
- 质量：E29/E34 长期误报；G08 白名单与契约 lucide-react 错配；G 系列存量红破窗。

## 五、三项骨架决策（主理人 2026-12-19 已拍板）

1. **A-2 收敛 = 新开收敛批**：修 failed 态可达（FlowRunAccessService 现逻辑对失败实例不可达）+ 全链回归。
2. **env 模式 = 立批移除**（推翻主理人推荐）：兑现 P2-JWT 承诺；需重做 C4/C5/C6 反复使用的降级路径与回滚文档；下批契约必须显式处理这些降级语义的替代方案。
3. **ADR 勘误 = 新建勘误留痕**：逐条留痕修 3 份矛盾文档，符合项目决策留痕纪律。



1. **A-2 收敛归属**：新开「C3 收敛批」（修 failed 态可达 + 全链回归）／并入下个功能批／登记为已知限制不改代码。
2. **env 模式存废**：长期保留（改告警措辞 + 文档口径统一，低代价，C4/C5/C6 反复用 env 作降级语义）／立批移除（兑现 P2-JWT 承诺但需重做降级路径与回滚文档）。
3. **ADR 勘误方式**：直接修 3 份矛盾文档（快但无留痕）／新建勘误 ADR 逐条留痕（治理严谨但文档更多）。

## 六、整改建议顺序（主理人建议，拍板后）

0. **先消两项 P0**（列级 ALTER + 备份调度注册实跑）——不修任何“可交付”都是自欺；不需要新契约，直接整改。
1. 再消数据丢失类 P1（前端 F-01 源码视图保存、后端两个事务承诺）。
2. 再消假绿（首屏预算门禁加依赖图、E 规则 scope 端点化 + 假阴性夹具、CI 落地真库 E2E）。
3. 按拍板启动三批：A-2 收敛批 / env 移除批 / ADR 勘误批（env 批需先契约处理降级语义替代）。

## 七、整改建议顺序（原始，供对照）

1. **先消 P0**：C5 列级 ALTER + 备份调度注册实跑（两项不修，任何“可交付”都是自欺）。
2. **再消数据丢失类 P1**：前端 F-01 源码视图保存、后端两个事务承诺（要么真同事务、要么改文档为 best-effort 并全量捕获）。
3. **再消假绿**：首屏预算门禁加依赖图、E 规则 scope 端点化 + 假阴性夹具、CI 落地真库 E2E。
4. **最后治理债**：A-2 收敛（拍板后）、env 口径、ADR 勘误、文档卫生。

> 评审纪律声明：五份底稿均为只读评审，主理人独立核实了 8 条关键断言（CI 缺失 / E25 文件级 scope / P2D 报告矛盾 / 列级 schema 漂移 / 备份断档 / 首屏预算假绿 / DataRowService 无事务 / nextReleaseNo 独立事务）——全部成立。未核实的条目以底稿证据为准，已标注“静态推断”的未作既成事实。
