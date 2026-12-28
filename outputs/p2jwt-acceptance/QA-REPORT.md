# QA-REPORT — P2JWT-D 独立验收（P2-SPEC-JWT + ADR-0008）

- 角色：QA 测试工程师（严过关 / mvp-dev-expert-team-qa）；日期：2026-12-13；署名：严过关
- 被验对象：`docs/specs/P2-SPEC-JWT.md`（已锁定）+ ADR-0008；后端 auth 全链路（AuthController/AuthService/JwtCodec/TokenGenerator + TenantInterceptor 双模式 + AuthModeGuard + users/refresh_tokens）；前端登录页 + token 内存存储 + 单飞刷新 + 401 跳登录
- 方式：全部结论由 QA **独立复跑或独立解析**，不采信执行者口述。真 HTTP 验证全部使用一次性隔离栈（随机端口 + 一次性凭据，凭据仅进程环境/argv/stdin 传递，绝不落盘日志；跑完即清理，残留容器数 = 0）
- 纪律：未改源码/契约/门禁/阈值；未 git 提交；未碰生产；fail 如实判 fail，未放宽
- 证据目录：`outputs/p2jwt-acceptance/`（本报告与全部原始输出同目录；改造版 harness 独立目录，未覆写 p2d 原证据）

---

## 概览

| 指标 | 值 | 目标 | 结果 |
|---|---|---|---|
| mvn test（后端回归独立复跑） | **103/103**，BUILD SUCCESS，exit 0 | 103/103 | ✅ |
| vitest（前端回归独立复跑） | **2523 passed / 3 skipped / 183 文件**，exit 0 | 2523 | ✅ |
| npm build（tsc + vite） | exit 0 | 0 | ✅ |
| gates_engineering P0（独立复跑，项目本地配置） | **P0 0 · P1 0 · 0/38 命中**，exit 0 | P0 0 | ✅ |
| env 模式原样 harness 复跑（AC-JWT-16） | **70/70 PASS**，检查点集合与上轮逐项一致（仅 RUN 后缀差异） | 逐字节一致 | ✅ |
| jwt 模式真 HTTP 全链路（AC-JWT-01…23） | **112 PASS / 2 FAIL** | 全过 | ❌ |
| 前端生产代码驱动联调（真 HTTP + 真模块） | **22/22 PASS** | 全过 | ✅ |
| 日志脱敏扫描（全链路全部后端日志） | 密码×4 / JWT 密钥 / refresh 原文×6 / access token×N：**零出现** | 0 | ✅ |
| **P0 缺陷** | **2 个**（P0-P2JWT-1、P0-P2JWT-2） | 0 | ❌ 阻断 |
| **回归率** | 0 个旧行为由绿转红（env 70/70 全同） | 0 | ✅ |
| **测试完整性反作弊** | 测试零删除 / skip 零新增 / 断言 +94 vs −9（净增） | 通过 | ✅ |

**裁决：FAIL（有 P0 阻断项，不得交付）**。回归基线（mvn 103/103 + vitest 2523 + 门禁 0/38）全绿，但两个 P0 均只能由「真环境真 HTTP」暴露——单测 profile 与事务边界把它们双双掩盖。这正是 A-2（真库 E2E 纳入例行）要防的失效类。

---

## 必验项 1：env 模式逐字节回归（AC-JWT-16 / AC-JWT-22）——PASS

原样复制 `e2e_p2d_backend.py` → `e2e_p2jwt_acceptance/e2e_p2d_backend_replay.py`（零改动，输出独立目录）独立复跑：

| 检查 | 结果 | 证据 |
|---|---|---|
| 原样 harness 复跑 | **70/70 PASS**（上轮同 70 步全 PASS） | `env-replay-console.log`、`backend-e2e-result.json` |
| 检查点集合 diff | 仅 3 个 step 名含 RUN 随机后缀差异，**零行为差异** | 上方 diff 脚本输出 |
| `auth.mode` 默认值 = env（不设 DIMLU_AUTH_MODE 可启动） | ✅ | `backend-*-env.log` |
| 弃用告警（AC-JWT-22） | ✅ 启动日志含「dimlu.auth.mode=env 已弃用…退役计划见 P2-SPEC-JWT §7.2」 | 同上 |
| env 模式既有端点无 token 照常 200 | ✅ GET /apps 200 | harness |
| `bundle-cache/stats` env 可用（P1 行为） | ✅ 200 | harness |

## 必验项 2：env 模式认证端点诚实行为（附录 A.3）——PASS（附 1 条 P3 文档偏差）

| 检查 | 结果 | 证据 |
|---|---|---|
| 登录**已存在用户**、密码正确 → 500 `INTERNAL_ERROR`，message 指名 `dimlu.auth.mode=env`，不伪造凭证 | ✅ | `jwt-e2e-steps.log` |
| refresh 带有效未消费行 → 500 同上 | ✅ | 同上 |
| ⚠️ P3：**未知用户登录 / 无 cookie refresh → 401**（用户查找与 cookie 守卫在 JwtCodec 可用性检查之前触发），A.3 文字写「login/refresh 返回 500」与实际守卫顺序不一致 | 行为安全（无伪造、无降级），仅附录文字不准 | 同上 |

## 必验项 3：fail-fast 双矩阵（AC-JWT-17/18 + mode 非法 + env 必填）——PASS 6/6

| 场景 | 启动 | 日志指名 | 密钥回显 |
|---|---|---|---|
| `DIMLU_AUTH_MODE=bogus` | exit 1 | 「dimlu.auth.mode 取值非法」 | — |
| mode=env 缺 `DIMLU_P1_TENANT_ID` | exit 1 | 「DIMLU_P1_TENANT_ID 必填（P1 AC-17）」 | — |
| mode=env 缺 `DIMLU_P1_USER_ID` | exit 1 | 「DIMLU_P1_USER_ID 必填」 | — |
| mode=jwt 同时设 tenant+user（双权威） | exit 1 | 「禁止设置 DIMLU_P1_TENANT_ID」 | — |
| mode=jwt 缺 `DIMLU_P2_JWT_SECRET` | exit 1 | 「DIMLU_P2_JWT_SECRET 必填」 | — |
| mode=jwt 密钥 31 字节 | exit 1 | 「…不少于 32 字节」 | **值零回显** |

## 必验项 4：jwt 模式全链路（种子→登录→claims→全端点→轮换→登出）——PASS（除 P0-P2JWT-2 一处）

| 检查 | 结果 | 证据 |
|---|---|---|
| 种子幂等（ON CONFLICT，执行 3 次行数稳定=4）；种子用户 id == 存量 `DIMLU_P1_USER_ID` UUID（AC-JWT-21） | ✅ | `jwt-e2e-steps.log` |
| `password_hash` = `$2a$12$`（bcrypt cost 12，AC-JWT-19） | ✅ | 同上 |
| 登录 200 形状 `{accessToken, tokenType:Bearer, expiresIn:900, user{id,username,tenantId}}`；Set-Cookie `dimlu_refresh` HttpOnly+Secure+SameSite=Strict+Path=/api/v1/auth+Max-Age=604800（AC-JWT-01） | ✅ | 同上 |
| JWT header `{alg:HS256, typ:JWT}` 无 kid；claims sub/tid/iss=dimlu/aud=dimlu-api、exp−iat=900；HS256 签名以独立密钥本地验签通过（§5.1） | ✅ | 同上 |
| **存量归属连续性**：env 阶段创建的 app+draft 在 jwt 模式带 token 可见/可编辑；`draft.user_id == 种子 USER_A`（§10.2） | ✅ | 同上 |
| 带 token 全端点：GET/POST apps、draft PUT、revisions(201)、releases(201)、pointer、releases 列表、`bundle-cache/stats`（§16-5 保留路径纳入认证） | ✅ | 同上 |
| AC-JWT-09：`X-Tenant-Id`/`X-User-Id`/query `tenantId` 全部被忽略，DB 落行 tenant 仅来自 tid claim | ✅ psql 取证 | 同上 |
| 轮换：refresh → 200 新 access + 新 cookie；旧行 `rotated_at` 即刻置位（AC-JWT-11） | ✅ DB 取证 | 同上 |
| 并发竞速（A.5）：同 cookie 双并发 refresh → 恰一 200 一 401 `revoked_session`；败者不触发全家吊销，胜者新 cookie 仍可刷新 | ✅ | 同上 |
| 登出：200 + Max-Age=0 过期化 cookie；行 `revoked_at` 置位；重复登出/无 cookie 登出均 200 幂等（AC-JWT-13） | ✅ | 同上 |
| disabled 用户：登录拒绝、refresh 拒绝、恢复 active 后可登录（AC-JWT-15） | ✅ | 同上 |
| 入口校验：缺 username/password、pattern 违例、超长 username、73 字符密码 → 400 `VALIDATION_FAILED`（AC-JWT-02） | ✅ 5/5 | 同上 |
| 统一文案：未知用户 vs 密码错误 message 逐字节一致 = 「账号或密码错误」；登录 401 带 `WWW-Authenticate: Bearer`（AC-JWT-03 + A.7） | ✅ | 同上 |
| **防爆破（AC-JWT-04）**：5 次真错误密码 → DB `failed_attempts=5` + `locked_until=now()+15min`；锁定期间正确密码仍 401 且响应体无「锁定」字样、与普通失败逐字节一致；服务端日志有锁定事实、无密码 | ✅（注：round 6 的一次 FAIL 为 QA 脚本自身 bug——错误样本 i=0 恰为正确密码；修正后 5/5 PASS，见 `jwt-e2e-steps.log` 逐次 DB 取证） | 同上 |
| 跨租户（AC-JWT-10）：B 租户有效 token 访问 A 租户 app/releases/PATCH/DELETE 全部 404 `NOT_FOUND` 零泄漏；B 列表 total=0 | ✅ | 同上 |
| `/internal/health`、`/internal/storage/capabilities` jwt 模式免认证 200（§4.3） | ✅ | 同上 |
| 攻击面 9 向量：伪造签名/篡改 payload（原签名保留）/过期/缺 tid/缺 sub/非 UUID sub/**alg=none**/错 iss/错 aud → 全部 401 + `WWW-Authenticate: Bearer` + reason 枚举逐项正确（AC-JWT-06/07/08） | ✅ 9/9 | 同上 |
| 错误码观测 ⊆ P1 五码 + `UNAUTHENTICATED`（契约单列新增） | ✅ | 同上 |

## 必验项 5：重用检测（AC-JWT-12）——**FAIL（P0-P2JWT-2）**

见缺陷清单。轮换本身正确（`rotated_at` 置位、旧值再用返回 401 `revoked_session`），但**全家吊销在运行时不存在**。

## 必验项 6：前端联调（vite-node 驱动真实生产代码 + 真 jwt 后端）——PASS 22/22

`e2e_p2jwt_frontend.mts` 直接 import `src/api/client.ts` + `src/api/auth-token.ts` + `src/api/auth.ts`（生产模块，非测试替身），Cookie jar + fetch 计数取证：

| 场景 | 结果 |
|---|---|
| S1 无 token 请求不带 Authorization 头（env 模式零影响） | ✅ |
| S2 `login()` 返回 AuthUser；token 只在模块内存，localStorage 全量扫描无 token/eyJ；refresh cookie JS 不可读 | ✅ |
| S3 授权请求携带 Bearer 头，GET /apps 200 | ✅ |
| S4 无效 access token + 有效 refresh cookie → 单飞刷新 1 次 + **新 token 重放**成功 | ✅ |
| S5 **3 并发 401 → 恰 1 次 /auth/refresh**（single-flight 去重），3 请求全部成功 | ✅ |
| S6 刷新失败 → 清 token + `dimlu.auth.return-to` 先写后跳 + 跳 `/login` 恰一次（AC-JWT-14） | ✅ |
| S7 `revoked_session` → 不重试刷新、直接会话失效（契约 §6.2） | ✅ |
| S8 回跳站内校验：`//evil.com` / `https://…` / `/login` 全拒，站内路径保留 | ✅ |

登录页 `LoginPage.tsx`（107 行）与路由 `/login` 占位转正经 vitest 组件测试覆盖（2523 内含）；本驱动覆盖其依赖的生产链路。

## 必验项 7：日志脱敏（AC-JWT-19 / E16）——PASS

全链路日志（fail-fast×6 + env + jwt）扫描：4 个用户密码、JWT 密钥、6 个 refresh 原文、全部 access token → **零命中**。锁定事实可审计（`reason=credential_mismatch/locked_until` 词面）且不含任何凭证词面。

## 必验项 8：回归四件套 + 反作弊

| 项 | 执行者声明 | QA 独立复跑 | 判定 |
|---|---|---|---|
| mvn | 103/103 | **103/103**，exit 0 | ✅ 一致 |
| vitest | 2523 | **2523 passed / 3 skipped / 183 文件**，exit 0 | ✅ 一致 |
| build | — | tsc+vite exit 0 | ✅ |
| 门禁 P0 | 0/38 | **P0 0 · P1 0 · 0/38**，exit 0（项目本地 gate） | ✅ 一致 |
| 反作弊 | — | 测试文件零删除；skip/only 新增 0；断言净增（+94/−9）；新增 auth 源文件全部 ≤300 行（最大 AuthService 175） | ✅ |

⚠️ **但回归全绿不构成集成正确性证据**：两个 P0 恰好都活在单测看不到的层（见下）。

G 系列独立复跑：G01 emoji（命中全在既有 tests/ 测试数据，`src/` 与新增 auth 文件零命中）、G02/G03/G06/G07（命中全为既有 CSS/存量债务，新增文件零命中）、G10 testdishonest（3 个 `it.skip`，均为**已提交的存量用例**，`git diff HEAD` 对三文件为空——非本批引入，登记不阻断）。E32/E34/E35/E38 P1 级命中均为既有模式（AppController offset 分页为 P1 §4.1 契约既定形状；UserDo 跨 6 文件样板重复为既有 DO 模式）。

---

## 缺陷清单

### P0（阻断，不得交付）

**P0-P2JWT-1｜mode=jwt 默认配置启动必崩——`SigningKeyCoverageProbe` 在 jwt 模式下无租户上下文可用**
- 复现：隔离栈真部署按 §10.2 操作清单（种子 → 设 `DIMLU_P2_JWT_SECRET` → 不设 tenant/user env → `DIMLU_AUTH_MODE=jwt` → 启动）→ **进程退出 code=1**，必现（机制确定性）。
- 根因（QA 定位，栈见 `p0-p2jwt-1-startup-crash-evidence.log`）：`SigningKeyCoverageProbe.run`（启动 Runner）用 `props.getTenantId()/props.getUserId()`（**env 注入**）调 `TenantContext.set(...)` 后执行 `releases.findDistinctKeyIds()`；jwt 模式契约禁止这两个 env（§7.3，绑定 null）→ `TenantContext.tenantId()` 抛 `IllegalStateException: no tenant context` → ApplicationContext 启动失败。
- **单测漏因**：`src/test/resources/application-test.yml:18` 把 `signing-coverage-check-on-startup` 设为 `false`——全部 103 个测试跑在探针关闭的 profile 上，环境假设类失效（失效分类学：环境假设）。健康检查「短暂 UP 后退出」即本缺陷的指纹。
- 影响：**§10.2 jwt 切换路径第 5 步（重启）100% 失败**——本批旗舰交付「从 env 切 jwt」在真实部署上不可用；AC-JWT-05…14 全部失去部署载体。
- 处置建议（后端定）：探针在 jwt 模式下要么跳过 env 上下文改用 jwt 无关的查询路径（如 mapper 直查绕 TenantLine 的启动专用语句），要么显式跳过并登记补偿检查；修复后必须以**默认配置**真 JAR 启动复测。

**P0-P2JWT-2｜重用检测「全家吊销」被事务回滚吞掉——AC-JWT-12 的安全兜底在运行时不存在**
- 复现（真 HTTP + psql 取证，`jwt-e2e-steps.log`）：登录 → refresh 轮换（旧行 rotated_at 正确置位）→ 用**旧** cookie 再刷 → 返回 401 `revoked_session`（表面正确）→ 但：
  1. `SELECT count(*) FROM refresh_tokens WHERE user_id=? AND revoked_at IS NOT NULL` = **0**（无任何行被持久化吊销）；
  2. 轮换产生的**最新** cookie 依然 refresh 成功（200）——诚实客户端的新会话未被吊销。
- 根因（QA 定位）：`AuthService.refresh` 标注 `@Transactional`（无 `noRollbackFor`），重用检测路径先 `refreshTokens.revokeAllActiveForUser(...)`（SQL 本身正确，见 `RefreshTokenMapper.xml:38`）再 `throw new UnauthenticatedException(REVOKED_SESSION)`；`UnauthenticatedException extends RuntimeException` → 事务代理**回滚整个吊销 UPDATE** → 401 响应发出去了，吊销却没有发生。
- 影响：契约 §4.2 #17 / §5.4 / AC-JWT-12 承诺的「泄露竞速兜底」（攻击者复现旧 token → 全家吊销、用户重登）**静默失效**——攻击者持续复用旧 token 不会杀死任何活跃会话；这是把「无状态 access 15 分钟残留」从兜底场景扩大到常态的资损级语义缺口。与 P0-P2JWT-1 同为单测盲区：测试断言了 401 返回值，没有断言**事务提交后**的 DB 状态（静默逻辑 + 同义测试类失效）。
- 处置建议（后端定）：重用吊销放独立事务（`REQUIRES_NEW`）或对该抛出点 `noRollbackFor`，并以「抛异常后 DB 行已吊销」为断言重写测试；修复后必须复跑本 harness（脚本固化，单轮 <1 分钟）。

### P3（登记不阻断）

| # | 描述 | 证据 |
|---|---|---|
| P3-1 | 附录 A.3 文字与实际守卫顺序不一致（env 模式未知用户/无 cookie 返回 401 而非 500；行为安全，无伪造无降级） | `jwt-e2e-steps.log` A.3 四条 |
| P3-2 | A.5 竞速败者不触发全家吊销与契约 §4.2 #17 字面（「命中 rotated_at IS NOT NULL 即全家吊销」）存在张力；A.5 已在锁定附录登记取舍，建议架构师在正文补一句指向 A.5，避免未来实现者按正文重写 | 代码 `AuthService.refresh` vs §4.2 |
| P3-3 | G10 3 个 `it.skip` 为已提交存量用例（非本批引入）；E32 UserDo 样板重复为既有 DO 模式 | `git diff HEAD` 为空 |
| P3-4 | 专家包版 `gates_engineering.py` 对本仓无 node_modules 排除配置（E16 命中 1076 全为依赖内噪音）；本批以项目本地 gate（历批口径）为准，包版结果存档备查 | `gates-eng-p0.log`（两版对照） |

---

## 覆盖四态（评审协议必填）

| 检查域 | 状态 | 说明 |
|---|---|---|
| AC-JWT-01…22 逐条真 HTTP（隔离栈，112 检查点） | **已测** | 112 PASS / 2 FAIL（均为 P0-P2JWT-2 取证步） |
| env 逐字节回归（原样 harness 70 检查点） | **已测** | 与上轮零差异 |
| fail-fast 矩阵 6 场景（真进程退出码 + 日志） | **已测** | 全过，密钥零回显 |
| 前端生产代码联调（单飞/内存/跳转/回跳校验） | **已测** | 22/22 |
| 回归四件套 + 反作弊 diff | **已测** | 全绿（并指出其盲区） |
| 日志脱敏扫描 | **已测** | 零泄漏 |
| 攻击面 9 向量 + 跨租户 404 + 越权头注入 | **已测** | 全过 |
| 真浏览器多断点视觉验收（LoginPage 多断点截图/暗色/浮层） | **未检查** | 本批唯一新 UI 为登录页（107 行，沿用既有设计系统类名）；本轮按指令以「驱动真实生产代码」完成联调，浏览器级视觉验收未排入，如实声明——如需可另发指令 |
| Lighthouse / LCP / 列表接口 P95 | **未检查** | 本批无首屏性能改动指令范围 |
| 变异测试 | **未检查** | 本轮以真环境集成验证为最高杠杆项；两个 P0 的漏检已实证「单测层信号不足」，变异测试建议随 P0 修复后补做 |

## 失效模式核对（生成式代码六类）

| 失效模式 | 结果 | 说明 |
|---|---|---|
| Happy-path 偏差 | ✅ 未发现 | 异常路径全部按契约逐字节验证 |
| 静默逻辑错误 | ❌ **命中 ×1** | P0-P2JWT-2：401 正确但吊销被回滚（返回值对、副作用静默丢失） |
| 幻觉依赖接口 | ✅ 未发现 | nimbus 10.3 写死 pom；`npm ci` 依赖面正常 |
| 架构错配 | ✅ 未发现 | 分层单向；auth 表不入 TENANT_TABLES 复核 |
| 性能盲区 | ⚪ 未测 | 未排入 |
| 环境假设 | ❌ **命中 ×1** | P0-P2JWT-1：test profile 关闭覆盖检查掩盖默认配置启动崩溃 |

## 生产就绪评级（7 维 × 3 档）

| 维度 | 档位 | 证据 |
|---|---|---|
| 测试 + 回归 | Bronze | 单测全绿但两个 P0 在单测盲区；真环境 harness 首轮即击穿 |
| 契约 | Bronze | AC-JWT-12 安全语义运行时不成立（P0-P2JWT-2） |
| 安全 | Bronze | 防爆破/防枚举/脱敏/攻击面全部达标，唯重用兜底失效（P0-P2JWT-2 归安全维） |
| 无障碍 | 未评级 | 登录页未做浏览器级 a11y 实测 |
| 性能 | 未评级 | 未排入 |
| 可观测 | Silver | 锁定/重用事实日志可审计且脱敏 |
| 发布安全 | Bronze | jwt 切换路径第 5 步必失败（P0-P2JWT-1） |
| **总档（取最低）** | **Bronze** | **未达 Silver，不得交付商业生产** |

---

## 上线建议

**不通过（FAIL）** — P0 × 2 未清：
1. **P0-P2JWT-1**：jwt 模式默认配置启动必崩（§10.2 迁移路径不可用）；
2. **P0-P2JWT-2**：AC-JWT-12 全家吊销被事务回滚，泄露兜底静默失效。

修复后复验路径（脚本已固化，可例行）：
- 后端修探针 + 修重用吊销事务 → QA 复跑 `python outputs/p2jwt-acceptance/e2e_p2jwt_backend.py`（单轮 <1 分钟，默认配置启动 + 全 112 检查点）；
- 架构师裁决 P3-2（A.5 vs §4.2 #17 字面）与 P3-1（A.3 文字）；
- 前端无需返工（22/22 + 2523 全绿）。

Advisory A-2 执行记录：真库 E2E 已纳入本批并固化三套脚本（`e2e_p2jwt_backend.py` / `run_frontend_e2e.py` + `e2e_p2jwt_frontend.mts` / `e2e_p2d_backend_replay.py`），供后续每批例行复用。本轮实证：**回归全绿（103/103 + 2523 + 门禁 0/38）与真环境 2 个 P0 并存**——例行真环境 E2E 是唯一能拦住这两类失效的门。

---

# 复验轮（P2JWT-D recheck，2026-12-13）— VERDICT: PASS（可交付）

- 证据：`outputs/p2jwt-acceptance/recheck-round/`（recheck-console.log、jwt-e2e-result.json、bootchk-*.log、backend-*.log）
- 复验对象：P0-P2JWT-1 修复（`SigningKeyCoverageProbe` 按 §7.5/AC-JWT-24 双模式）+ P0-P2JWT-2 修复（`RefreshRevocationService` REQUIRES_NEW 独立事务）；JAR 2026-12-13 03:52 构建
- 纪律：同首验（一次性隔离栈、一次性凭据、零残留）；**本次 harness 已去掉 coverage-check workaround，jwt 模式以默认配置启动**

## P0 复验结论

| 项 | 结果 | 证据 |
|---|---|---|
| **P0-P2JWT-1 RECHECK：jwt 模式默认配置启动（覆盖检查 ON、无 workaround）** | ✅ **PASS** | `recheck-console.log`：jwt mode boots with DEFAULT config |
| bootchk A（等效复现）：jwt + users 空表 → 启动失败指名种子脚本，无密钥回显 | ✅ | `bootchk-*-jwt-noseed.log` exit=1，forbid-leak=CLEAN |
| bootchk C（等效复现）：release 存在 kid=qa-k1、active=qa-k2 → 启动失败列出 (tenant, kid) 对，S1 与 JWT_SECRET 零回显 | ✅ | `bootchk-*-jwt-kidmismatch.log` exit=1，forbid-leak=CLEAN |
| **P0-P2JWT-2 RECHECK：重用检测全家吊销持久化** | ✅ revoked_rows=3（DB 取证） | `recheck-console.log` |
| AC-JWT-12：轮换后最新 cookie 死亡 | ✅ 401 revoked_session | 同上 |

## A.5 竞速语义（重要澄清）

修复后竞速存在**两种契约合法的交织**，复验轮两轮各命中一种：
- **case 1（真同时竞速，round 12）**：败者走 `markRotated==0` 分支 → 401 `revoked_session`、**不**全家吊销、胜者新 cookie 存活、DB 零新增吊销（A.5 保护完好）✅
- **case 2（败者读到已轮换行，round 9）**：败者持 rotated token 复用 → 按契约 §4.2 #17 全家吊销且**持久化**（3→4）✅
- 两分支 DB 状态均与响应一致（401-无吊销回滚的 P0-2 形态不再出现）。round 10/11 的两次 A.5 FAIL 为 **QA harness 自身缺陷**（编辑时误删 winner-cookie 刷新调用，读了上游 stale 变量），已修正并在 round 12 全绿；非产品缺陷。

## 回归四件套（复验轮独立复跑）

| 项 | 结果 |
|---|---|
| mvn | **113/113**，BUILD SUCCESS，exit 0 |
| vitest | 全过（183 文件，exit 0） |
| npm build | exit 0 |
| 门禁 P0 | **P0 0 · P1 0 · 0/38**，exit 0 |
| harness 全量 | **116/116 检查点 PASS，VERDICT=PASS**（含 env 逐字节回归、fail-fast 6 场景、攻击面 9 向量、防爆破 DB 取证、跨租户 404、日志零泄漏） |

## 复验裁决

**PASS —— 两个 P0 已修复并经默认配置独立复验，可交付。** 生产就绪总档由 Bronze 升至 **Silver**（测试维度：真环境 harness 例行化；契约/安全维度：AC-JWT-12 运行时语义成立、§7.5 探针双模式落地）。建议：A.5 双分支语义（case 1 保护胜者 / case 2 按契约全家吊销）值得在 A.5 注记补一句，避免未来实现者误判其一为缺陷。
