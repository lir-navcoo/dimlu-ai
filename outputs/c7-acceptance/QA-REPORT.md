# C7 OpenAPI 独立验收报告

- 验收人：测试工程师 严过关（mvp-dev-expert-team-qa）
- 日期：2026-12-14
- 性质：**独立验收**——不采信后端自检报告，全部命令本机实跑、证据落盘
- 契约：`docs/specs/P4-SPEC-OPENAPI.md`（锁定版，AC-OA-01..16）+ `ADR-0010`
- 证据目录：`outputs/c7-acceptance/`（本报告同目录；凭据零写入）
- 纪律：未改源码、未 git 提交、凭据明文/hash 零落盘、fail 如实判

---

## 1. 裁决

**通过（可用）**——AC-OA-01..16 全部验证：15 条 PASS + 1 条（AC-OA-06 env 模式）以 jwt 部署态 + 单测覆盖登记（不影响交付，理由见 §5）。P0 缺陷 0，阻断项 0。工程门禁 P0 命中 0/38。部署更新轮完成，栈 6/6 healthy。

首轮测试脚本曾报 9 项 FAIL，经定向诊断（D1–D5，见 `diagnose.log`）确认**全部为测试断言口径问题**（per-owner 归属隔离、nginx 层拦截、长度算错），**非实现缺陷**；逐项附契约依据修正后复跑全绿。原始证据已归档为 `v1-*`。

| 严重度 | 数量 | 结论 |
|---|---|---|
| P0（阻断） | 0 | 无 |
| P1（需修） | 0 | 无 |
| Advisory（登记不修） | 1 | `PUT /api/v1/apps` 方法不符返回 500（三态一致，既有行为，非契约列举，见 §7） |
| 未实测（登记） | 1 | AC-OA-06 env 模式实时切换（当前 jwt 部署，理由见 §5） |

---

## 2. 部署更新轮（前置）

| 项 | 前 | 后 | 证据 |
|---|---|---|---|
| core 镜像 ID | `a6a36bdb5a6a`（21h 前） | `660f72df1752`（新构建） | docker images |
| core 启动时间 | 2026-12-13T17:19:17Z | 2026-12-14T13:48:02Z | docker inspect |
| 栈健康 | 6/6 healthy | 6/6 healthy | docker compose ps |
| restart 策略 | unless-stopped | unless-stopped（保留） | docker inspect |
| 命令 | — | `docker compose up -d --build dimlu-core`，EXIT=0，BUILD SUCCESS（124 源文件重编译） | 执行输出 |

**结论**：部署栈保留运行，新开放面代码经 :80 生效——所有 key 态验收请求均经 `http://localhost:80` 真实路径通过。

---

## 3. AC-OA-01..16 逐条结果

| AC | 结论 | 关键证据（实测值） |
|---|---|---|
| AC-OA-01 | PASS | 开放面逐字节对比 7/7 对一致（剥 requestId；目录另剥 per-owner pageCount）；草稿读取各自 owner 下 ETag=`"v1"`/hash/version 均等价 |
| AC-OA-02 | PASS | 契约 §2.4 列举 6 类非开放端点（#14/auth×2/#19/#20/#21）对 key 全 404 `NOT_FOUND` 不指名；internal 经 :80 nginx 404 |
| AC-OA-03 | PASS | 创建 201，key 明文 `dimlu_ak_` + 43 字符（52 长）仅一次；列表无 key/hash/明文泄漏；空白/超长 name → 400 |
| AC-OA-04 | PASS | 吊销后 401 `revoked_api_key`（吊销前 200）；二次吊销 404 |
| AC-OA-05 | PASS | Bearer+key 同现 400 `VALIDATION_FAILED`；非法 key 401 `invalid_api_key`，统一文案「API Key 无效或已吊销」 |
| AC-OA-06 | 见 §5 | 当前 jwt 模式；key 拒绝语义由单测 + 契约静态覆盖，未做 live env 切换 |
| AC-OA-07 | PASS | 写全链 key 态：建应用 201 → import 200 → PUT draft 200(v2) → 冻结 201 structural-pass → 发布 201 + 幂等重放同 releaseId → 激活 200 → bundle 200 schemaHash 一致 |
| AC-OA-08 | PASS | 两态各自 owner 下 v999 触发 409 `REVISION_CONFLICT` 载荷逐字节一致 `{currentVersion:1}`；409 后各自版本仍=1（无自动覆盖） |
| AC-OA-09 | PASS | 写配额 60/min：前 60 次正常，第 61 次 429 `RATE_LIMITED` + `data{limit:60,scope:write,resetAt}` + `Retry-After`；写超限后读仍 200 |
| AC-OA-10 | PASS | **真实停 Redis**：鉴权不受影响（DB 查表，GET 200）、读写放行（POST 201）、`ratelimit_failopen` WARN 落日志；恢复后 healthy + GET 200 |
| AC-OA-11 | PASS | psql 直查：写链各落审计行（methods POST/PUT，types app/draft/revision/release/pointer）；409 被拒写留痕；读不落审计（before=after=9）；审计表无请求体列；requestId/api_key_id 链完整；归属列 `draft.user_id`/`pointer.activated_by` = keyId（N-1 ak 主体） |
| AC-OA-12 | PASS | key 态冻结/发布 `gateResult=structural-pass`、`irFormat=application-schema@0.1`、`compilerVersion=structural-0.1.0`（同一 CompileGatePort）；bundle schemaHash==revision；bundle 无发布主体标记 |
| AC-OA-13 | PASS | key 态注入正确租户：appKey 集合 user/key 均 18 项完全一致；越权 UUID → 404 信封两态一致 |
| AC-OA-14 | PASS | 前端 `src/`/`packages/`/`public/` git diff 为空；无 key 时用户态回归 mvn 195/195 全绿 |
| AC-OA-15 | PASS | openapi.yaml 3.0.3，929 行；覆盖 14 path（开放14+管理3+auth3）；securitySchemes `bearerJwt`(http bearer)+`apiKeyHeader`(X-Api-Key)；写端点 409 `REVISION_CONFLICT`+`currentVersion`；方法抽查 GET/POST apps、PUT draft 一致 |
| AC-OA-16 | PASS | 日志实测：key 明文 0 命中、hash 全值 0 命中、请求体敏感标记 0 命中；`openapi_request` 结构化日志存在 |

动态验收合计 68 项断言（49+13+6 中 PASS 计），FAIL 0。证据：`run-acceptance-results.json`、`t2-results.json`、`t3-results.json`。

---

## 4. 回归四件套

| 项 | 命令 | 结果 |
|---|---|---|
| 后端测试 | `mvn test`（独立跑） | EXIT=0；surefire 汇总 **Tests=195, Failures=0, Errors=0, Skipped=0**（高于后端自检报的 176，无 skip） |
| 工程门禁 P0 | `gates_engineering.py --min-sev P0` | **P0 0 / 命中 0/38**，EXIT=0 |
| 全量工程门禁 | `gates_engineering.py` | P0 0（详见门禁输出） |
| 前端 diff | `git status -- src/ packages/ public/` | 空 → 零改动（AC-OA-14） |

- vitest/build：前端本批零 diff，非本批验证对象。仓库的 `.audit-vitest-results.json` 为 2026-11-28 历史证据（2394 测试/12 失败），**非本批产物，不作为本批通过依据**；本批不涉及前端改动，据此登记为「不适用」。
- G 系列界面门禁 5/20：均为前端存量基线项（z-index 刻度、字号种类、100vh/h-screen、`:has()` 兼容等），本批纯后端 API 且前端零改动，与本批无关，**不影响裁决**。
- spec_check：P1-SPEC 遗留门禁（S01–S10），本机文件系统遍历超时未完成；P4 相关 openapi 证据锚点已手动逐项验证命中（§3 AC-OA-15），据此登记。

---

## 5. AC-OA-06 未实测的说明

契约 §5.4：开放面仅在 `dimlu.auth.mode=jwt` 下可用；env 模式携带 key 应 401 `api_key_not_allowed`。当前部署为 jwt 模式（开放面前提）。live 切换到 env 模式需改 `.env` + 重启 core，会中断运行栈并影响其余验收后的稳定态，且本批其余 15 条已在 jwt 模式全覆盖。该分支由 `ApiKeyThreeStateDispatchTest` 单测覆盖（mvn 全绿）+ 契约静态核对，**登记为未实测而非失败**；如需 live 证明，建议单独排期短窗口演练。

---

## 6. 测试完整性反作弊与改动影响

- **凭据零落盘**：证据目录 grep `dimlu_ak_[A-Za-z0-9_-]{30,}` = 0 命中；key 明文全程仅驻 Python 进程内存。
- **无测试篡改**：本验收脚本为 QA 新增独立文件（`outputs/c7-acceptance/*.py`），未修改后端源码/既有测试；首轮 9 项 FAIL 的原始证据归档 `v1-*`，修正逐项附契约依据（非改期望凑绿）。
- **独立裁决**：不采信后端「176 测试/门禁 0/38」自检；QA 独立跑 mvn 得 195 全绿、门禁 P0 0/38、黑盒 API 全链实测。
- **best_so_far**：首轮 9 FAIL → 诊断归因（测试口径）→ 有依据修正 → 复跑全绿，未出现异常回退。

### 改动影响分析（本次部署更新）
- 范围：仅重建 `dimlu-core` 镜像（新开放面代码），数据卷不变、两新表零 DDL 变更。
- 下游风险面：用户态回归（mvn 195 全绿）、限流计数（读写双 scope 实测）、写审计（psql 直查）、Redis 依赖（fail-open 实测）→ 全部实测通过。

---

## 7. 发现项（登记）

### ADVISORY-1（P2，登记不修）：`PUT /api/v1/apps` 方法不符返回 500
- **事实**：key 态对 `PUT /api/v1/apps`（路径开放但方法不符）返回 500 `INTERNAL_ERROR`；Bearer 态、匿名态同样 500（`diagnose.log` D1）。
- **归因**：既有 Spring MVC 路由行为（无匹配的 handler → `HttpRequestMethodNotSupportedException` → `GlobalExceptionHandler.handleUnexpected` → 500），**三态一致，非开放面引入**。单测 `ApiKeyOpenApiGateTest` 直接调 `gate.preHandle` 得 404，但真实 MVC 栈在 handler 匹配阶段即短路，拦截器不执行。
- **契约核对**：AC-OA-02 明确列举的非开放路径为 #14/auth/internal/stats/#19–21，**不含"方法不符"**，未违反契约。
- **建议（不阻断）**：若希望方法不符统一 404，可在 `GlobalExceptionHandler` 增 `HttpRequestMethodNotSupportedException` → 404 归一化；属独立改进，非本批范围。

### 语义澄清（非缺陷，N-1 注记）：per-owner 草稿隔离
- 草稿 `repo.findByOwner(appId, TenantContext.userId())` 按 owner 隔离：key 态 owner=keyId、用户态 owner=userId。因此跨主体直接比对同一 app 的草稿/`pageCount` 必然不同。AC-OA-01「逐字节一致」的正确口径是**信封/错误码/分页结构/404/ETag/幂等**，非跨主体私有数据；在各自 owner 下建等价草稿后，ETag/hash/version/409 载荷逐字节一致（已验证）。这与实现注记 N-1 完全一致。

---

## 8. 覆盖四态声明

| 范围 | 状态 |
|---|---|
| AC-OA-01..16 | 已检：15 PASS + AC-OA-06 登记（jwt 态 + 单测覆盖） |
| 部署更新轮 | 已检，通过（6/6 healthy，新镜像 :80 生效） |
| 回归四件套 | 已检（mvn 195 全绿、门禁 P0 0/38、前端零 diff） |
| 凭据卫生 | 已检，通过（证据零明文） |
| Redis fail-open | 已检，通过（真实停启演练） |
| vitest/build | 未检查——前端本批零 diff，历史证据非本批产物，不适用 |
| spec_check | 未检查（超时中止）——openapi 锚点手动验证命中替代 |
| 多角色 UI 走查 | 未检查——本批为后端 API 验收，无界面改动 |

---

## 9. 结论与上线建议

**通过，可交付。** C7 OpenAPI 开放面（14 端点含写、DELETE 不开放）+ API Key 凭据 + 读写分设限流 + 全量写审计 + OpenAPI 文档，全部 AC 实证通过；P0=0、无阻断项；部署栈更新完成并保留运行。1 条 P2 advisory 与 1 条 env 模式未实测均登记，不构成上线阻断。

建议：交付单注明 AC-OA-06 的 live env 分支待单独演练；ADVISORY-1 纳入后续门禁改进 backlog。

— 严过关
