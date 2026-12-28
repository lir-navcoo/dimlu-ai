# QA-REPORT — C3 逻辑编排引擎独立验收（P4-SPEC-ORCHESTRATION + ADR-0016）

- 验收人：测试工程师 严过关（mvp-dev-expert-team-qa，新鲜视角，不采信前后端自检）
- 日期：2026-12-16
- 项目根：`D:/Projects/dimlu-ai`
- 契约：`docs/specs/P4-SPEC-ORCHESTRATION.md`（锁定版）+ `ADR-0016`（已接受）
- 证据目录：`outputs/c3-acceptance/`（本文件 + 门禁输出 + 复现脚本/输出）

---

## 一、裁决

**verdict：有阻断问题（P0 × 1），不得交付 —— 修复 F-1 后需复验 AC-OR-13/判据③。**

P0 清零是交付前置。其余 21 条 AC 静态+动态证据成立；发现项 F-1 为唯一阻断项。

## 二、四态覆盖声明（评审协议）

| 检查域 | 状态 | 说明 |
|---|---|---|
| 分面三判据（§6.1） | 已检查：①③ 通过 / ② 通过但被 F-1 打破 | 见 §四 |
| 触发器 4 类 | 已检查（代码评审 + 237 mvn 全绿含触发器用例） | 未复跑端到端真库冒烟（见 §八未覆盖声明） |
| 动作 6 类 | 已检查（delegate 代码评审 + FlowConditionDelegateTest 等） | 同上 |
| 部署与激活 | 已检查（FlowRunDeployerTest 7 用例 + hash 门禁实读） | 同上 |
| 图编辑器 AC-OR-19..22 | 已检查（5 个专项测试文件 + build 预算断言实测） | UI 渲染视觉验收未检查（无浏览器实测，按协议如实声明） |
| 隔离单点 AC-OR-12 | 已检查（import 封闭 grep 实证 + 单点逐方法带 tenantId 复核） | 跨租户动态攻击未构造（无专项用例，见 F-3） |
| 回归四件套 | 已检查 | mvn 237/237、vitest 2615/0fail、build 过、门禁双套（工程门禁超时如实登记） |
| 历史清理 | 已检查（配置在场 + 常量 30 天） | 未验证真库 job 运行（未覆盖声明） |
| 前端 UI 视觉/多断点/可访问性 | **未检查** | 本批为编辑器逻辑批，浏览器实测未做；原因：本次验收以静态+测试套件证据为主，浏览器环境未拉起。AC-OR-22 的预算/分割/图标纪律已由脚本+测试覆盖 |

## 三、回归四件套实测（2026-12-16，本机隔离运行）

```
mvn -B test                    PASS  Tests run: 237, Failures: 0, Errors: 0, Skipped: 0  BUILD SUCCESS（29.5s）
npx vitest run                 PASS  2615 passed / 0 failed / 3 skipped（2618）195 文件（274s）
                                     ※ 主理人交接信息为「2607 passed / 7 failed 存量超时」；
                                       本次实测 0 failed——7 个存量超时已不在，如实登记实测值
npm run build                  PASS  tsc --noEmit + vite build + flow-editor 预算断言
                                     [flow-editor 预算] flow-editor-BR2XguPB.js 174.4KB(gz) / 上限 250KB(gz)
dimlu-compiler npm test        PASS  # tests 71 / # pass 71 / # fail 0（含 AC-OR-02 确定性翻译 golden）
gates.py emoji/color/filesize/
fontsize/radius/testdishonest  基线如实登记：emoji 命中全在 tests/（测试夹具非 UI 图标，src/ 零命中——C3 范围内 G01 PASS）；
                                     color/filesize/fontsize/radius 命中均为存量（无 flow-editor/flow 新文件命中，已 grep 实证）；
                                     G10：3 处 it.skip 全在存量 data-definition/project-storage 测试，非 flow 用例
gates_engineering.py           Java 侧（--root dimlu-core）：P0 24 / P1 27 → 判读见 §六 F-4a（E29 24 处全为误报，
                                     逐条核验命中行均非登录/支付端点；E 系安全规则 E07/E09/E16/E25 等全 PASS）。
                                     TS 侧（影子目录排除 .build-* 产物，偏差登记 F-4b）：P0 29 / P1 25 → 判读见 §六 F-4a
                                     （E29 18 处全为前端 api client/路由文件、E30/E33 XSS 11 处全在 tests/ 夹具、
                                     幂等键 1 处为客户端发送方——服务端 409 已实现并复核）。
                                     **flow 文件（src/flow-editor、packages/runtime/flow、dimlu-core flow 包）
                                     在两份扫描中均零命中**（grep 实证）；真 P0 仅 F-1（门禁脚本规则集未覆盖的 CDATA 逃逸）。
```

## 四、分面三判据（§6.1，重点攻击面）

**判据① Java 零 `flow.*` issue code 产地 —— 通过**
- grep 实证：`dimlu-core/src/main/java` 全量无 `"flow.duplicate|flow.trigger.invalid|flow.step.type|flow.model.missing|flow.transport.missing|flow.path.invalid|flow.condition.invalid|flow.loop.limit|flow.cycle|flow.size.limit|flow.translate"` 字符串产地（命中的 `flow.path` 全为 Jackson `JsonNode.path()`）。
- `FlowDeclarationSchemaValidator.java:20` 注释与实现一致：只产 networknt structural 层 code（type/required），不复刻语义规则。
- 证据：本次 grep 命令输出（无 flow.* 平台码命中）。

**判据② 部署入口唯一 + 确定性重译哈希比对 —— 通过（但见 F-1 边界）**
- import 封闭 grep：main 源码 `import org.flowable.*` 仅 9 个文件——config 1 + delegate 5 + FlowStepSupport + FlowRunAccessService + FlowEnginePort（接口）。全部引擎读写收敛于 `FlowRunAccessService`（实现 FlowEnginePort）。
- 部署入口唯一：`engine.deploy()` 唯一调用方 = `FlowRunDeployer.deployOne()`（Deployer 之外的调用点 grep 零命中）。
- 哈希门禁：`FlowRunDeployer.java:94-100` 激活时 TS 确定性重译 + sha256 重算 + `constantEquals` 与 bundle 冻结 `bpmnHash` 比对，不符即 `bpmn_hash_mismatch` 回滚；`FlowRunDeployerTest.refusesActivationWhenProductHashDiffersFromFrozenBundleHash` 用例佐证。
- structural 冻结（无 bpmnHash）→ `compile_gate_required` 激活失败（N-7 与代码一致，测试在场）。
- 同 release 重激活幂等：台账 `find` 去重（`FlowRunDeployer.java:102-104`）+ 测试在场。
- 旧 timer 取消/在途不挂起（裁定 A）：`cancelTimerJobs` 按 definitionId+tenantId 删 timer job，实例不动 + 测试在场。

**判据③ delegate 白名单封闭 + 无 UEL —— 静态通过，对抗输入下被 F-1 打破**
- TS 翻译器 `DELEGATE_BEANS`（translate.ts:22-28）固定 5 bean；`serviceTask()` 只从该集合取 delegateExpression。
- 谓词求值全在 `flowConditionDelegate`（7 操作符 switch），BPMN conditionExpression 仅引用 delegate 写出的 `gate_<id>` 变量作路由标记（§6.3 合规）。
- stepJson 经 `<flowable:field><flowable:string><![CDATA[...]]>` 注入——**F-1：CDATA 未做 `]]>` 逃逸处理**，见 §六。

## 五、逐项 AC 登记（22 条）

| AC | 结果 | 证据（可搜索标识） |
|---|---|---|
| 01 双端校验/schemaVersion 0.1.0/存量可读 | ✅ | `flow-model.v0.1.json` 唯一签发于 dimlu-core/src/main/resources/schema/（Java/前端 AJV 双端加载）；TS 侧 enforce 0.1.0（validate-flows.ts:232）；StructuralGoldenRegressionTest 过 |
| 02 node 冻结校验+确定性翻译+bpmnHash 一致 | ✅ | dimlu-compiler/test/flow.test.ts:47「同声明两次翻译 BPMN 逐字节一致且哈希一致」71/71 过 |
| 03 白名单外/引用缺失/前缀非法 → issue；Java 零复刻 | ✅ | validate-flows.ts 全集 + 判据① grep 实证 |
| 04 flow.cycle DFS 环检测 | ✅ | validate-flows.ts:168 detectCycle（主链+condition+forEach 体边） |
| 05 bundle 含声明+bpmnHash 不含 BPMN/凭据；hash 比对部署 | ✅ | BundleBuilder `flowHashes`（N-4）+ 判据② |
| 06 pointer 切换部署/台账/timer 取消/幂等 | ✅ | FlowRunDeployerTest 7 用例 + ledger DDL 对齐契约（uq_flow_dep） |
| 07 data.changed 同事务原子 | ✅ | FlowTriggerService implements RowChangeTrigger，DataRowService 写事务内调用；engine 共享 DataSource；businessKey=`row:<rowId>:<op>:<version>`；FlowTriggerServiceTest.dataChangedStartsMatchingFlowAtomicallyInBusinessWrite |
| 08 scheduled timer 引擎原生 | ✅（配置在场） | translate.ts:208 timeCycle R/PTnM / cron；FlowStructuralAndEngineConfigTest；真库 timer job 未复跑（未覆盖声明） |
| 09 #28 202/422/429(10/min) | ✅ | FlowRunApiTest.manualRunStartsWith202AndRunId / eleventhManualRunWithinMinuteIs429WithScopeFlowManual |
| 10 #34 分层校验 401/404/429/422 | ✅ | FlowWebhookIngressController（顺序：模式门→验签→限流→触发前提→载荷）；FlowWebhookApiTest 5 用例 |
| 11 secret sha256/明文一次/日志无 secret | ✅ | FlowWebhookService（SecureRandom 32B、sha256Hex、list 永无 secret、日志仅 hookId/flowId）+ 测试 |
| 12 隔离单点/绕过即 P0/跨租户 404 | ✅（静态） | import 封闭 grep（判据②）+ FlowRunAccessService 每查询强制 tenantId（逐方法复核）；无专项跨租户用例 → F-3 |
| 13 白名单外 delegate/UEL 不产出；部署拒非翻译产物 | ❌ **F-1** | CDATA 逃逸实证（复现脚本+输出在 outputs/c3-acceptance/cdata-repro.mjs） |
| 14 forEach >100 run 失败指名/禁嵌套 | ✅ | FlowConditionDelegate.resolveItems（>100 显式失败指名步骤）；嵌套由 validate-flows（flow.loop.limit）+ BPMN 展开双保险 |
| 15 ACT_HI 30 天清理/history=audit/#29/#30 | ✅（配置+投影） | FlowEngineConfig.setEnableHistoryCleaning(true)+cleanInstancesEndedAfter(30d)+AUDIT；FlowRunQueryService 单点投影；真库清理 job 未复跑 |
| 16 key 态 #28–33 404/env 全 404 | ✅（机制+测试） | ApiKeyOpenApiGate 开放面白名单不含 flow 端点（deny-by-default）+ nonOpenEndpointsReturn404WithoutNamingThem；FlowRunApiTest.envModeIs404Everywhere / FlowWebhookApiTest.envModeBlocksManagementAndIngressWith404 |
| 17 存量升级零行为变化 | ✅ | 零声明→零部署（FlowRunDeployer.onPointerSwitch 早退分支 + zeroDeclaredFlowsMeansZeroDeployments）；flow_webhooks/flow_deployments 不进 TENANT_TABLES（N-5 注释+TenantLineConfig 实读） |
| 18 openapi #28–34 增补/许可证 | ✅（openapi 实证） | docs/api/openapi.yaml:747–926 全 7 端点+双面标注；Flowable 7.1.0 Apache-2.0（pom:126 starter-process，N-1 细化）；完整传递依赖树复核未独立复跑（诚实登记） |
| 19 图编辑器产出合法 JSON/超限拦截 | ✅ | tests/flow-editor-schema.test.ts（AJV 即时校验）+ flow-editor-limits.test.ts（guard 就地拦截）；schema 构建期同步脚本（禁手工编辑） |
| 20 双视图等价读写/全量重解析/非法拒开 | ✅ | tests/flow-editor-dual-view.test.tsx |
| 21 前端零翻译纪律 | ✅（静态+测试） | src/flow-editor grep bpmn/translate 零命中（仅 document-flows.ts 声明性注释）+ tests/flow-editor-no-bpmn.test.ts 扫描器 |
| 22 xyflow 锁定/图标 lucide/分割 250KB/workbench 零改 | ✅ | package.json `@xyflow/react ~12.12.0`；advancedChunks flow-editor 独立 chunk；实测 174.4KB(gz)≤250KB；lazy() 按需加载 |

## 六、发现项（fail 如实判）

### F-1（P0）：stepJson CDATA 逃逸 —— 判据③闭合集合被对抗输入打破（AC-OR-13 违反）

- 位置：`packages/runtime/flow/translate.ts:53`（fieldBlock CDATA 注入原始 stepJson，无 `]]>` 处理）。
- 实证（本机复现，脚本 `outputs/c3-acceptance/cdata-repro.mjs`）：

```
ESCAPED: injected XML present in BPMN output
… data":{"note":"]]><scriptTask id=\"injected\" flowable:class=\"java.lang.Runtime\" /><![CDATA["}}}]]></flowable:string>…
```

- 攻击链：app 作者（租户内已认证用户）在 createRow/updateRow 的 data 字面量（validate-flows 对字面量零约束）放入 `]]>` + 任意 BPMN 片段 → 翻译产物携带注入构造 → bpmnHash 对该产物计算（比对必然通过——它就是"翻译产物"）→ 激活时部署进引擎。
- 后果：①闭合集合保证（§5.3/§6.1 判据③）在对抗输入下失效——可注入白名单外的任意 BPMN 构造（含 UEL conditionExpression，直接违反 §6.3「禁 UEL」红线与 AC-OR-13 unwanted 语义）；②若注入的 UEL 在 Flowable 表达式管理器下可达方法调用，构成租户级服务端表达式执行面。**引擎级实际执行未实测（本验收无真库引擎），注入产物级已实证**——按团队规则「越权/任意执行面」从严评级 P0。
- 修复建议（代价极小）：stepJson 序列化后对 `]]>` 做 CDATA 切分（`]]]]><![CDATA[>`）或改用 XML 属性+完整转义；加一条对抗回归测试（含 `]]>` 的 data 翻译产物必须仍含完整 CDATA 包裹）。
- 判定依据：AC-OR-13 原文「若 BPMN 中出现白名单外 delegate 或 UEL 条件表达式，则 TS 翻译器不应产出该构造（闭合集合）」——现在能产出。

### F-2（P2）：#34 非 JSON body 的状态码语义可能偏离契约

- 契约 #34 错误码表把「非 JSON」归 422。`FlowWebhookIngressController` 用 `@RequestBody(required=false) JsonNode` 接收：Content-Type 非 JSON 时走 Spring 415 分支，malformed JSON 走 400 分支（GlobalExceptionHandler 映射）。与契约 422 存在偏差。建议显式 Content-Type 校验 → 422，或登记实现注记。

### F-3（P2）：#28–33 key 态 404 与跨租户 #30 404 无专项用例

- 机制保证成立（开放面 deny-by-default 白名单 + 单点强制 tenantId），但 flow 包 8 个测试文件中无 key 态探针、无跨租户 run 详情探针。P0 三域（数据/认证）覆盖率纪律要求建议补 2 条回归用例（key 态 POST /flows/{id}/run → 404；租户 B token 查租户 A runId → 404）。

### F-4a（P0 命中全部判读为误报，逐条裁决，不删规则）

工程门禁两份原始输出留档（`gates-eng-java.txt` / `gates-eng-ts.txt`）。P0 逐条裁决：

| 规则 | 命中 | 裁决 | 为什么安全 |
|---|---|---|---|
| E29 敏感端点无限流（Java 24 / TS 18） | 42 处 | **误报** | 逐条核验：命中行为 users 表索引 DDL、JwtCodec 常量、ETag/PageQuery 工具类、前端 api client 与路由文件——无一是登录/短信/支付端点（规则按 credential/secret/token/auth 关键词误伤）。真实限流端点 #28（10/min/user）与 #34（30/min/hook）有限流实现且测试在场（FlowRunApiTest/FlowWebhookApiTest） |
| E30/E33 XSS（11 处） | tests/ | **误报** | 全部是单测夹具中的 HTML 字符串字面量（tests/geometry、hit-test、rich-text 等），不进生产渲染路径；src/ 零命中 |
| E33 幂等键（src/api/release.ts） | 1 处 | **误报** | 前端只是幂等键发送方；冲突处理在服务端 ReleaseService（winner.requestHash 比对 → 409 conflict），已实读确认 |

P1 命中裁决（修了 or 误报）：
- **E38 #28/#34 429 缺 Retry-After 头（1 处，真实命中）**：429 body 含 `resetAt`（功能等价，客户端可退避），但与 C7 gate 的 Retry-After 头实现不一致。登记为真实 P1，建议补 header（不阻断）。
- E04 ×3 / E10 ×2（flow 相关）：误报——AppController/FlowWebhookController 均为单方法单写（无多写事务需求）；ReleaseService:149 注释明示同事务提交（committer.commit 事务边界在 IdempotencyCommitter 内）；FlowRunDeployer:102 是唯一键点查（ledger.find）；FlowQueryDelegate:61 走 #27 执行器内建 1000 行截断。
- E10 ×3 / E06 ×2 / E32 ×10 / E34 ×6：存量文件（C2/C7 批次）为主；E34 的 offset 分页是 P1-SPEC 明签契约（`{items,total,page,limit,hasMore}`），规则倾向游标与契约冲突，按契约裁决为误报；E32 重复代码属代码卫生，登记不阻断。

### F-4b（P2，工程环境）：门禁脚本全量扫描本仓库超时（>25 分钟）

- 根因：历史 `.build-*` 产物目录（数 MB 级 minified JS）不在 gates_engineering.py 默认豁免清单（exclude 缺 `target`/`.build-*`）。TS 侧改用影子目录扫描（`outputs/c3-acceptance/.eng-ts-shadow/`，仅源码树，登记偏差）；Java 侧直接 `--root dimlu-core` 完成。建议：产物目录清理或脚本豁免清单扩充（不删规则）。

### P3 登记（不阻断）

- FlowRunController.run 里 `flow.path("trigger").path("type").asText().isEmpty()` 检查在 `activeFlowOr404` 之后恒为 false（死代码，无害）。
- FlowRunQueryService.triggerTypeOf 兜底 `"scheduled"`：businessKey 既非 row: 又缺 triggerType 变量的实例会被标成 scheduled（#29 投影语义在极端数据下偏保守，无泄漏）。
- FlowWebhookIngressController 以 requestId 作为 TenantContext subject 传入（第三个参数），语义上"请求 id 当 subject"，无安全后果。

## 七、生产就绪评级（7 维 × 3 档）

| 维度 | 档位 | 依据 |
|---|---|---|
| 测试 + 回归 | Silver | 237 Java + 2618 vitest + 71 compiler 全绿；按失效类有边界/负路径/幂等用例；缺跨租户/key 态专项（F-3） |
| 契约 | Silver | openapi 增补全、golden 对拍、确定性锚点在场；F-2 一处状态码偏差 |
| 安全 | **Bronze** | F-1 闭合集合逃逸（P0）；门禁 E 系 P0 命中经逐条判读全为误报（F-4a，裁决留档）；其余项（secret 治理/时序比较/限流/载荷上限/隔离单点）独立取证全部成立 |
| 无障碍 | 未检查 | 浏览器实测未做（本批编辑器 UI 视觉验收范围） |
| 性能 | Silver | 预算断言进 build（174.4KB/250KB）；#28/#34 p95 未实测（登记） |
| 可观测 | Silver | flow_deployed/flow_started/flow_timer_jobs_cancelled 结构化日志 + MDC requestId + lastError 变量 |
| 发布安全 | Silver | 激活事务原子（指针+部署+台账同事务）、structural 门禁、回滚预案登记 |
| **总档（取最低）** | **Bronze** | **未达 Silver，不交付商业生产** |

## 八、未覆盖声明（诚实边界）

1. 未复跑端到端真库冒烟（隔离 PG + sidecar + 实例）：N-8 冒烟实录属后端自证，本次以 mvn 集成测试 + 代码评审替代；触发器真库行为（timer 到期/清理 job/ACT 表增长）属未覆盖。
2. 浏览器 UI 验收（多断点/状态矩阵/流程七景）未检查——见 §二。
3. Flowable 传递依赖许可证全树复核未独立复跑（pom 直接依赖与 N-1 细化已核）。
4. 引擎级 F-1 可利用性（注入 UEL 是否实际执行）未实测。

## 九、上线建议

**不通过** —— F-1 修复（CDATA 逃逸处理 + 对抗回归用例）后复验 AC-OR-13/判据③，并补 F-3 两条回归用例、澄清 F-2 状态码；届时按本报告 §四/§五 复跑受影响项即可（其余 19 条 AC 证据在位）。

—— 严过关（QA 一票否决：P0 未清不得交付）

---

# 复验裁决（2026-12-16，F-1 返工后合并复验）

## 复验结论：**verdict = PASS，可交付。**

复验范围按主理人指定清单（不全量重测），全部独立实跑（不采信前后端自检）：

| # | 复验项 | 结果 | 独立证据 |
|---|---|---|---|
| 1a | F-1 可执行性判据：真实 XML 解析器（Python ElementTree）解析翻译产物 | ✅ | `cdata-repro-v2.mjs` + `repro-v2-output.bpmn`：`injected_elements = 0`、`runtime_attr_elements = 0`（QA 原复现脚本升级为解析器判据，indexOf 启发式弃用——注入标记现为 CDATA 数据属预期形态） |
| 1b | stepJson 逐字节还原（CDATA 切分重组） | ✅ | `stepJson_byte_exact = True`（ElementTree 重组 == JSON.stringify 原文） |
| 1c | 同对抗输入两次翻译同哈希（确定性未破） | ✅ | `deterministic_hash_match = true`（SHA-256 双跑一致） |
| 1d | TS 侧对抗用例 | ✅ | dimlu-compiler **74/74**（`reverify-flow-test.txt`：F-1 回归 + 贾思敏①解析器语义还原 + ②对抗确定性，3 条对抗用例在场且全过） |
| 2 | P1-1：#28 第 11 次 / #34 第 31 次 429 带 Retry-After | ✅ | `GlobalExceptionHandler.java:59` 统一加头（`^[1-9][0-9]*$` 秒数到窗口边界）；断言在场：`FlowRunApiTest:141`（#28）+ `FlowWebhookIngressApiTest:145 webhookRateLimit429CarriesRetryAfterHeader`（#34）；mvn 242/242 全绿含两条 |
| 3 | P2-1：#34 text/plain → 422 VALIDATION_FAILED 结构化信封 | ✅ | `FlowWebhookIngressController` 本地 @ExceptionHandler(HttpMediaTypeNotSupportedException) → 422 信封（:105/:142）；`FlowWebhookIngressApiTest:126 ingressNonJsonPayloadIs422StructuredEnvelope` 双分支断言（content-type 非 JSON / 解析失败） |
| 4 | P2-2：key 态 #28 → 404 / 跨租户 #30 → 404 专项探针 | ✅ | `FlowRunApiTest:147 apiKeyStateManualRunIs404`（X-Api-Key 探针，404 不指名）+ `:176 crossTenantRunDetailIs404SameShapeAsMissing`（租户 B 查租户 A runId，404 同形）——F-3 关闭 |
| 5a | 抽检：分面判据②部署入口唯一 | ✅ | `.deploy(` 全 main 源码仅 2 处：`FlowRunAccessService:83`（单点内部）与 `FlowRunDeployer:105`（唯一业务入口），与返工前一致 |
| 5b | 抽检：确定性翻译哈希 | ✅ | 1c 实证 + golden 74/74 |
| 5c | 抽检：demo/存量零行为变化 | ✅ | vitest **2615 passed / 0 failed / 3 skipped**（195 文件，全量回归）+ `npm run build` 过（flow-editor chunk 174.4KB(gz)/250KB 预算不变）——修复仅触 packages/runtime/flow/translate.ts 纯字符串函数，前端 chunk 字节不变 |
| — | 后端全量回归 | ✅ | mvn **242/242**（237 + 新增 5：P1-1×2 / P2-1×1 / P2-2×2），BUILD SUCCESS |

## 复验后登记更新

- **F-1（P0）：已修复并复验通过 → 关闭。** 判据③闭合集合在对抗输入下恢复成立（注入构造在 XML 解析后为纯数据，不可达引擎节点层）。
- **F-2（P2）：已修复 → 关闭**（422 结构化信封 + 专项用例）。
- **F-3（P2）：已修复 → 关闭**（两条探针用例入库）。
- **P1-1（429 Retry-After）：已修复 → 关闭**（统一 handler + 双端点断言）。
- **F-4a/F-4b**：门禁误报判读与环境偏差登记，维持原判（全仓口径 P0 0/38 与主理人复核一致；真 P0 唯一来源 F-1 已清）。

## 复验后生产就绪评级

安全维 Bronze → **Silver**（闭合集合恢复 + 越权探针用例入库）；其余 6 维维持 Silver。**总档：Silver —— 达到交付线。**

## 复验留痕

`outputs/c3-acceptance/`：`cdata-repro-v2.mjs`、`repro-v2-output.bpmn`、`reverify-flow-test.txt`（74/74）、`reverify-mvn.txt`（242/242）、`reverify-vitest.txt`（2615/0）、`reverify-build.txt`（预算 174.4KB）。未覆盖声明第 1/3/4 条维持（真库冒烟、传递依赖树、引擎级 UEL 实测不在本批）；第 2 条（浏览器 UI 视觉）仍未检查，如需页面级验收另开口。

—— 严过关（复验签字：全清单通过，verdict=PASS 可交付）
