# QA-REPORT — JWT 模式切换部署验收（越权矩阵 + 加固回归）

- 验收人：测试工程师 严过关（mvp-dev-expert-team-qa）
- 日期：2026-12-14
- 环境：真部署栈 http://localhost:80（Nginx → 六服务，全 healthy），`DIMLU_AUTH_MODE=jwt`
- 契约：`docs/specs/P2-SPEC-JWT.md`（AC-JWT）+ `docs/deployment.md` §12.2/§12.3
- 方法：新鲜视角独立执行，QA-owned harness `qa_jwt_harness.py`（stdlib + bcrypt），**84/84 PASS，verdict=PASS**
- 证据：`qa-jwt-evidence.json` / `qa-jwt-steps.log`（本目录）
- 凭据纪律：密码经运行时环境变量注入；JWT secret / PG 密码仅运行时从 .env 读入内存；token/cookie 值全部动态加池脱敏。已用正则复检证据文件零泄漏（`xULLDk|eyJhbGciOi|dimlu_refresh=<长值>` 均 0 命中）。报告内一律 `<redacted>`。

## 裁决：**通过（无 P0，无 P1）**

## 1. 登录与 token 语义（AC-JWT-01/02/03）

| 项 | 结果 | 证据 |
|---|---|---|
| 登录 200 形状 | PASS | `{accessToken, tokenType:"Bearer", expiresIn:900, user{id,username,tenantId}}` |
| Set-Cookie 属性 | PASS | `HttpOnly; Secure; SameSite=Strict; Path=/api/v1/auth; Max-Age=604800` 逐项核对 |
| claims | PASS | header `HS256` 无 kid；`sub`=users.id、`tid`=users.tenant_id（均为 UUID）；`iss=dimlu`、`aud=dimlu-api`、exp-iat=900 |
| 错误密码 | PASS | 401 `UNAUTHENTICATED` reason=`bad_credentials` message=「账号或密码错误」 |
| 用户不存在 | PASS | 与错误密码响应**逐字节一致**（mod requestId；envelope 每请求 requestId 本就不同，语义字段零差异） |
| 形状校验 | PASS | 密码 73 字符 → 400 `VALIDATION_FAILED`；username 不匹配 pattern → 400；缺 password → 400 |
| DB 密码哈希 | PASS | `$2b$12$`、60 字符（AC-JWT-19 cost 12） |
| 种子用户 UUID 对齐 | PASS | users.id=34195c3e-cd91-4cd3-bc3c-ab07909e512c == 存量 `DIMLU_P1_USER_ID`；tenant==存量 `DIMLU_P1_TENant_ID`（AC-JWT-21） |
| 5 次失败锁定 | PASS | 见 §2 末行（在临时用户上测，admin 从未被锁） |

## 2. 越权矩阵（AC-JWT-05/06/07/08/09/10）— 核心项

| # | 场景 | 结果 |
|---|---|---|
| 1 | 无 token GET /apps | 401 `missing_token` + `WWW-Authenticate: Bearer` |
| 2 | **伪造 X-Tenant-Id/X-User-Id 头注入（无 token）** | 401 `missing_token` — env 注入通道已不存在 |
| 3 | 有效 token + 伪造 X-Tenant-Id | 200，头被忽略，tid 是唯一权威（AC-JWT-09） |
| 4 | 篡改签名（payload 中点字符翻转） | 401 `invalid_token` |
| 5 | 错误密钥自签 token | 401 `invalid_token` |
| 6 | `alg:none` | 401 `invalid_token` |
| 7 | **过期 token**（真实密钥签名 + exp=-60s，免 15min 等待） | 401 `expired_token` |
| 8 | 缺 `tid` claim | 401 `invalid_token`（AC-JWT-08） |
| 9 | `sub` 非 UUID | 401 `invalid_token`（AC-JWT-08） |
| 10 | 同租户多 app 交叉读（m1/m2 互读） | 200 正确 |
| 11 | 不存在 app | 404 `NOT_FOUND` |
| 12 | **B 租户有效 token 访问 A 租户 app / releases / PATCH / DELETE** | 全部 404 `NOT_FOUND`（AC-JWT-10，真实双租户实测：临时建 B 租户用户，测毕硬删，`temp_users_left=0`） |
| 13 | B token + 伪造 A 租户 X-Tenant-Id 头 | 仍 404 — 头不构成权威 |
| 14 | B 列表 apps | `total=0`，无 A 租户行泄漏 |
| 15 | A token 访问 B 租户 app | 404 `NOT_FOUND`（双向） |
| 16 | 锁定（B 用户 5 次失败） | `locked_until` 置位、剩余 900s；锁定期正确密码 401 与普通失败逐字节一致（mod requestId）；成功登录重置 `failed_attempts=0` |

**双权威回归**：`.env` 中 `DIMLU_P1_TENANT_ID/USER_ID` 零活跃行（仅注释）；core 日志无 AuthModeGuard/双权威告警（AUTHCFG-04）。

## 3. refresh 流程（AC-JWT-11/12/13）

| 项 | 结果 | 证据 |
|---|---|---|
| 轮换 | PASS | 200 新 accessToken（claims 不变）+ 新 Set-Cookie，值不同 |
| 旧行 rotated_at | PASS | DB `rotated_at IS NOT NULL` 行数 ≥1 |
| **重用检测** | PASS | 旧 cookie 复用 → 401 `revoked_session`；DB 该用户 `revoked_at` 持久化（未过期被吊销 8 行、活跃 0 行）；轮换出的继任 cookie 同样 401 — 全家吊销成立且**经 restart 仍持久** |
| 登出 | PASS | 200 + Set-Cookie `Max-Age=0`；logout 后原 cookie refresh → 401；无 cookie 重复 logout → 200 幂等 |

## 4. restart 策略 + 持久性（§12.3 / AC-JWT 部署项）

- `docker inspect` 六服务 RestartPolicy **全部 = unless-stopped**，全 healthy（restart 前 + 后）。
- `docker restart dimlu-core` → **≤6s 自动恢复 healthy**（无人工干预）。
- 重启前创建的 app / draft / release / bundle 带 token 全部可读；**access token 与 refresh cookie 均跨重启有效**（DB 持久化 + 签名密钥稳定）。

## 5. 全链回归（真部署、经 Nginx、compile.mode=structural）

登录 → 建 app(201) → PUT draft If-Match v1(200) → 冻结 revision(**`gateResult=structural-pass`**，符合 P1-SPEC §4.2 #5 契约位置) → 发布 release + Idempotency-Key(201) → pointer(200) → GET bundle(200，`releases/1/bundle`)。全 2xx。

## 覆盖四态

| 领域 | 状态 |
|---|---|
| 登录/token 语义、越权矩阵、refresh 全流程、restart、持久性、全链回归 | 已检查（84 步全过） |
| AC-JWT-18 双权威启动失败（设置 env 变量应拒启） | **未在运行栈实测**（需改 .env 重启核心，属破坏性演练，超本批范围）；以「.env 零活跃行 + 日志无告警 + AuthModeGuard 代码在启动路径」间接覆盖。如需实测建议运维窗口执行 |
| AC-JWT-16 env 模式逐字节回归 | 未检查（栈已切 jwt，回切属破坏性操作；P2JWT-B 批已有 env 回归证据） |
| AC-JWT-14 前端单飞刷新 UX | 未检查（后端契约已验：refresh 端点行为正确是单飞的前置；浏览器层属 UI 验收轮） |

## 发现项（均为 P2/观察，不阻断）

1. **P2**：`requestId` 使 401 响应做不到字面逐字节一致；契约「逐字节一致」应理解为 mod requestId（语义字段逐字节一致）。建议架构师在契约里注记一句，避免后续验收者误判。
2. **观察**：users/refresh_tokens 表中残留运维冒烟期的历史 refresh 行（已过期/已吊销），属正常生命周期产物，GC 脚本（`gc-refresh-tokens.sh`）可清理，无风险。
3. **观察**：过期 token 验证采用「运行时读 .env 密钥本地签发 exp=-60s token」方式，等效于真 15min 等待且免阻塞，方法已留痕于证据（步骤 `AC07-method-note`）。

## 结论

JWT 模式部署验收**通过**：越权矩阵（含真实双租户 404、头注入、伪造/篡改/过期 token）、refresh 轮换/重用检测/登出、restart 自愈、跨重启持久性、全链发布回归全部 PASS。栈保持运行、源码/文档零改动、无 git 提交。

— 严过关
