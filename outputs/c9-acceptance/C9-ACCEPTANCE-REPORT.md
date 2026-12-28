# C9 扩展机制独立验收报告（QA 严过关）

- 日期：2026-12-15
- 验收人：测试工程师 严过关（新鲜视角，不采信前端自检；全部结论带独立复跑证据）
- 契约：`docs/specs/P4-SPEC-EXTENSIBILITY.md`（已锁定）+ ADR-0012/0013/0014
- 证据目录：`outputs/c9-acceptance/`（gates-full.txt / gates-eng-p0.txt / gates-eng-full.txt / spec-check.txt / build.log / compiler-test.log / attack-descriptor.txt / attack-source.txt / attack-collect.txt / attack-tamper.txt）

---

## 一、裁决

**不通过（需返工）— P0 = 0，P1 = 4（F-1..F-4）**

依据四档判据：无 P0，但 P1 ≥ 3 → 需返工后复检。四个 P1 中 F-1、F-2 直接对应验收条目 AC-EX-03 / AC-EX-05 的证据缺口；F-3、F-4 是闸门一（编译期 policy）的可复现绕过。修完复检通过前，不签「C9 交付完成」。

P0 判定过程（不是「应该没问题」）：
- `grep -rP '[\x{1F300}-\x{1FAFF}\x{2600}-\x{27BF}]' src/`（tsx/ts/js/html）→ **0 命中**；packages/extension-sdk + extension-cli + templates + src/materials → **0 命中**（emoji 0 处）
- 紫粉渐变 → 0 命中；AI 模板味（Welcome to / Lorem ipsum / Sign up today）→ 0 命中
- `gates_engineering.py --min-sev P0` → **P0 0/38**（证据 gates-eng-p0.txt）
- 注入/越权/硬编码密钥/无鉴权类 E 门禁全 PASS；扩展链无新增端点、无凭据读取面（SDK 导出面实测不含 fetch/token/tenant）

---

## 二、回归四件套（全部实测）

| 项 | 结果 | 证据 |
|---|---|---|
| vitest 全量 | **2573 passed / 3 skipped**（189 文件）| 后台实跑 159s；3 个 skip 均为存量（data-definition-authoring ×2、project-storage-acceptance ×1，C9 未触碰这三个文件）|
| npm run build | exit 0（tsc --noEmit + vite build）| build.log |
| gates.py 全量 | 6/20 通过；**FAIL 项全部为存量，C9 新增文件零命中**（逐条核对 hit 文件清单：无 packages/extension-sdk、extension-cli、templates、tests/extension-*）| gates-full.txt |
| gates_engineering.py | P0 0/38；P1 命中中 **C9 文件仅 1 处**：`packages/extension-cli/src/commands.ts:117` E20（preview 默认 host 127.0.0.1:5173）| gates-eng-full.txt |
| dimlu-compiler sidecar | **58/58 pass** | compiler-test.log |
| spec_check.py | exit=1：AC-01..26 全 OK；FAIL 为「P1 AC 未知编号 AC-27..31」——**存量问题**（P1-SPEC 与检查器注册表不一致），且该检查器**不覆盖 AC-EX-\***（C9 批次 AC 未注册），不能作为 C9 证据；AC-EX 逐条以本报告第三节实测为准 | spec-check.txt |

E20 裁决：preview 默认宿主地址 127.0.0.1:5173 是契约 §7.2 明文规定值（「挂载到宿主 dev server（127.0.0.1）」），且可由第二参数覆盖，非调试残留——判定为符合契约的误报，不要求修改。

存量基线如实登记（均非 C9 引入，逐条核对 hit 文件）：
- G01 emoji 20 处：全在 tests/（😀 作节点名规范化测试数据，非 UI 功能图标）——不适用 P0「emoji 作图标」规则，判为误报；UI 源码 emoji 独立扫描为 0
- G08 图标库 47 处：门禁白名单是 remixicon，项目契约锁定 lucide-react——存量门禁/契约错配，建议另开工单对齐门禁白名单（不改源码前提下）
- G10 3 处 it.skip：存量文件，非 C9
- G02 硬编码色 584 / G03 行数 119 / G07 圆角 72 / G09 portal 34 / G12 孤儿 1 / G13 z-index 20 / G17 字号 / G18 h-screen / G19 兼容风险 15：全为存量

反作弊核查：
- git status：仅 `M packages/schema/validate.ts`、`M src/materials/index.ts` 两个被改 tracked 文件；**零既有测试文件被修改/删除**，5 个新测试文件纯新增
- 断言强度：新增断言均为期望值来自契约（E-EXT 码、hash、退出码、引用同一性 `toBe(builtin.materials)`），无「断言实现输出」型硬编码
- 框架配置：package.json scripts 未动

---

## 三、逐项验收（AC-EX-01..11）

| AC | 结论 | 独立证据 |
|---|---|---|
| 01 构建期注册/产物 ReactMaterials | ✅ | collect 攻击矩阵 E「正常接纳」materials=[builtin, 扩展]；产物类型不变 |
| 02 schema 签发 + dimlu:extensions 位 + schemaVersion 不动 | ✅ | extension.v0.1.json draft-07 实读；withExtensionDeclaration 实测不动顶层字段（矩阵 M）|
| 03 声明进 bundle 被签名覆盖 / JS 不进 JSON | ⚠️ | 九字段与验签边界零改动（contract 测试锁定 release.ts 源文本）；**但声明→bundle 的宿主侧装配无消费者、无端到端测试** → F-1 |
| 04 同源静态 + codeHash 运行时比对 | ✅ | 实测篡改产物 → `hash_mismatch`，detail 含期望/实际且不降级 builtin（attack-tamper.txt）；URL=/assets/extensions/<hash>.js 非远程 |
| 05 E-EXT-01..11 生效、指名文件/行/字段 | ⚠️ | 10/11 规则实测拦截且行号精确（多行样例 `src/illegal.tsx:3:E-EXT-01`）；E-EXT-02 有可复现绕过 → F-3/F-4；CLI 侧 E-EXT-08 缺上下文 → F-2 |
| 06 图标统一 lucide | ✅ | @heroicons/react-icons/emoji 攻击样例均被 E-EXT-09 拦截；宿主侧 G08 为存量门禁错配 |
| 07 不直连 API/不读凭据 | ⚠️ | fetch/XHR/WS/EventSource/axios/api-client/`/api/v1/*` 字符串均拦；`process.env.*` 代码表达式不拦 → F-4；data.mode 零耦合（contract 测试）|
| 08 SDK/CLI/模板/文档 | ✅ | SDK 导出面无网络/凭据入口（实测 index.ts + contract 测试）；CLI 四命令实测退出码 init=0/validate=0/1/build=0/preview=0/1/init 拒绝覆盖=1；material-starter 骨架实跑通过；extension-guide.md 与实现一致且 §8 诚实标注 T2 未实现 |
| 09 兼容矩阵编译期校验 | ✅ | hostRange 漂移/sdkVersion 漂移/latest/*/isCompatibleLine 全实测拒绝并指名两个版本 |
| 10 sandboxed + data 能力拒绝 | ✅ | E-EXT-10/E-EXT-05 实测拦截；sandboxed 无实现（源码检索仅 policy 拒绝与枚举位）|
| 11 builtin 29 逐字节不变 | ✅ | contract 测试逐字节锁定 29 行块；fast path 引用同一性实测 `materials===builtin.materials`（矩阵 A）；2573 测试零回归；渲染链零改造 |

---

## 四、P1 发现项（返工清单）

**F-1｜声明→bundle 装配链缺宿主侧消费者（P1，对应 AC-EX-03）**
- `src/materials/index.ts` 导出的 `extensionDeclaration` 全仓**零消费者**（仅定义处出现）
- allowlist 重写机制：N-3 写「宿主安装扩展时由构建流程重写此文件」，但该构建流程**不存在**（vite.config.ts / scripts/export-artifacts.ts 均无）；当前唯一装扩展途径是手改 generated 文件
- `withExtensionDeclaration` 只有单测，无「声明真的落进编译 bundle ir」的端到端证据
- 影响机制本身（collect/policy/loader）闭合，未装扩展场景零影响；但按能力缝三角（定义✓/实现△/消费者✗），装配器要么补实现+补 E2E，要么在 N-3/文档明确标注「装配器本批未实现」——不得留「由构建流程重写」的既成事实措辞

**F-2｜CLI validate 对 E-EXT-08 给假绿（P1，对应 AC-EX-05）**
- `commands.ts` validateCommand 调 `checkExtensionPackage` 时未传 `knownTypes/knownIds`
- 实测：物料 type 改为 `ui.container`（builtin）→ `dimlu-ext validate` **exit 0**（attack-descriptor.txt `t-collide`）；要到宿主 collectExtensions 阶段才报
- 影响：扩展作者在编译期门禁拿到假绿，违背 E-EXT-08「编译期 issue 指名 type」与「大声失败」纪律。修复：CLI 传 builtin 29 type 清单

**F-3｜E-EXT-02 点前缀形式绕过（P1，可复现）**
- 实测通过：`new window.XMLHttpRequest()`、`navigator.sendBeacon('/telemetry')`（exit 0）
- 已覆盖：裸 `fetch`、`window.fetch`、裸 XHR/WS/EventSource、storage（标识符匹配）、`document.cookie`
- 根因：`NETWORK_CALLS` 正则只对 fetch 有 `(window|globalThis)\.` 交替，XHR/WS/ES/sendBeacon 无；同族隐患 `document['cookie']`（ElementAccess）未检
- 修复：对 callee/ctor 取尾段标识符匹配（与 eval 的 `endsWith('.eval')` 同法）

**F-4｜`process.env.*` 密钥读取不被拦截（P1，对应 §8.2）**
- 实测：`export const key = process.env.DIMLU_API_KEY;` → validate exit 0
- 根因：SECRET_TEXT 只对 `ts.isStringLiteral` 生效，`process.env.` 代码表达式从不经过该检查
- 契约 §8.2 明文「不读环境变量中的密钥」。修复：对 `process.env` PropertyAccess 增加 AST 判定

## 五、P2/P3 登记

- F-5（P2）：license 采用 fail-closed 白名单（10 项），比契约「合法 SPDX 且非 GPL 家族」更严——`EPL-2.0` 等合法 SPDX 也会被拒。方向安全（收紧），但属契约外收紧，请架构师确认后写入实现注记
- F-6（P3）：Descriptor 类 issue 的 `line` 恒为 0（字段名在 message 内）；源码类 issue 行号精确。与「文件:行:字段」格式基本一致，建议 schema 类 issue 补 JSON 行号

## 六、角色视角覆盖（评审四态）

- 老手扩展作者：init→validate→build 全链实测顺畅，诊断格式 file:line:rule 清晰 ✅；但 F-2 的假绿会误导老手
- 新手：模板自带 README + guide，骨架开箱 validate 通过 ✅
- 找茬（本报告主体）：F-1..F-4 均为找茬视角产出
- 未检查项及原因：Lighthouse/性能预算未跑（C9 未装扩展时零新增运行时代码，首屏 JS 预算不受影响——此为代码级推断，非实测，如需实测请指示）；浏览器多断点视觉验收未做（C9 无 UI 变更，29 builtin 渲染链零改造 + demo 行为零变化由 2573 测试与 fast path 引用同一性保证）

## 七、回归集沉淀建议

修复后应沉淀回归用例：①F-3 的 window.XMLHttpRequest/sendBeacon 绕过样例；②F-4 的 process.env 样例；③F-2 的 builtin 碰撞经 CLI validate 必须非零退出；④声明进 bundle ir 的端到端断言。

—— 严过关，2026-12-15

---

# 复检裁决（第二轮，2026-12-15，严过关）

针对首轮 P1×4 的定向复检全部通过，抽检项未发现回归。**verdict：PASS，可交付。**

## 复检范围与结果

| 项 | 复检方法（QA 独立执行） | 结果 |
|---|---|---|
| F-3 点前缀绕过 | 真实 CLI 攻击复跑：`new window.XMLHttpRequest()` / `navigator.sendBeacon()` / `document["cookie"]`（括号形式）/ 附加 `new globalThis.WebSocket()` | 全部 **exit 1**，分别报 E-EXT-02/E-EXT-02/E-EXT-03/E-EXT-02，均带 `src/illegal.tsx:行` 定位（recheck 证据）|
| F-4 process.env | `export const key = process.env.DIMLU_API_KEY;` 经 CLI validate | **exit 1**，`E-EXT-02 禁读取环境变量密钥（§8.2）` |
| F-2 CLI 假绿 | type 改为 `ui.container`（builtin）经 `dimlu-ext validate` | **exit 1**，`E-EXT-08 /materials/0: 物料 type ui.container 与已注册物料碰撞`——CLI 阶段拦截（commands.ts:82 `knownTypes=[...BUILTIN_MATERIAL_TYPES]` 在位）；干净模板包仍 exit 0（无误伤）|
| F-1 装配链 | 独立脚本（非前端测试）走 `assembleApplication(exampleApplication) → compileApplication`：ir 含声明 id/codeHash、plan.schema 冻结、产物无 'function'、缺失引用抛 ExtensionCollectError；另确认前端新增 `tests/extension-assembly.test.ts` 覆盖同链 | **2/2 过**（含与 `validateApplication` 零 issue 断言）|
| F-5 裁决同步 | Spec §17 新增 N-6：架构师 2026-12-15 裁定 fail-closed 白名单保持不扩（EPL-2.0 不入列，从严不违契约）；实现 SPDX_ALLOW 10 项与裁决一致；N-3 已改写指向 `assembly.ts` 真实消费者、N-5 记录 BUILTIN_MATERIAL_TYPES 防漂移（contract 测试从 index.ts 提取 29 键比对） | **一致** |

## 抽检原 PASS 项（确认返工未破坏）

- builtin fast path 引用同一性：`materials===builtin.materials` 实测 ✓
- codeHash 篡改：`verifyExtensionHash` → hash_mismatch、期望/实际齐全 ✓
- 全量回归：vitest **2579 passed / 3 skipped**（190 文件，exit 0；净增 6 测试均为复检相关）｜build exit 0
- 门禁双套复跑：gates_engineering P0 **0/38**（rework 文件零新增 P1，E20 commands.ts:121 与首轮同一处、同一裁决）；gates.py 各 FAIL 计数与首轮基线逐条相同（无新增命中）
- 反作弊：新增测试均为断言增强（期望值来自契约），无 skip/断言弱化；spec §17 N-4 记录与实测一致

## 交付结论

首轮 4 项 P1 全部修复并有防漂移锁定（contract 测试锁 BUILTIN_MATERIAL_TYPES、N-6 裁决入注记）。P0 = 0，P1 = 0（工程门禁余下 P1 命中均为存量文件 + commands.ts E20 已裁决为契约规定值误报）。**C9 扩展机制 verdict = PASS，可交付。**

—— 严过关，2026-12-15（复检）
