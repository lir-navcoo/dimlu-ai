# P3-E 独立验收报告（QA 严过关）

- 日期：2026-12-13
- 验收人：测试工程师 严过关（mvp-dev-expert-team-qa）
- 被验：`docs/specs/P3-SPEC-NODECOMPILE.md`（契约锁定版）+ ADR-0009；P3-B 后端 / P3-C dimlu-compiler / P3-D 运维编排
- 隔离栈：compose project `p3qa`（postgres:16.16 / redis:7.4.12 / rustfs:1.0.7 / dimlu-compiler:0.1.0 容器）+ 宿主机 JDK 21 Java JAR（node 模式），一次性资源已全部清理（含镜像、卷、网络、QA 临时文件）
- 纪律遵守：未改任何源码/契约/门禁；未 git 提交；未碰生产；QA 一次性文件（dimlu-core/.env、docker-compose.qa-override.yml）已删除

---

## 裁决：PASS —— 可交付

P0 = 0。九大必验项全过，四件套回归全绿。发现项均为 P1/P2/P3 且不阻断（逐条裁决见下）。

## 必验项逐项结果

| # | 必验项 | 结果 | 证据 |
|---|---|---|---|
| 1 | structural 逐字节回归 | **PASS** | `mvn -o test` 146/146 含 `StructuralGoldenRegressionTest` 3/3（七字段字面量封存 P1 基线 b1ba824）；mvn 运行无任何新 env（默认 structural）。佐证：node 模式发布链 schemaHash=`d1f255…be09` 与 P1 golden 基线**逐字一致**（两模式 ir 同构实证） |
| 2 | node 模式全链 + 发布链路深度校验生效 | **PASS** | 4 容器 healthy；`COMPILER_PROBE {"ok":true,...,"attempt":1}`；合法 page-one 冻结 `deep-pass`/`node-0.1.0` → release → pointer → bundle 成功；语义损坏文档冻结 422 `VALIDATION_FAILED`，issues 与 TS 权威逐字全等（`crosscheck/api-corrupt-422.txt` vs `crosscheck/ts-corrupt.json`） |
| 3 | 降级三连 fail-closed 实证 | **PASS** | 停 compiler → 草稿保存 200（读取/bundle 亦 200）→ 冻结 503 `COMPILE_GATE_UNAVAILABLE`（data:{}，固定文案）→ 发布 503 → 期间 revision 表行数不变（未落库）→ 重启 compiler → 冻结 `deep-pass` → 发布 releaseNo=2 成功。无自动重试：每请求仅 1 条 fail-closed 日志（2 请求 = 2 条，按 requestId 对应） |
| 4 | golden 对拍独立复核 | **PASS** | dimlu-compiler `npm test` 58/58（node:test）；**独立对拍 46/46 全等**（`crosscheck/crosscheck-run.mjs`：左=运行中容器 HTTP 全链，右=主仓 `packages/schema/validate.ts`+`src/materials.tsx` registry 生产路径直调，绕开测试 harness）——生产路径归属实证成立 |
| 5 | 白名单拒绝 | **PASS** | mock compiler compile 返回 `node-0.2.0`（白名单外，health 放行启动）→ 冻结 503，Java 日志 `reason=response.compilerVersion not in whitelist`（`whitelist-503.txt`、`java-whitelist.log`） |
| 6 | 超时无自动重试 | **PASS** | mock 挂起 8s > 3s 读超时 → 3.05s 返回 503，日志 `reason=timeout after 3000ms`；mock 收到**恰好 1 次** compile 请求（`mock-slow.log`） |
| 7 | 前端零 diff | **PASS** | `git diff --stat -- src packages public` 与 `git status --short -- src packages public` 均为空（验收首尾各测一次） |
| 8 | 回归四件套 | **PASS** | mvn 146/146 ✅ · dimlu-compiler 58/58 ✅ · vitest **2528 passed / 3 skipped**（184 文件，exit 0）✅ · `npm run build` exit 0 ✅ · `gates_engineering.py --min-sev P0` exit 0「38 条全过」（全量 P0 0 · P1 43 存量，见裁决 5）✅ |
| 9 | AC-02/AC-03 附加实证 | **PASS** | AC-03 反向：compiler 停机启动 → exit 1 + `COMPILER_PROBE {"ok":false,"expected":…,"actual":"connect/io failure"}`（`java-ac03-probe-down.log`）；AC-02：mode=bogus → exit 1 指名 `dimlu.compile.mode`；node 缺 URL → exit 1 指名必填（`java-ac02-*.log`） |

## AC-07/AC-10/AC-13 落库与边界佐证
- revision/release 行：`gate_result=deep-pass`、`compiler_version=node-0.1.0`、`ir_format=application-schema@0.1`（psql 直查）。
- bundle 独立重算：`sha256(canonical(bundle.ir)) == bundle.schemaHash == d1f255…be09`（`degrade-5-recovered-release.txt` 同链路）。
- AC-13：compose 主文件 dimlu-compiler **无 ports**；QA 期间仅以 override 开 127.0.0.1 回环（compose 注释明示的联调用法）；healthcheck 用 `/internal/compile/health`（不真编译）；`mem_limit=157286400`（150MB）。

## 发现项（不阻断，逐条裁决）

| # | 级别 | 发现 | 裁决 |
|---|---|---|---|
| 1 | **P1（契约字面偏差）** | `dimlu-compiler/src/compile.ts:4` import 整个 `src/materials.tsx`（含 React/`react-runtime` 渲染器聚合），非 §5.4 字面要求的「只 import extendedContracts」；Dockerfile 注释自登记为「§9 已知坑 1 既定代价：只加载不渲染」 | 功能上成立：node 服务与编辑器用**同一个 registry 对象**（`src/editor/*` 亦 import `./materials`），语义权威零漂移——46/46 独立对拍全等即实证。且 §5.4 允许的替代路径（在 src/materials/ 搬移拆 contract-only 模块）会违反 §10「前端零 diff」契约，两契约存在张力。**裁决：登记，建议后续批次回 P3-SPEC §5.4 补签说明或做搬移**；不阻断本批交付 |
| 2 | **P1（流程缺陷）** | 交付时 `dimlu-core/target/dimlu-core.jar` 为**旧包**（03:52 构建，不含任何 P3 类）——后端只跑了 `mvn test` 未重新 `package`。QA 初次实机验证时 node 模式探测完全不生效（无 COMPILER_PROBE、compiler 停机照常启动） | 非代码缺陷，交付物 stale。QA 已重新 `mvn -o package -DskipTests` 后全链重验（本报告全部实测基于新包）。**裁决：要求后端批次今后交付声明中注明 jar 重建**；已修（QA 重打包），复检通过 |
| 3 | **P2（文档与契约不一致）** | `docs/deployment.md §5` 与 `dimlu-core/.env.example` 列出可选 env `DIMLU_P3_COMPILER_CONNECT_TIMEOUT_MS/READ_TIMEOUT_MS`，但 P3-SPEC §15.2 明确「超时不设 env 口」（application.yml 写死 1000/3000，DimluProperties 不读这两个名）——运维照文档设置会静默无效 | 不阻断（默认值正确、契约固定值生效）。**建议运维改文档为「固定值，无 env 口」**，属 docs 侧一行修正 |
| 4 | P3（代码卫生） | `ReleaseService.java` diff 引入重复 import `BundleCache`（合法但冗余） | 登记，随手修级别 |
| 5 | P1 存量（非本批） | gates_engineering 全量 P1 43 处（E04×4/E06×12/E10×8/E32×10 等），全部位于**前端 src/tests 与 dimlu-core 存量代码**（`ReleaseService:132` E04 为存量多写模式，P3 diff 仅改守卫；P3 触碰面命中 0） | **裁决：存量登记 backlog，不阻断**；与主理人复核口径「门禁 0/38」= P0 零命中一致 |
| 6 | P2（测试稳定性） | vitest 首跑 `tests/form-panel.test.tsx` 1 例 15s 超时（当时与本机 docker build/mvn 并发高负载） | 单文件复跑 4/4 过；全量复跑 **2528/2528 exit 0**。**裁决：环境性超时，非回归** |

## 复验入口（固化脚本）
- `mock-compiler.mjs <port> whitelist|slow|ok` — 白名单/超时 mock（用法见文件头注释）
- `crosscheck/make-corrupt.mjs` → 造语义损坏文档（悬空 state + 不可编译表达式）
- `crosscheck/ts-reference.mjs <doc.json>` — TS 生产路径权威诊断（cwd=dimlu-compiler 运行）
- `crosscheck/dump-golden.mjs` + `crosscheck-run.mjs` — 46 条全量独立对拍
- `e2e-node-mode.sh` — node 模式全链（建 app/存草稿/冻结）
- 日志证据：`mvn-test.log`、`compiler-test.log`、`vitest-rerun.log`、`npm-build.log`、`gates-p0.log`、`gates-engineering.log`、`docker-build.log`、`java-*.log`、`degrade-*.txt`、`whitelist-503.txt`、`timeout-503.txt`、`mock-*.log`

## 上线建议
**通过 —— 可交付。** 生产就绪自评（7 维取最低）：测试+回归 Gold（四件套全绿+逐字节 golden）、契约 Gold（AC 逐条实证+对拍全等）、安全 Silver+（P0 门禁零命中、白名单/越权面未见新增）、性能 Silver（编译 3.05s 超时预算实测收敛）、可观测 Silver+（COMPILER_PROBE/fail-closed 日志结构化）、发布安全 Silver+（fail-closed 实证+幂等重放正常）、无障碍 Bronze（本批无 UI 变更，N/A 移交原批次）。发现项 #1/#3 建议进下批次闭环。
