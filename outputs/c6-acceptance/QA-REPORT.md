# C6 数据后台 独立验收报告（QA 严过关）

- 日期：2026-12-18（实测 2026-12-17 深夜～18 凌晨）
- 验收人：测试工程师 严过关（mvp-dev-expert-team-qa，新鲜视角独立复验，不采信前后端自检）
- 契约：`docs/specs/P4-SPEC-CONSOLE.md`（锁定，四项登记全兑 + #43 服务端导出）+ ADR-0019（已接受）
- 方法：静态审计（源码/契约/门禁）+ 真库隔离栈 API 级全链实测（101 项断言）+ openapi 机读校验（36 项）+ 浏览器级走查（部分完成，见 §6 未检查项）+ 回归四件套复跑

## 1. 裁决

**通过（PASS，附 1 项 P1 缺陷需修复后交付）——P0 = 0，无阻断项。**

- P1 = 1：`#23 sort 数字字段按文本排序`（见 §4 F-1）——C2 存量实现，C6 数据行页把 sort 变成用户可见面后真实暴露。**按 P1 纪律：修完才能交付**（或由主理人裁决：C2 契约未定义数字排序语义，可登记为已知限制延后修，需回 P4-SPEC-DATA 补签）。
- P2/P3 观察项 3 条（§5 O1–O3），均不阻塞。
- 回归四件套全绿：mvn 298/298 · vitest 2716/0 fail · build EXIT=0 双 chunk 预算达标 · 工程门禁 38 条 P0 0 / P1 0 / 命中 0。

## 2. AC-CN-01..21 逐项（证据均为本次独立实测）

| AC | 判定 | 关键证据（本次实测） |
|---|---|---|
| 01 后端增量收敛 #43 | PASS | openapi 机读校验 36/36（`outputs/c6-acceptance/oa-check-result.json`，PyYAML 解析 30 paths）；git diff 后端仅 data 域 +1 端点/错误码/权限点；package.json diff 仅 build 脚本 +1（零新依赖）；RoleAuthorizer 19 权限点登记 + DATA_EXPORT EnumSet(ADMIN,EDITOR)；ErrorCode.EXPORT_LIMIT_EXCEEDED(422) |
| 02 console 独立 chunk | PASS | vite `advancedChunks` admin-console 组；`npm run build` EXIT=0，**admin-console 18.6KB(gz) / 250KB 上限**、flow-editor 175.3KB(gz) / 250KB；`dist/index.html` modulepreload 链无 admin-console（首屏 180KB 预算链零感知） |
| 03 零依赖/图标/行数 | PASS | admin-console 26 文件全部 ≤300 行（最大 RowsPage.tsx 298）；`grep -rP '[\x{1F300}-\x{1F9FF}...]' src/admin-console/` 零命中；AI 模板味扫描零命中；图标仅 lucide-react |
| 04 viewer 只读 | PASS | 实测 viewer 建行 403 `FORBIDDEN{data:write}`；静态核 RowsPage.tsx `useViewerReadOnly()` 写入口隐藏 + ForbiddenNotice 兜底（复用既有 hooks，无新判定机制） |
| 05 409 二选一弹层 | PASS | 实测过期 If-Match 409 `{code:REVISION_CONFLICT,data:{currentVersion:1}}` + 正确 If-Match 200 version 递增 + ETag v2；静态核 `shared/ConflictDialog.tsx` 覆盖/让步二选一、无自动重试无静默覆盖、焦点管理与共编弹层同款 |
| 06 筛选 400 issues | PASS | 实测 `filter=nosuch:eq:1` 400 + issues、`amount:contains:x`（操作符-类型不匹配）400，不静默忽略 |
| 07 total 头核对 | PASS | 实测 X-Dimlu-Export-Total=3 与 CSV 实际行数一致；静态核 `data/exportCsv.ts` `countCsvRows` RFC4180 感知行数 + 不一致提示重试（AC-CN-07 前端落法在位） |
| 08 防自利升级 | PASS | 实测：租户级 editor 访问 #35 403；**app 级 admin（租户级 editor + membership admin）成员列表仍 403**（user:manage 租户级判定，前端不做第二套判定的服务端锚）；viewer PUT 成员 403 |
| 09 凭据写后不可读回 | PASS | 实测明文凭据创建响应/连接列表**零泄漏**（grep 明文值/env 值零命中）；credentialSource=encrypted/env 徽标实测；静态核 ConnectionFormDialog「保存后不可查看」固定文案 |
| 10 测试 reason 分类 | PASS | 实测 #42 ok:true+latencyMs / ok:false+reason（unreachable 场景），reason 文案不含 host/凭据 |
| 11 A-2 过渡期口径 | PASS | 实测失败 run `state=running`（不伪造 failed）+ 步骤明细含失败证据；静态核 `RunDetailDialog.tsx` `hasFailedStepEvidence`（fail/deadletter/error 投影 → 「运行中（含失败步骤明细）」），无状态伪造逻辑 |
| 12 env 模式降级 | PASS | 实测 env 模式：数据行/导出/连接/查询全 404（guard，不指名端点存在性）；成员端点 200 = RBAC D6「env 全权限直通」例外（见观察项 O1）；静态核 `shared/Notice.tsx` 404 → 「数据管理面需要 jwt 用户态」显式提示，不渲染假空表 |
| 13 草稿模型不出现 | PASS | 实测草稿 app（含同名 orders 模型未发布）写入 422 DATA_QUERY_INVALID、导出拒绝；静态核 `useReleaseDeclarations` 只读 active release bundle（#7/#8 链），无草稿假入口 |
| 14 成员页无本地副本 | PASS | admin-console 全目录 grep localStorage/sessionStorage **零命中**；成员列表全部来自 #35 请求态；权限显隐只消费 useAuthRole |
| 15 手动触发异步入队 | PASS | 实测 #28 202 + runId（editor）；viewer 403（flow:run editor+）；静态核 runs 页「已入队」提示，无进度假象 |
| 16 平台段不变 | PASS | routes.ts `/admin/**` 8 条占位路由 shell=notFound 逐字节未动；appAdmin 段新增 6 条 canonical（validateAppId guard） |
| 17 50k 预检拒绝 | PASS | 实测隔离库直写 50,004 行 → 422 `EXPORT_LIMIT_EXCEEDED {limit:50000,total:50004}` + **响应 JSON 非 CSV（无半截文件）**；filter 圈定 1 行导出仍正常 |
| 18 data:export 权限 | PASS | 实测 viewer 导出 403 `FORBIDDEN{permission:'data:export'}`、editor 200、admin 200；静态核前端 `authRoleAtLeast('editor')` 显隐（复用既有判定，无新机制） |
| 19 CSV 正确性 | PASS | 实测导出产物：UTF-8 BOM（EF BB BF）；表头 `name,amount,note,meta,id,createdAt,updatedAt`（声明序+三系统列）；`=SUM(A1:A2)`→`'=SUM(A1:A2)`、`-2.5`→`'-2.5`、`@x;-- DROP`→`'@x;-- DROP`、Tab 前缀→`'<Tab>`；`a,"q"\nline2`→RFC4180 `"a,""q""\nline2"`；JSON 字段 `{""k"":[1,2],""s"":""v""}` 紧凑序列化；软删行排除（DB 实态比对） |
| 20 流式 + total 头 | PASS | 实测 200 响应携带 X-Dimlu-Export-Total；实现核对 DataRowRepositoryImpl MyBatis Cursor fetchSize=1000 + OutputStream 直写（无全量缓存/临时文件）；审计日志 `data_export requestId/subject/tenant/appId/modelId/rowCount/expected/durationMs`（core-jwt.log 6 条实测，无行内容） |
| 21 用户态审计 | PASS | 同上：审计行实测在用户态日志，不进 C7 api_write_audit；403/422 拒绝场景不产生 data_export 行（仅成功写出记录） |

## 3. 四页 E2E 走查（隔离栈 API 全链 + 浏览器登录链）

**隔离栈**：postgres:16.16 / redis:7.4.12 / rustfs:1.0.7 一次性容器（127.0.0.1:55931-33）+ dimlu-core.jar（本次 `mvn -o package` 重建，确认源码新鲜度后测）jwt 模式 :55934 + 隔离 node compiler :9100 + vite dev proxy :55935。共享栈全程零接触（验收后仍 6 容器 healthy），一次性资源验收后全清理 **0 残留**（端口/容器/编译进程逐一核对）。

**API 级全链（101 项断言，99 PASS / 2 FAIL）**：
- 发布链：建应用 → #39 物理连接（明文+env 双轨）→ 草稿（dataModels + queries + flows）→ revision → release（编译门禁含 notifyWebhook，node 模式）→ pointer 激活，4 步全 2xx
- R1 成员：#35/36/37 upsert/摘除/复活 + 403 矩阵 + 二次摘除 404 + 防自利升级（§2 AC-08）
- R2 连接：#38–42 全端点 + 凭据零回显 + 互斥 422 + reason 分类 + 二次删 404
- R3 流程：#28 触发 202（editor 可/viewer 403）→ #29 列表筛选 → #30 详情 completed + steps 时间线；失败 run A-2 口径如实（AC-11）
- R4 数据行：#22–26 CRUD + 校验白名单 + CAS/409 + 软删排除 + 跨 app 防探测 404
- #43 导出攻击面：BOM/列集/五类注入转义/RFC4180/软删排除/filter 同路径（list total == export total 实测相等）/分页参数 400/viewer 403/key 态 404/50k 预检拒绝不流半截
- #27 查询面板：model/sql/http 三执行器 + 参数绑定 + 未知 transportId 422
- env 模式：数据面 404 + 成员直通例外 + AC-JWT-18 fail-fast（jwt 模式混入 P1_TENANT_ID → 拒启，日志指名「禁止设置 DIMLU_P1_TENANT_ID」）

**浏览器级走查（部分完成）**：真实登录页 → jwt 账号 SPA 登录成功（截图）→ `/:appId/admin/data`、`/:appId/admin/members` 路由挂载实测，四页导航（数据/连接/运行历史/成员）在 canonical 路由下渲染。**内容级像素走查未完成**——宿主浏览器帧捕获故障（连续 "no rendered frame"），见 §6。

## 4. 发现项

### F-1（P1）#23 数字字段 sort 按文本排序（静默逻辑错误类）

- **实测**：4 行 amount = {100.5, -2.5, null, 1}，`sort=amount:desc` 返回 `[null, -2.5, 100.5, 1]`，`asc` 返回 `[1, 100.5, -2.5, null]`——两者都不是数值序，互为精确倒序（locale 文本排序特征：ICU 把 `-`/`.` 当变重音标点，`1 < 100.5 < -2.5`）。
- **根因**：`DataRowMapper.xml:48-49/67-71` `ORDER BY data ->> #{sortField} DESC/ASC`——jsonb `->>` 产出 **text**，按数据库 locale 排序，number/integer 字段未做数值 cast。
- **影响**：C6 数据行管理页（R4）sort 下拉与 #43 导出 sort 均受影响；金额位数不同即乱序（如 999 vs 1000：文本序 999 > 1000）。A/B 两值不同位数必现，非边角。
- **定级**：P1（真实摩擦、确定性复现、用户可见错误结果；无资损/越权/数据损坏 → 非 P0）。
- **归属**：C2 存量实现（本次 `DataRowQueryParser` 迁移「行为逐字节不变」如实保留）；C6 契约「逐字复用 #23 语义」使其进入导出面。**修复建议**：ORDER BY 对 number/integer 字段加 `(data->>'f')::numeric` cast（字段 type 白名单内安全）；属 C2 契约面增量，**需主理人裁决**（修 vs 登记已知限制回签 P4-SPEC-DATA）。
- 证据：`outputs/c6-acceptance/part-run.log`（desc/asc 序列）、DataRowMapper.xml 实拍。

### F-2（已核实非缺陷，登记防误报）过滤 contains 命中为 0

- 初测 `contains:row-1` 命中 0，深查（DB 实态 `2|t|row-1b`）确认为**用例设计瑕疵**：测试脚本先重命名后软删了同一行，软删行被正确排除。修正用例（contains:editor 命中活行）后 list total == export total 全等——**#43 与 #23 共用 DataRowQueryParser 的契约实测成立**。mapper LIKE 白名单绑定无注入面。

## 5. 观察项（P2/P3，不阻塞）

| # | 级别 | 内容 | 建议 |
|---|---|---|---|
| O1 | P2 | 契约文档措辞矛盾：P4-SPEC-CONSOLE §5.2 把「成员端点」列入 env-404 守卫清单，但 P4-SPEC-RBAC D6/§7.1「mode=env 全权限直通」使成员端点 env 下 200（实现正确走 RBAC） | 架构师在 CONSOLE §5.2 加一句例外注记，消除后续验收误报 |
| O2 | P3 | vitest 3 处 skip（data-definition-authoring ×2、project-storage-acceptance ×1）为存量基线，非 C6 新增（git 未触碰） | 维持 G10 基线登记 |
| O3 | P3 | G02 硬编码色 599 / G03 行数 123 / G06 字号 3 / G07 圆角 81 全部为存量文件命中；**C6 变更面（admin-console/router/api/vite.config）0 命中**（逐日志 grep 佐证） | 维持基线如实登记 |

## 6. 未检查项（如实声明）

| 项 | 状态 | 原因 |
|---|---|---|
| 四页内容级像素走查（每页数据渲染、409 弹层实际弹出、导出按钮点击下载流） | **部分完成** | 浏览器真机走查完成了登录链（登录页截图 + SPA jwt 登录成功）+ console 路由挂载 + 四页导航渲染；但宿主 WorkBuddy Browser 在 SPA 路由切换后持续「no rendered frame」（帧捕获故障，登录页/首页截图正常，属环境问题非应用问题），内容级截图与交互走查未能完成 |
| X-Dimlu-Export-Total 中途断连模拟 | **未检查** | 流式中途断连需网络层注入，本批以 total 头=预检计数语义 + 前端 countCsvRows 核对逻辑（静态+正常路径实测）覆盖 |
| #27 truncated/503 外部不可达展示 | **未检查** | 需构造超 1000 行结果集与 allowlist 外目标；三类失败就地展示逻辑由前端组件测试覆盖（vitest 2716 含 admin-console runs/rows/connections 套件全绿） |
| 多断点/暗色/移动端视觉验收 | **未检查** | C6 无独立设计稿，复用既有设计系统 tokens；对照 AC-CN-02/03 交付面（chunk/图标/行数）已验 |

## 7. 回归四件套汇总

| 项 | 结果 | 明细 |
|---|---|---|
| mvn -o test | **PASS** | 298/298，0 failed 0 skipped（`outputs/c6-acceptance-mvn-test.log`，BUILD SUCCESS） |
| vitest | **PASS** | 2716 passed / 3 skipped（基线）/ **0 failed**，209 文件（`outputs/c6-acceptance/vitest.log`） |
| npm run build | **PASS** | EXIT=0（tsc --noEmit + vite + flow-editor 175.3KB(gz)/250 + admin-console 18.6KB(gz)/250 双预算断言） |
| 门禁双套 | **PASS（基线如实登记）** | gates_engineering.py：**P0 0 · P1 0 · 命中 0/38**；gates.py G01/G02/G03/G06/G07/G10 基线红（§5 O2/O3），C6 delta 0 |
| npm audit | **PASS** | 0 vulnerabilities（--omit=dev，官方 registry） |

## 8. 上线建议

**通过（有条件）**——P0 = 0；唯一 P1（F-1 数字字段 sort 文本排序）按纪律修复后交付，或由主理人裁决登记为已知限制（需回 P4-SPEC-DATA 补签「sort 数字字段排序语义」）。其余 20 条 AC 全 PASS，导出攻击面/权限矩阵/双模式降级/A-2 口径全部实测兑付。

---
严过关（mvp-dev-expert-team-qa）· 2026-12-18

## 9. F-1 修复定向复验（2026-12-18 补节，team-lead 转办）

**裁决：PASS——F-1 已修复，可交付。** 14/14 断言全 PASS（`outputs/c6-acceptance/f1-run.log`，隔离栈一次性资源复验后 0 残留）。

### 静态核对（补签口径 vs 实现）

| 项 | 判定 | 证据 |
|---|---|---|
| P4-SPEC-DATA §4.2 活规格澄清（2026-12-17，架构师高见远签发）与实现一致 | PASS | spec L182：number/integer 走 `::numeric`、string/boolean 文本序不变、asc/desc 显式 NULLS LAST、类型分派不嗅探、cast 失败不兜底——`DataRowMapper.xml` selectPage/streamExport 全分支落地；`DataRowQueryParser.Sort(field,desc,numeric)` 按字段声明 type 分派（L77：`"number".equals(...)||"integer"...`），无嗅探 |
| jar 与源码一致 | PASS | jar 2026-12-18 02:18 重建，`find src -newer jar` 零命中 |

### 动态复验（修复后 jar，隔离栈真库）

| # | 断言 | 结果 | 实测值 |
|---|---|---|---|
| F1-a | #23 amount:desc 数值序 + null 沉底 | **PASS** | `[1000, 999, 100.5, 1, -2.5, null]`（原缺陷形态 `[null,-2.5,100.5,1]` 已消失） |
| F1-b | **999 vs 1000 判别用例** | **PASS** | desc 前 2 = `[1000, 999]`（文本序缺陷反例：修复前 999 排 1000 前） |
| F1-c | amount:asc 数值序 + null 沉底 | **PASS** | `[-2.5, 1, 100.5, 999, 1000, null]` |
| F1-d | string 字段 name:desc 文本序不回归 | **PASS** | API 序与 DB 原生 `ORDER BY data->>'name' DESC NULLS LAST` 逐字一致（首跑误用 JS code-unit 序作基准判 FAIL，系复核脚本基准错误而非实现缺陷，已修正基准后 PASS——如实登记） |
| F1-e | #43 导出 sort=amount:desc 行序与 #23 逐字一致（继承） | **PASS** | CSV 行序 == 列表行序 |
| F1-f | 导出 total 头 | **PASS** | total=6 == 实际行数 |

### 结论

F-1 关闭。P1 清零，C6 验收最终裁决：**PASS 可交付**（P0 0 · P1 0）。

---
复验署名：严过关（mvp-dev-expert-team-qa）· 2026-12-18
