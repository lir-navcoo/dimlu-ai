# 架构与契约一致性全局评审（只读）

- 评审人：首席架构师 高见远
- 日期：2026-12-19
- 范围：`docs/specs/*.md`(11 份)、`docs/decisions/*.md`(17 份)、`docs/api/openapi.yaml`、`docs/runbooks/**`、`docs/architecture.md`、`PROJECT_STATE.md`、`.workbuddy/HANDOFF.md`，与 `dimlu-core/`、`packages/`、`dimlu-compiler/`、`src/` 实现对照
- 纪律：只读；除本报告外未改任何文件；未 git 提交
- 口径修正：任务书称「19 份 Spec / 19 份 ADR」，仓库实存 **11 份 Spec / 17 份 ADR**（另有 `evidence/p1/.../ADR-0006-signing-key-governance.md` 一份非 decisions 目录决策）。本评审以实存文件为准。

---

## 0. 总裁决

```
verdict: fail
理由：契约-兑现闭环出现两处「已签发承诺无落点/无兑现」，且一份已接受 ADR 状态自相矛盾。
      未发现 P0 级永久边界突破（TS 语义权威、无 UEL、api_key_id 表边界、bundle 不可变均机读通过）。
      失败为「治理/闭环」级别，非「架构设计」级别。
```

### 发现统计

| 级别 | 数量 | 性质 |
|---|---|---|
| P0 | 0 | 无永久边界突破、无静默资损/越权 |
| P1 | 3 | 已签发承诺无兑现/无归属；ADR 状态机矛盾 |
| P2 | 7 | 字段漂移、五段不全、编号台账未闭合、可发现性 |
| P3 | 2 | 口径/措辞一致性 |

### 六个维度结论速览

| 维度 | 结论 |
|---|---|
| 1 契约-实现漂移 | 有发现：F1(P1)、F4(P2)；其余活规格澄清（P1 N-1..N-8、P3 §5.4、C9 N-1..N-6、C2 sort 补签、C7 N-1）经抽查**确未改契约字段或已带架构师签发**，无发现 |
| 2 能力缝三角与永久边界 | **已查无发现**（四角逐项机读证据见 §2） |
| 3 跨批次登记-兑现闭环 | 有发现：F1(P1)、F2(P1)、F8(P2)；A-1 物理连接登记**健康**（见 §3） |
| 4 ADR 治理 | 有发现：F3(P1)、F5/F6/F7(P2)、F11(P3) |
| 5 文档可发现性 | 有发现：F9(P2)、F10(P2)、F12(P3) |
| 6 架构债 | Top3 见 §6 |

---

## 1. P0 级发现

**无**。以下永久边界已逐项核对，未发现静默突破：

- **TS 语义权威 / Java 不复刻**：`dimlu-core/src/main/java/` 全目录 grep `"flow\."` 零命中；深度 issue code 由 `packages/schema`、`packages/runtime` 产出，`dimlu-compiler/src/compile.ts:8` 是唯一消费者。
- **无 UEL / 自定义代码**：`packages/runtime/flow/translate.ts:28,76,134` 仅产出封闭白名单 delegate 的 `delegateExpression`；Java 侧 delegate 均为 `@Component` 固定 bean，无脚本任务。
- **bundle 签名不可变**：`P1-SPEC.md §5.4` 禁止原地重签；`C3 §3.3` 的 `flowHashes` 随新 bundle 生成，存量 bundle 序列化零变化（N-4）；无历史重签代码路径。
- **api_key_id 表边界**：`TenantContext.java:40-42` `setForApiKey` 落 uuid 原值；`ak:` 仅作 subject（`:22,94`）；`api_write_audit.api_key_id uuid NOT NULL`（`P4-SPEC-OPENAPI.md:145`）。
- **单一声明作者面（JSON）**：`packages/editor/document-flows.ts:7` 明示编辑器产物只含 JSON；BPMN 翻译仅 `dimlu-compiler/src/compile.ts` 消费，前端零翻译。

---

## 2. P1 级发现

### F1 — C5 A-2「deadletter→failed 收敛」是必做项，但归属批次已不存在，且查询语义使 failed 态不可达

- **证据**
  - `docs/specs/P4-SPEC-INTEGRATION.md:479-482`（§16.5 架构师裁决 A-2）：判定「run 停留 running 是状态面谎言……**文档化不能治愈状态面，必须收敛而非永久登记差距**」，归属「C3 后续批次」，明写必做。
  - `docs/specs/P4-SPEC-CONSOLE.md:190,248,275`：C6 只做「过渡期口径如实呈现」，§11 登记「A-2 收敛归 C3 后续批次；本批只在 run 视图如实呈现」。
  - `.workbuddy/HANDOFF.md:33`：「补齐路线收官……七批全部交付验收」——**不存在 C3 后续批次**。
  - `dimlu-core/src/main/java/dev/dimlu/core/flow/engine/FlowRunAccessService.java:121-124`：`status=failed` → `query.finished()` + `deleteReason != null` 过滤；而 C5 §16.2 定义失败走 `ACT_RU_DEADLETTER_JOB`、事务回滚、lastError 不落 ACT_HI，即实例仍是 **unfinished 且无 deleteReason**。全仓 grep 无 deadletter 扫描/状态回写 job（仅 `ApiKeyLastUsedRecorder` 一个 `@Scheduled`）。
  - `src/admin-console/runs/FlowRunsPage.tsx:19`：`STATUSES = ['running','completed','failed']`，用户可筛 `failed`。
- **影响**：C5 引入的 notifyWebhook 失败模式（async 作业零重试→deadletter）在 #29/#30 面上**永远显示为 running**，`status=failed` 永远返回空。这既是架构师自己判定「必须收敛」的状态谎言，也是 C6 只读视图的语义空洞。登记项随路线收官成为孤儿。
- **修复建议**：① 由主理人指定归属批次（建议 C7 平台批次或独立「流程失败收敛」批）；② 落地后台扫描 job：扫 `ACT_RU_DEADLETTER_JOB` → 回写 run 失败态（新增独立 run 状态表或借 `ACT_HI_PROCINST` 标记），`status=failed` 查询改走该权威；③ 收敛前 C6 视图维持「运行中（含失败步骤明细）」如实口径，不得伪造。④ 在 `P4-SPEC-INTEGRATION.md §16.5` 与 `P4-SPEC-CONSOLE.md §11` 把「C3 后续批次」改为具名批次，否则闭环无法判定。

### F2 — P2-JWT 已签发的「P3 移除 env 模式」契约承诺未兑现，且代码告警与部署文档互相矛盾

- **证据**
  - `docs/specs/P2-SPEC-JWT.md:259`（§10.2 Contract 行）：「**P3，单独发布** — 移除 `env` 模式与 `DIMLU_P1_TENANT_ID`/`DIMLU_P1_USER_ID` 配置项」；`:58` D7 选项 A 同承诺；`:427` 术语三行同承诺；`:261` AC-JWT-22 要求弃用告警。
  - `docs/specs/P3-SPEC-NODECOMPILE.md`：全文 grep `auth|env 模式|退役` **零命中**——P3 未承接该 Contract。
  - `dimlu-core/src/main/java/dev/dimlu/core/common/config/AuthModeGuard.java:25,38-39`：仍保留 `enum { ENV, JWT }`，告警文本仍写「**P3 将移除** env 模式与 DIMLU_P1_...」，指向一个不会到来的版本。
  - `docs/deployment.md:280`：「回滚路径（切回 env）」——部署契约仍把 env 模式当正式回滚面；`HANDOFF.md:6` 部署实际切 jwt，但 env 面保留。
- **影响**：一份已锁定契约的 Contract 阶段承诺悬空；运行期告警持续宣称一个 false roadmap；部署文档与契约对 env 面的存废口径相反。这是「登记-兑现」闭环里最容易被忽视的一类——**有明确阶段但无验收项**的承诺。
- **修复建议**：二选一并回签——① 若继续保留 env：走架构师活规格修订，把 `P2-SPEC-JWT.md:259/58/427` 改为「env 模式长期保留为私有化回滚面」，同步改 `AuthModeGuard.java:38-39` 告警文本，并明确这不是放宽安全（env 仍为 P1 显式风险、jwt 面不变）；② 若真要移除：立独立 ADR + 批次，给存量部署迁移窗口（`deployment.md:280` 回滚路径必须删除/改写）。不可维持现状。

### F3 — ADR-0010 同一文件内状态自相矛盾（已接受 vs 尚未接受）

- **证据**
  - `docs/decisions/ADR-0010-open-api-credential-model.md:3`：「状态：**已接受**（主理人 2026-12-14 签字……）——随 `P4-SPEC-OPENAPI.md` 同批锁定」。
  - 同文件 `:7`：「修订记录：……**本 ADR 尚未接受，修订属评审前迭代**」。
- **影响**：ADR 状态机（提议→已接受→被取代）是本仓决策治理的锚；一份已接受 ADR 同时声明未接受，使「已接受后不可变」纪律无法自证。上游 `P4-SPEC-OPENAPI.md` 以「配套 ADR-0010 已接受」为前提，若采信 `:7` 则整批 C7 决策失去权威来源。
- **修复建议**：删除 `:7` 尾部陈旧句（改为「修订已于 2026-12-14 随主理人签字闭合，状态见首行」）。此属状态行清理，不改任何决策内容——若严格遵循不可变纪律，应新建勘误 ADR 或在 `P4-SPEC-OPENAPI.md` 变更记录留痕，由主理人裁定方式。

---

## 3. P2 级发现

### F4 — C3 bundle 内容字段 `bpmnHash` 与实现 `flowHashes` 漂移，实现注记 N-4 声称「不改契约字段」但改变了字段名与形态

- **证据**：`docs/specs/P4-SPEC-ORCHESTRATION.md:135,143,249,262,270,315,342,522,525` 契约全文用 `bpmnHash`（单值 sha256）；`:639-641` N-4 引入 `flowHashes`（`{flowId: hash}` map，参与 bundle_key 与签名），注记头部（`:625`）声明「契约字段零改动」；`dimlu-core/.../release/domain/CompiledBundle.java:25` 实字段为 `Map flowHashes`，无 `bpmnHash`；`BundleBuilder.java:46-47,77,105` 签名/canonical 均用 `flowHashes`。
- **影响**：`bpmnHash` 是 C3 契约明写进 bundle、随签名的内容字段；实现改为 map 且未由架构师以「活规格修订（不改字段）」形式回签。语义上 map 更精确（每流程一 hash），但字段名与形态不一致违反「契约归属：后端只可追加实现注记，不得改契约字段」纪律。QA 报告 `outputs/c3-acceptance/QA-REPORT.md:82` 已按 N-4 验收，说明契约文本与验收基线分叉。
- **修复建议**：架构师回签一次活规格修订，把 §3.3/§5.2/§7.2/AC-OR-02/AC-OR-05 的 `bpmnHash` 统一为 `flowHashes`（或从 N-4 反向对契约补注），并在 `flow_deployments.bpmn_hash` 与 bundle 字段间明确映射语义。零代码改动。

### F5 — 7 份 ADR 缺「关联决策」段，不满足五段完整性

- **证据**：`ADR-0012/0013/0014/0015/0016/0017/0019` 仅含 `背景/决定(决策)/后果/备选方案`，`grep '^## 关联决策'` 均为 0；其余 10 份均有 `## 关联决策`。
- **影响**：架构师角色硬规则「五段缺一段就不算 ADR：状态/背景/决定/后果/关联决策」。这 7 份中 6 份为已接受且覆盖 C9/C3/C4/C6 四条主线，缺关联决策使取代/修订关系只能靠 Spec 侧反推（如 ADR-0016 的 `取代：ADR-0015` 写在头部而非关联段）。
- **修复建议**：为 6 份已接受 ADR 补 `## 关联决策` 段（引用上游 + 取代/被取代 + 对应 Spec 章节）；ADR-0015 被取代，补一段说明「论证由 P4-SPEC-ORCHESTRATION §2.1 承接」。注意「已接受后不可变」——以勘误块形式追加并标注日期，不重写原文。

### F6 — ADR-0007（Spring Cloud BOM 版本锁定）承诺待补，编号冲突台账未闭合

- **证据**：`docs/specs/P1-SPEC.md:28` 与 `docs/decisions/ADR-0005-signing-key-lifecycle.md:32,47` 均登记「ADR-0007（待补）」；`dimlu-core/pom.xml:11-12` 注释仍写「待架构师补 ADR-0007」；`ls docs/decisions/` 无 ADR-0007；同时 ADR-0001 与 ADR-0002 各自预留了不同的 ADR-0004（见 ADR-0005 `:47` 台账）。
- **影响**：实际 BOM 已锁定 `2025.0.3`（`pom.xml:33`），但权威记录仍「待补」，且 `P1-SPEC.md:918` 实现注记停留在 `2024.0.3`/Boot 3.4.13 的旧事实（并被 `:919` 指向未来的 ADR-0005，而 ADR-0005 已被签名密钥占用）。版本锚定的决策留痕断裂。
- **修复建议**：补 ADR-0007 记录 BOM 2025.0.3 / Boot 3.5.14 / Tomcat 10.1.59 的锁定与升级史（含 2026-12-12 依赖治理轮次）；清理 ADR-0004 双预留（标注哪个作废）；同步 P1-SPEC §0.2 表与实现注记 §1 的旧版本号。

### F7 — ADR-0002/0003 已接受状态自带「可回退为提议」口，破坏状态不可变性

- **证据**：`docs/decisions/ADR-0002-java-backend-architecture.md:3`、`ADR-0003-infrastructure-stack.md:3` 状态行均含「若主理人认为追认越权，可回退为『提议』」；两份文件末尾均写「状态改为『已接受』后不得修改本文件」。
- **影响**：一份已接受 ADR 同时声明可被降级，状态非确定。下游 `P1-SPEC.md`、`ADR-0009` 以其「已接受」为前提，若回退则整链失去依据。
- **修复建议**：由主理人明确追认有效性，删去回退口（或在勘误块记录「追认已于 ×日确认，回退口作废」）。属状态行清理，不改决策内容。

### F8 — C5 的 O1–O4 观察仅存于 HANDOFF，未进任何 Spec 登记/检查器，随交接即丢失

- **证据**：`.workbuddy/HANDOFF.md:42` 登记 O1(:param 空格编码+，C2 N-5 继承)、O2(A-1 爆炸半径)、O3(G03 基线债务 translate.ts 308/validate-flows 351)、O4(release 空 revisionId 500，C3 存量)；`docs/specs/` 与 `docs/decisions/` grep `O1|O2|O3|O4|爆炸半径|revisionId 500` 无对应条目；`wc -l packages/runtime/flow/translate.ts packages/schema/validate-flows.ts` = 308/351，O3 确认仍开放。
- **影响**：任务书称「C5 O1/O2、C6 O3/O4」，实际四条均为 C5 观察。它们没有正式登记位、无触发条件、无归属批次、无检查器锚点，只活在一次性交接文档里——下一次 HANDOFF 覆盖即遗忘。O4 还可能掩盖一个真实 500 缺陷。
- **修复建议**：在 `P4-SPEC-INTEGRATION.md §16.4` 增补为正式 advisory 表（每条带触发条件/归属/证据），或写入 `PROJECT_STATE.md` 待办；O4 先在 `ReleaseService` 验证是否仍可复现空 revisionId 500，能复现则升级为缺陷单。

### F9 — 无 ROUTER.md，`docs/architecture.md` 是过期前端内核文档且无指向权威 Spec 的指针

- **证据**：全仓（排除 node_modules/target）无 `ROUTER.md` 或等价 agent 阅读清单；`docs/architecture.md` 仅 50 行，内容为编译内核/编辑层/React 适配（后端出现前的形态），全文无 `P1-SPEC`/`ADR-00xx`/七批次架构指针；11 份 Spec + 17 份 ADR + 1 runbook 的可发现性完全依赖 `HANDOFF.md` 叙述。
- **影响**：新人/agent 打开名为「architecture.md」的文件得到的是非当前架构，且无路径进入权威契约。专家包纪律要求新增文档进 ROUTER/阅读清单/检查器，本仓无此机制。
- **修复建议**：建 `ROUTER.md` 作为唯一入口，列明「契约 > ADR > 状态文档 > runbook > 实现」阅读顺序与各文件路径；`docs/architecture.md` 顶部加醒目指针块指向 `P1-SPEC.md` 与 ADR 索引（不重写内容）。

### F10 — openapi 的 `SignedBundle` schema 为空，bundle 字段无机器契约

- **证据**：`docs/api/openapi.yaml:1863-1864` `SignedBundle: type: object, description: ...` 无任何 properties；而 `P1-SPEC.md §6.4` 定义 10 个 bundle 字段 + signature + key_id，C3 N-4 又加 `flowHashes`。`/apps/{appId}/releases/{releaseNo}/bundle` 的 200 响应（`:477-495`）指向该空 schema。
- **影响**：全产品核心不可变产物在「唯一签发」的 API 契约里是空对象；第三方按 openapi 生成的客户端无法校验 bundle 结构，且与 F4 的字段漂移叠加后无机器对账基准。
- **修复建议**：为 `SignedBundle` 补完整 properties（bundleVersion/irFormat/ir/schemaHash/compilerVersion/diagnosticsDigest/diagnostics/capabilities/flowHashes/signature/key_id），与 `P1-SPEC §6.4` + C3 N-4 对齐；作为文档修复，不改实现。

---

## 4. P3 级发现

### F11 — ADR-0015 标题仍断言「部分取代 ADR-0002 §8/§9」，与其「未进入已接受即被取代」状态不一致

- **证据**：`docs/decisions/ADR-0015-orchestration-lightweight-engine.md:1` 标题「（部分取代 ADR-0002 §8/§9）」；`:3` 状态「被 ADR-0016 取代（……未进入已接受状态）」；`ADR-0016.md:6,21` 为「部分恢复 ADR-0002 §8/§9」。
- **影响**：净状态一致（ADR-0016 治理），但标题残留一个从未生效的取代声明，读者需读到状态行才能纠正。
- **修复建议**：在标题或状态行加一句「标题中的『部分取代』未生效，实际由 ADR-0016 部分恢复」——以勘误块形式追加。

### F12 — 「openapi 36 paths」口径混淆

- **证据**：`docs/api/openapi.yaml` 实为 **30 个 path / 43 个 operation**；`outputs/c6-acceptance/QA-REPORT.md:20` 原文「openapi 机读校验 36/36（……PyYAML 解析 30 paths）」——36 是机读校验断言数，非路径数；`.workbuddy/HANDOFF.md:30` 亦为「机读 36/36」。
- **影响**：任务书以「36 paths」为对照基准，会导致核对方向错误。文档本身无缺陷，仅是口径被误读。
- **修复建议**：评审/交接中统一表述为「30 paths / 43 operations / 36 项机读校验」。

---

## 5. 明确「已查无发现」的登记项（避免误判为遗忘）

| 登记项 | 状态 | 证据 |
|---|---|---|
| C5 A-1 物理连接 #27 | **仍登记，闭环健康** | `P4-SPEC-INTEGRATION.md:475-478` 裁决 (b) 登记差距 + 触发条件；`P4-SPEC-CONSOLE.md:41,74` 明确「连接管理 UI ≠ 连接选择器，A-1 本批不触发」；`data-model.v0.1.json:28` id pattern 仍 `^[a-zA-Z]`，UUID 物理连接仍不可被 #27 引用——触发条件未被错误触发 |
| C3 原始 BPMN 编辑 / 自定义代码 / UEL | **永久边界保持** | `P4-SPEC-ORCHESTRATION.md:509,510,515` 三项永久不做；代码侧无脚本任务、delegate 白名单封闭 |
| C9 SPDX license fail-closed | **保持** | `ADR-0014 备选方案`、`P4-SPEC-EXTENSIBILITY.md §17 N-6`，无代码层扩白名单 |
| 活规格澄清（不被算作漂移） | **确未改字段或已签发** | P1 实现注注 §1-8（N-1 ETag 修正在 §8 逐字说明「不改契约 CAS 语义」）；P3 §5.4 + `P3-SPEC:454` 活规格修订由架构师签发；C2 `P4-SPEC-DATA.md:182,365` sort 补签带签发人；C7 `P4-SPEC-OPENAPI.md:437,447` N-1 带签发人；C9 `:450-451` 带签发人 |
| C6 四项登记兑现（R1–R4） | **全兑** | `P4-SPEC-CONSOLE.md:65-70` 评估表 + `HANDOFF.md:32`，成员/连接/流程历史/导出四页均有实现文件 |

---

## 6. 架构债 Top3（按影响 × 成本排序）

### 债 1：A-2 deadletter→failed 收敛无归属（影响高 / 成本中）
- **影响**：状态面谎言 + #29/#30 failed 语义不可达；主理人已判「必须收敛」却随路线收官悬空（F1）。
- **触发条件（已满足）**：C5 §16.5 判定必做 + C6 登记「后续批次」+ 补齐路线收官 = 无批次承接。
- **还债动作**：指定具名批次；落 deadletter 扫描 + run 失败态权威 + 查询语义改造；同步两份 Spec 的归属字段。

### 债 2：env 模式退役承诺悬空（影响中高 / 成本中，且是破坏性变更）
- **影响**：已签 Contract 未兑现 + 运行告警 false roadmap + 部署文档反向口径（F2）。
- **触发条件（已满足）**：P3 已交付且未承接；每次 env 模式启动都输出「P3 将移除」告警。
- **还债动作**：主理人拍板「长期保留」或「立批次移除」；前者走活规格修订 + 改告警（低成本），后者需迁移窗口（高成本）。**建议选前者**：env 面已被 C4/C5/C6 反复作为降级语义使用，实质已成为架构组成而非临时态。

### 债 3：ADR 治理债务簇（影响中 / 成本低）
- **影响**：F3 状态矛盾 + F5 七份缺关联决策 + F6 ADR-0007 待补 + F7 回退口——决策记录作为「契约的上游」自身不可靠。
- **触发条件（已满足）**：C6 收官后无后续批次自然清理。
- **还债动作**：一次性文档勘误批次（不改任何决策内容）：修 ADR-0010 状态行、补 ADR-0007、补 6 份关联决策段、清 ADR-0002/0003 回退口、清 ADR-0015 标题。成本低、收益为恢复决策链可追溯性。

---

## 7. 交给主理人的待决项

以下需主理人拍板，架构师不代决（均为不可逆/跨批次取舍）：

1. **A-2 收敛归属**：挂哪个批次？（建议：C7 平台批次或独立批；影响排期）
2. **env 模式存废**：长期保留（改告警 + 活规格，低代价）还是立 Contract 批次移除（破坏性，需客户迁移窗口）？
3. **ADR 勘误方式**：直接修状态行（违反字面不可变）还是新建勘误 ADR/变更记录留痕（合规但多文档）？

---

## 8. 复核命令（可复现）

```bash
cd D:/Projects/dimlu-ai
# 维度2 永久边界
grep -rn '"flow\.' dimlu-core/src/main/java/            # 期望 0
grep -rn 'ScriptTask\|UelExpression' packages/runtime/flow/ dimlu-core/src/main/java/  # 期望 0
grep -n 'setForApiKey\|ak:' dimlu-core/src/main/java/dev/dimlu/core/common/context/TenantContext.java
# F1
grep -n 'A-2' docs/specs/P4-SPEC-INTEGRATION.md docs/specs/P4-SPEC-CONSOLE.md
grep -n 'failed' dimlu-core/src/main/java/dev/dimlu/core/flow/engine/FlowRunAccessService.java
# F3
sed -n '1,8p' docs/decisions/ADR-0010-open-api-credential-model.md
# F5
for f in docs/decisions/*.md; do echo "$(basename $f): $(grep -c '^## 关联决策' $f)"; done
# F4/F10
grep -n 'bpmnHash\|flowHashes' docs/specs/P4-SPEC-ORCHESTRATION.md dimlu-core/src/main/java/dev/dimlu/core/release/domain/CompiledBundle.java
sed -n '1863,1865p' docs/api/openapi.yaml
# F12
grep -c '^  /' docs/api/openapi.yaml    # 30 paths
```

---

**署名：高见远（首席架构师）**
