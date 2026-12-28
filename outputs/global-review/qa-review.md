# 全局质量与测试覆盖评审报告（严过关 / mvp-dev-expert-team-qa）

- 评审日期：2026-12-19
- 评审人：测试工程师 严过关（QA 一票否决岗）
- 性质：**只读评审**——未改源码/契约/门禁/测试/既有报告；未 git 提交；未重跑全量测试（以历史证据 + 静态审阅 + 定点小规模核验为主）
- 范围：`outputs/*-acceptance/**`（P2D/P2JWT/P3/C7/C2/C9/C3/C4/C5/C6 共 10 批）、`tests/**`、`dimlu-core/src/test/**`、`dimlu-compiler/test/**`、`scripts/gates/**`
- 五个维度：覆盖盲区 / 测试反作弊 / 验收结论可信度 / 门禁有效性 / 回归策略
- 证据纪律：每条发现附**可搜索的证据路径**；能从证据断定的不断言为"应该"；未做的检查写"未检查 + 原因"

---

## 〇、整体裁决与 Top3

### 整体 verdict：**需返工（质量基础设施），产品功能各批 P0 已闭环**

分级推导（按四档判据，不手写结论）：

| 判据 | 本次实测 | 结论 |
|---|---|---|
| 有任一 P0 未清 | 10 批产品 P0 均有独立复验关闭记录（见 §三正面证据） | 非「阻断」 |
| **P1 ≥ 3** | **8 条**（详见 §一~§五） | **→「需返工」** |
| P1 ≤ 2 且无 P0 | 否 | — |
| 只有 P2/P3 | 否 | — |

**结论**：这不是对任何单批交付的一票否决（所有批次产品 P0 已复验清零，功能面可交付）；而是对**测试体系本身**的裁决——存在 8 条系统性 P1，集中在「真库覆盖盲区」「门禁假阴性」「无 CI + flaky」「反作弊只查字面量」。按证据：回归全绿已被 P2D/P2JWT 两次实证为**假阴性信号**（`outputs/p2d-acceptance/QA-REPORT.md:103`、`outputs/p2jwt-acceptance/QA-REPORT.md:27`），若不加整改，下一次"全绿交付"仍可能掩盖同类缺陷。

### Top3 补测优先级（按杠杆 × 代价排序）

| 序 | 补测项 | 对应发现 | 为什么排前面 |
|---|---|---|---|
| **1** | 把真库 E2E 纳入 CI 例行（testcontainers/隔离栈），覆盖 mapper record 映射 + 事务副作用落库；先建 GitHub Actions/CNB CI | F-P1-1 / F-P1-7 | 两次 P0 只由真环境暴露、且无 CI 强制——这是"全绿=假阴性"的根因，杠杆最大 |
| **2** | 修 E08/E25/E26/E29 文件级 scope → 端点级作用域；为每条 E 规则补"假阴性自测夹具" | F-P1-5 / F-P1-6 | 四个 P0 级安全门禁结构性地可被单文件单关键词整体豁免，属"永远绿"摆设 |
| **3** | 补 1 轮真实变异执行（auth/mapper 纯函数，至少杀 1 mutant）；对"C7 9 FAIL/C2 8 FAIL"式口径修正引入 held-out 断言清单 + 第二 QA 复核 | F-P1-2 / F-P1-3 | 证明测试非零信息量；堵住"出题人=判卷人"的改期望凑绿通道 |

### 发现项统计

| 级别 | 数量 | 分布 |
|---|---|---|
| **P0（未清）** | **0** | 本评审未发现新的产品 P0；历史 P0 均已关闭（§三） |
| **P1** | **8** | 盲区 2 · 反作弊 1 · 可信度 1 · 门禁 2 · 回归 2 |
| **P2** | **7** | 盲区 2 · 反作弊 1 · 可信度 1 · 门禁 2 · 回归 1 |
| **P3** | 0（新增） | 3 处 it.skip 已核实为存量基线，登记不新增 |

---

## 一、维度 1：覆盖盲区

### F-P1-1｜全量后端测试长期跑在 Fakes 内存端口，mapper SQL 层零覆盖

- **证据**：`outputs/p2d-acceptance/QA-REPORT.md:103`（"64/64 mvn 全部跑在内存 Fakes 端口，mapper XML appListItemMap/releaseListItemMap 零真实执行"）、`:111-116`（B-1 根因：record 类型被 `<result>` setter 映射 → 真 PostgreSQL 命中行即 500）、`dimlu-core/src/test/java/dev/dimlu/core/Fakes.java`、`outputs/p2jwt-acceptance/QA-REPORT.md:134`（application-test.yml 关闭覆盖检查，掩盖默认配置启动崩溃）。
- **影响**：两次批次的旗舰端点在真实 DB 上必现 500 / 必崩，而回归基线全绿——同一根因（测试替身屏蔽真实集成面）已两次击穿。规模从 64→298 后端测试增长，但**没有一条 mvn 测试执行过 MyBatis record 映射的真实 SQL**。
- **补测建议**：在 `dimlu-core` 引入 testcontainers 真 PG 测试（或复用 QA 已固化的隔离栈脚本 `outputs/p2d-acceptance/e2e_p2d_backend.py`），把"列表端点命中 ≥1 行返回 200 + 无 500"作为例行断言；把 `application-test.yml:18` 的探针开关改为按 profile 双跑（而非默认关闭）。

### F-P1-2｜变异测试从未实际执行，"变异"仅存在于文档字符串检查

- **证据**：全部 10 批 QA 报告覆盖四态均记"变异测试：未检查"（如 `outputs/c2-acceptance/QA-REPORT.md:133`、`outputs/p2jwt-acceptance/QA-REPORT.md:170`、`outputs/p3-acceptance/QA-REPORT.md`）；`scripts/gates/test_strategy_check.py:96-97` 仅 `re.search(r"变异|mutation", text)` 检查 TEST-STRATEGY.md 里有没有这个词，**无任何脚本执行真实变异**。
- **影响**：无法证明测试能杀死 mutant，测试可能是"同义测试"（复述实现假设，绿灯零信息量）。P2JWT P0-2 就是实证：测试断言了 401 返回值，没断言事务提交后的 DB 副作用（`outputs/p2jwt-acceptance/QA-REPORT.md:143`）——返回值层绿灯、语义层失效。
- **补测建议**：对 `JwtCodec`/`RefreshRevocationService`/`DataQueryService` 等纯函数跑 1 轮变异（PIT 或 Stryker 等价工具），要求至少杀死 1 个 boolean 翻转 mutant；把"变异杀死率"进 `gates_engineering.py` 作为可选项而非文档检查。

### F-P2-1｜多个 AC 长期"未实测，用单测/静态替代"，而单测路径与真实栈不一致

- **证据**：`outputs/c7-acceptance/QA-REPORT.md:50,81-84`（AC-OA-06 env 模式 key 拒绝未 live 切换，由 `ApiKeyThreeStateDispatchTest` 单测替代）、`outputs/c2-acceptance/QA-REPORT.md:49`（AC-DA-09 node 深度校验，sidecar 容器网络不可达未测）、`outputs/c3-acceptance/QA-REPORT.md:166-169`（flow 真库 timer/清理 job、引擎级 UEL 可利用性未测）。
- **影响**：C7 自己在 ADVISORY-1（`:102-104`）实证了单测与真实栈的路径差——单测直接调 `gate.preHandle` 得 404，真实 MVC 栈在 handler 匹配阶段短路返回 500。因此"单测覆盖"不能等价于"该 AC 已验"。这些登记是诚实的，但累积成长期未闭合的验证债。
- **补测建议**：为登记为"未实测"的 AC 建一张跟踪表（AC / 替代证据 / 真实路径差距 / 排期），用短窗口演练逐条闭环；优先 AC-OA-06（改 env + 重启 core 的 5 分钟窗口）。

### F-P2-2｜数字字段 sort 静默缺陷从 C2 潜伏到 C6 才暴露

- **证据**：`outputs/c6-acceptance/QA-REPORT.md:60-67`（F-1：`sort=amount:desc` 返回文本序 `[null,-2.5,100.5,1]`，根因 `DataRowMapper.xml:48-49` `data->>'field'` 未 cast numeric）；C2 验收 `outputs/c2-acceptance/QA-REPORT.md:54` 只测"sort 白名单 9/9 符合期望"。
- **影响**：白名单/操作符校验通过 ≠ 结果正确。同类"校验维度覆盖但语义结果未断言"的模式可能在其他字段类型存在。
- **补测建议**：为 number/integer/string/boolean 四类 sort 字段各补"值序断言"用例（含 `999 vs 1000` 判别），沉淀进 `dimlu-core` 真库测试；C6 修复定向复验已有 14/14（`:107-131`），需固化为常规回归。

---

## 二、维度 2：测试反作弊

### 已查无发现（skip 归属 / 断言净增）——用 git 独立核实

- **3 个 `it.skip` 归属诚实**：本次实测 `git show HEAD:tests/data-definition-authoring.test.tsx | grep -c it.skip` = 2、`git show HEAD:tests/project-storage-acceptance.test.tsx` = 1，与 C2/C4/C6/C7/C9 各批报告登记一致（均为 HEAD 存量，非当批引入）；Java 侧 `@Disabled/@Ignore` 零命中。skip 用例均带注释说明为何路径不可达（如 `tests/data-definition-authoring.test.tsx:637,665-667`、`tests/project-storage-acceptance.test.tsx:232-233`），不是掩盖真实失败。
- **断言净增**：P2JWT 报告实测断言 +94/−9（净增，`outputs/p2jwt-acceptance/QA-REPORT.md:25,119`）；C2 新增 4 个 data 测试文件 40 处 assert（`:114`）。
- 结论：传统意义的"删测试/加 skip/弱化断言"作弊**未发现**。

### F-P1-3｜"QA 断言口径修正"批量把首轮 FAIL 判为非缺陷，缺 held-out 断言与第二人复核

- **证据**：`outputs/c7-acceptance/QA-REPORT.md:16`（首轮 9 FAIL 全部为"测试断言口径问题"，修正后全绿）、`outputs/c2-acceptance/QA-REPORT.md:25`（首轮 10 FAIL 中 8 项为"QA 断言口径/环境差异"）、`outputs/c6-acceptance/QA-REPORT.md:125`（F1-d 首跑"误用 JS code-unit 序作基准判 FAIL，系复核脚本基准错误"，自证 QA 自己会算错基准）。
- **影响**：出题人与判卷人是同一 QA；"正确修正"与"改期望凑绿"在证据上难以机械区分，只能靠报告文字自述。C6 F1-d 已实证 QA 基准本身会错——若无深查就会误判产品缺陷；反向风险（把真缺陷当口径修正放走）同样存在。
- **补测建议**：每批从 Spec 预生成 **held-out 断言清单**（状态码/错误码/字段名，开验前冻结不随调试改）；"口径修正"须附 Spec 条文引用 + 第二 QA 复核签名，否则不得关闭 FAIL。

### F-P2-3｜G10 反作弊门禁只查 skip/only 字面量，不检测"改期望值/弱化断言/删测试"

- **证据**：`scripts/gates/gates.py:298-307`（g10_tests 仅正则 `\b(it|test|describe)\.(skip|only)\b|xit|xdescribe|fit`），全仓 grep 无"期望值变更但实现未变""断言强度下降"检测脚本（本次检索无命中）。
- **影响**：真正危险的作弊手法（把 `toBe` 改 `toBeTruthy`、改期望值凑绿、删测试文件）门禁零覆盖，仅靠 QA 人工 `git diff`——而前端/后端自检时**没有这层**，等于默认放行。
- **补测建议**：新增 `assertion_strength_check.py`：对 PR diff 中测试文件的期望字面量/断言方法做强度比对，"实现文件未变而期望值变"直接判 P0 阻断；豁免需写明 Spec 依据 + 复审人。

---

## 三、维度 3：验收结论可信度

### 已查无发现（复验轮独立性）——逐批核验

- **复验真独立，不采信自检**：P2JWT 复验"去掉 coverage-check workaround、jwt 默认配置启动"（`outputs/p2jwt-acceptance/QA-REPORT.md:213-227`，证据目录随机后缀隔离栈 + `e2e_p2jwt_backend_recheck.py`）；C9 真实 CLI 攻击复跑（`:112-124`）；C3 把 `indexOf` 启发式升级为 ElementTree XML 解析器判据（`:187-190`）；C2 新 jar 独立起 platform 实例（`:174-189`）；C6 F-1 隔离栈 14/14（`:107-131`）。
- **fail 如实判**：P2D/P2JWT 初验 FAIL + P0 清单、C9 初验 P1×4 需返工、C3 P0×1 一票否决——均未迁就进度。
- 结论：复验机制健康，无"自检当复验"的证据。

### F-P1-4｜P2D 验收报告正文停在 FAIL，未合并复验结论，与证据目录状态矛盾

- **证据**：`outputs/p2d-acceptance/QA-REPORT.md:158-162` 裁决"不通过 FAIL、P0×2 未清（B-1/B-2）"；但实际 `outputs/p2d-acceptance/migration-e2e-console.log:18` 记 B-2 "now IMPORTS ... status=imported"（PASS）、`outputs/p2d-acceptance/migration-e2e-result.json` verdict=PASS、`outputs/p2d-acceptance/recheck-round/backend-e2e-result.json` verdict=PASS、`outputs/p2d-acceptance/recheck-round/migration-e2e-result.json` verdict=PASS。其余 5 个有复验的批次（C2/C3/C6/C9/P2JWT）报告正文均有"复验轮/最终裁决"合并章节，唯 P2D 没有。
- **影响**：P2D 的报告作为交付凭证与其他批次体例不一致；单看 QA-REPORT 会误判该批仍阻断（P0 未清），而证据已显示两 P0 修复复验通过。这是**验收结论可信度的文档一致性缺口**——不是把 FAIL 说成 PASS（方向保守），但会让下游对"到底交付了没有"产生歧义。
- **补测建议**：在 P2D QA-REPORT 末尾补写复验裁决章节，逐条登记 B-1/B-2/F-3a/F-3b 的修复证据与最终 verdict，签名落日期；不影响已发生的工程事实，只补齐凭证链。

### F-P2-4｜部分"未检查项"被计入 PASS 结论而理由不充分

- **证据**：`outputs/c5-acceptance/qa/QA-REPORT.md:14,57` 写裁决 PASS，但同段记 vitest "2652 passed / 3 skipped / **9 failed**"（TestTimeoutError，被归为"非 C5 存量文件负载抖动"）；`outputs/c2-acceptance/QA-REPORT.md:101` 记 review_coverage FAIL 25% 仍裁 PASS（理由是"未为刷指标写 evidence/"）。
- **影响**：C5 的 9 个红 + 3 个 skip 并存，在无 retry 的 CI 上会直接红；review_coverage 25% 说明四类证据（门禁/测试/对抗/用户确认）严重缺项。理由可能成立（负载抖动确属环境），但"归为非本批即放行"缺少 flaky 清单与重试证据支撑。
- **补测建议**：建立 flaky 用例清单（用例名 / 失败频次 / 归因 / 是否进入 retry），review_coverage 的缺项按"待补≠证据"纪律显式列出并在下批关闭。

---

## 四、维度 4：门禁有效性

### F-P1-5｜E08/E25/E26/E29 文件级 scope 导致"永远绿"——单关键词豁免整文件

- **证据**：`scripts/gates/gates_engineering.py`：
  - e08_route_auth `:463-479` — `if AUTH_TOKEN.search(txt): continue`（整个后端文件有任一鉴权字样即全跳过）
  - e25_webhook_signature `:946-959` — `if SIGN_VERIFY.search(txt): continue`（一个文件出现 `signature` 注释/枚举就跳过所有回调路由）
  - e26_oauth_state `:968-981` — `if STATE_TOKEN.search(txt): continue`
  - e29_rate_limit `:1052-1067` — `if RATE_LIMIT.search(txt): continue`
- **影响**：Spring 单 Controller 多端点是常态；同文件一个端点有限流，另一个登录端点就免检。这四个恰是 P0 级安全规则（无鉴权/回调伪造/OAuth 劫持/无限流），结构性假阴性比误报更危险——它让"P0 0/38 全过"的安全承诺打折。C3 报告已把 E29 的 42 处命中全判误报（`:126-139`），但那是**误报方向**；本条是**漏报方向**，尚无证据表明被察觉。
- **补测建议**：改为函数/端点级作用域——对每个 `SERVER_ROUTE_HANDLER` 命中，只在其后 N 行（或同一方法体）内找守护调用；跨文件委派需 `_delegated_*` 白名单（E33 已有此模式可复用）。

### F-P1-6｜E 系规则治理缺自测联动，"永远绿"规则可被无声回退

- **证据**：`scripts/gates/eng_selftest.py` 存在、`scripts/gates/test_engineering_e33_e38.py` 只覆盖 E33–E38（本次检索）；E08/E25/E26/E29 无"假阴性夹具"自测。E29/E25 虽已治理（`gates_engineering.py:1038-1049` 注释记录了初版误判修复），但治理的正确性未被测试锁定。
- **影响**：治理后的正则/作用域若被后续改动回退（例如把 `SERVER_ROUTE_HANDLER` 条件删掉），门禁会在无人察觉下重新变"永远绿"或重新爆发误报。
- **补测建议**：为 E01–E38 每条补"正例必须命中 + 反例必须不命中"的 selftest 夹具；对 E25/E26/E29 特别加"同文件一端点有守护一端点无守护 → 必须命中后者"的假阴性用例，并入 `gates_selftest.py` 的 CI 步骤。

### F-P2-5｜E29/E34 长期误报，靠人工逐条裁决消耗门禁信任

- **证据**：`outputs/c3-acceptance/QA-REPORT.md:126-139`（E29 42 处全判误报，命中在 DDL/常量/工具类/前端 api client；E34 6 处 offset 分页判"规则倾向游标与契约冲突"）、`outputs/c2-acceptance/QA-REPORT.md:103-106`（3 处 E04/E10 P1 误报逐条说明）。
- **影响**：E34 规则与本项目明签契约（offset 分页 `{items,total,page,limit,hasMore}`）永久冲突，每次全量扫描都产出 P1 噪音；"P1 命中数"因此在批次间不可比，削弱门禁作为质量信号的价值。
- **补测建议**：E34 增加 offset+hasMore 白名单（识别 `hasMore|total` 同现即判合规）；E29 的治理回归固化进 selftest（与 F-P1-6 合并做）；误报裁决写入 `waiver_check.py` 的带 owner/复审日期清单，而非每批重写。

### F-P2-6｜G 系列门禁契约错配 + 存量红，形成破窗效应

- **证据**：`outputs/c9-acceptance/C9-ACCEPTANCE-REPORT.md:39`（G08 图标库门禁白名单是 RemixIcon，项目契约锁 lucide-react——门禁/契约错配）、`outputs/c6-acceptance/QA-REPORT.md:79`（O3：G02 599 / G03 123 / G06 3 / G07 81 全存量，C6 delta 0）、C7/C9 均记"G 系列 5~6/20 通过"。
- **影响**：门禁长期仅 1/4 通过，新增违规淹没在数百处存量红里，实际失去阻断作用；G08 错配会让合规的 lucide 图标永远报违规，逆向逼迫开发者忽视门禁输出。
- **补测建议**：G08 白名单对齐契约（lucide-react）；G02/G03/G06/G07 存量建立带 owner + 复审日期的豁免清单（waiver_check.py 已具备机制），使"非豁免即失败"可被执行。

---

## 五、维度 5：回归策略

### F-P1-7｜无 CI 配置——2716 前端 + 298 后端测试全靠手工跑

- **证据**：本次 `find D:/Projects/dimlu-ai/.github -type f` 无结果（无 `.github/workflows`）；各批 QA 报告均为手工命令（如 `outputs/c6-acceptance/QA-REPORT.md:90-98`）。`package.json:6-15` 仅有本地 scripts，无 CI 触发。
- **影响**：证据可复跑性依赖人和某台机器某时刻的手工快照；PR 合入前无强制门禁。"回归四件套全绿"是历史报告里的静态快照，不是每次变更的活门槛。
- **补测建议**：建 GitHub Actions / CNB CI：PR 触发 `mvn -o test`（dimlu-core）+ `npm run test` + `npm run build` + `gates_engineering.py --min-sev P0` + `gates.py` 关键子集；把 QA 已固化的隔离栈 E2E 作为 nightly job。

### F-P1-8｜vitest 稳定性债务：15s 超时、4 worker、无 retry，且已知 CPU 争用会假失败

- **证据**：`vite.config.ts:54-66`（`pool: vmThreads`、`maxWorkers: 4`、`testTimeout: 15000`，注释原文："Heavy App-render suites take 6-8s when dev servers and MCP hosts share the machine; keep the default above 5s so CPU contention does not flip them into false failures"）；`outputs/c5-acceptance/qa/QA-REPORT.md:14,57`（9 failed 超时，自述"重跑失败数漂移 4→9"）；`outputs/c3-acceptance/QA-REPORT.md:43`（首跑 form-panel 15s 超时，单文件复跑 4/4 过）；`outputs/p2d-acceptance/recheck-round/form-panel-solo.log`。
- **影响**：同一套测试在不同负载下 0 fail ↔ 9 fail 漂移；CI 无 retry 时红绿随机，长期会导致"红灯疲劳"或干脆跳过前端测试。配置注释本身承认这是已知债务，但无 retry/隔离测试集的工程措施。
- **补测建议**：CI 加 `retry: 1`（仅对 flaky 白名单用例），把 form-panel/project-storage-app 等重用例拆小或降低同帧并发；建立 flaky 清单与阈值（如单用例失败率 >5% 必须修）。

### F-P2-7｜测试规模持续膨胀，但无运行时间预算门禁

- **证据**：各批计数递增——后端 64→298、前端 2500→2716、文件 181→209（`outputs/p2d-acceptance/QA-REPORT.md:16` → `outputs/c6-acceptance/QA-REPORT.md:14,95`）；`outputs/c3-acceptance/QA-REPORT.md:35` 实测 vitest 274s；`outputs/c6-acceptance/QA-REPORT.md:14` 209 文件。
- **影响**：与 F-P1-7/F-P1-8 叠加——测试越慢越不稳定，CI 可执行性随时间恶化。
- **补测建议**：设 CI 时长预算（前端全量 < 10min、后端 < 5min）进 `verify.py`；对新增测试文件数/断言数做漂移监控，异常增长要求说明。

---

## 六、覆盖四态（评审协议必填）

| 检查域 | 状态 | 说明 |
|---|---|---|
| 10 批验收报告逐份审阅 + 五维度取证 | 已检查 | 报告 1506 行全读；关键证据 JSON/log 定点核验 |
| skip 归属（git HEAD 核实） | 已检查：无问题 | 3 处 skip 均为 HEAD 存量（2+1），Java 零 skip |
| 复验轮独立性 | 已检查：无问题 | P2JWT/C2/C3/C6/C9 均有独立复验证据，见 §三 |
| P2D 复验与报告正文一致性 | 已检查：发现未解决 | F-P1-4 |
| 门禁 E08/E25/E26/E29 作用域 | 已检查：发现未解决 | F-P1-5（源码逐行核验） |
| G10 反作弊检测面 | 已检查：发现未解决 | F-P2-3 |
| CI 配置存在性 | 已检查：发现未解决 | F-P1-7（无 .github） |
| 浏览器界面多角色走查（老手/新手/无障碍/找茬/手机） | **未检查** | 本评审为质量体系评审，非界面验收；界面角色走查已在 C4/C6/C9 批次报告内各自声明（C4 §七、C6 §6、C9 §六），此处不重复；仅从"找茬"视角审视测试体系与门禁本身 |
| 真实变异执行（mutant 杀死率） | **未检查** | 只读纪律 + 不重跑全量；依据"从未执行"的证据判 F-P1-2，但未亲自跑变异 |
| 全量测试复跑 | **未检查** | 按 team-lead 纪律"不重跑全量测试"；所有数字采信历史报告证据，并交叉核对多批一致性 |

---

## 七、给主理人的一句话结论

交付功能面：10 批产品 P0 已全部独立复验关闭，**可交付**；测试体系面：8 条 P1 系统性缺口（真库覆盖、门禁假阴性、无 CI、flaky、反作弊字面量化），判**需返工**。建议按 Top3 顺序先补"真库 E2E 进 CI"与"E 系端点级作用域"，这两项做完，"回归全绿"才重新是可信信号。

—— 严过关（mvp-dev-expert-team-qa），2026-12-19
