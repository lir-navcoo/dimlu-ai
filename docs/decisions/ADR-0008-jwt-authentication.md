# ADR-0008: JWT 认证架构——双 token、auth.mode 双模式与 env 注入退役

- 状态：已接受（主理人 2026-12-13 签字；配套契约 §16 六项拍板全部按倾向签定，契约锁定；起草：首席架构师 高见远）
- 日期：2026-12-13
- 决策者：首席架构师（契约签发）；主理人评审
- 适用范围：Dimlu P2 认证与多租户路由、用户数据模型、token 生命周期、认证密钥治理、env 注入模型退役

## 背景

P1-SPEC §1.3 显式接受「无认证」风险：`tenant_id`/`user_id` 从 env 注入，并承诺「上线到多租户环境前必须关闭此风险，P2 补 JWT」。P2 批次 2 要求兑现该承诺。现状：`TenantInterceptor` 从 `DimluProperties` env 注入（`WebConfig:21` 拦截 `/api/**` + `/internal/**`），`TenantContext` 是唯一上下文汇聚点，`TenantLineInnerInterceptor` 对 6 张业务表统一注入租户过滤；无用户表（`user_id` 是 env 常量 UUID）；前端 `client.ts` 无认证头；E08 豁免注释 7 处。

## 决策

1. **双 token**：access 为无状态 JWT（HS256，TTL 900s，claims `sub`/`tid`/`iss`/`aud`）走 `Authorization: Bearer`；refresh 为不透明 256-bit CSPRNG 随机值（TTL 7d）走 HttpOnly+Secure+SameSite=Strict Cookie（`Path=/api/v1/auth`），DB 只存 sha256，可吊销可轮换；轮换后旧值再用触发重用检测 → 吊销该用户全部活跃 refresh。
2. **用户模型**：新表 `users`（bcrypt cost 12，username 全局唯一不含 tenant_id，登录成功后服务端从用户行解析租户）+ `refresh_tokens`；**无注册端点**，初始用户走幂等种子脚本，且种子用户 id 显式取存量 `DIMLU_P1_USER_ID` 的 UUID（存量 `draft.user_id`/`activated_by` 归属连续，零数据迁移）。
3. **多租户路由只换注入来源**：`TenantInterceptor` 按 `dimlu.auth.mode` 分派（`env` = P1 行为逐字节不变；`jwt` = 验证 Bearer 后 `TenantContext.set(tid, sub, requestId)`）；`TenantContext` 签名、`TenantLineConfig`、`WebConfig`、全部 Repository 零改动。jwt 模式下禁止 `DIMLU_P1_TENANT_ID`/`USER_ID` 共存（防双权威降级歧义）。
4. **env 注入退役走 Expand→Migrate→Contract**：本批默认 `env`（存量部署升级零动作）；切 jwt 是部署方显式操作（种子 → 密钥 → 开关）；env 模式自本批起启动输出弃用告警；P3 单独发布移除 env 模式。
5. **认证密钥独立于 bundle 签名密钥**：`DIMLU_P2_JWT_SECRET`（≥32B CSPRNG，治理规则对齐 ADR-0005 决策 3），不与 `DIMLU_P1_SIGNING_SECRET` 共用——泄露域隔离、轮换节奏解耦。**不引入 JWT kid 环**：token 全部短命，历史 token 非不可变资产，轮换=全员重登即可；kid 机制是 ADR-0005 为「历史 bundle 永远可验签」服务的，无 JWT 对应消费者（孤儿能力纪律）。
6. **防爆破**：账号维度锁定（连续 5 次失败锁 15min，`users.failed_attempts`/`locked_until`），登录失败统一文案不区分原因、锁定态不外泄（防枚举）；IP 维度限流不做，解除条件显式登记（公网暴露或开放注册时必须回契约补签）。

## 后果

- **变容易的**：多租户部署解锁且存量单租户零动作升级；登出真失效（refresh 即刻吊销）；refresh 泄露有竞速兜底；认证上下文下游（SQL 隔离、越权 404 语义）全部复用既有实现。
- **变困难的**：`users`/`refresh_tokens` 必须留在租户拦截器集合之外（否则登录路径在无租户上下文时崩溃——已写进契约 §3.5 已知坑）；access 登出后 ≤15min 残留与 disabled 用户短窗口（显式接受并登记）；前端增加单飞刷新与 401 跳登录逻辑；配置面 +3（mode、JWT secret、种子脚本）。
- **引出的新决策**：P3 Contract（移除 env 模式与 `DIMLU_P1_TENANT_ID`/`USER_ID`）；未来第三方验证 token 需求出现时切 RS256 并新建 ADR；公网化时 IP 限流与开放注册回签。

## 备选方案

| 方案 | 为什么没选 |
|---|---|
| 单长 JWT（如 8h，无 refresh） | 登出无法真正失效（安全基线硬要求）；吊销只能靠黑名单表，等于变相 session |
| 服务端 session（Redis） | 每请求一次查库；Redis 从缓存依赖升级为认证强依赖，故障域扩大 |
| Spring Security 过滤器链 | 单 JAR 内网产品的重型改造；与既有拦截器双轨并存制造两个安全边界 |
| RS256 | 签发与验证同一 JVM，非对称签名无对应问题；触发条件已登记 |
| 复用 bundle HMAC 密钥 / 复刻 kid 机制 | 泄露域耦合；kid 台账无消费者 |
| 直接切换（无双模式） | 发版与运维改造绑死同一窗口，违背 Expand→Migrate→Contract |

## 关联决策

- P1-SPEC §1.3（env 注入显式风险）：本决策兑现其「P2 补 JWT」承诺；AC-17 在 env 模式下继续有效。
- ADR-0005（签名密钥生命周期）：密钥治理规则（CSPRNG ≥32B、fail-fast、不入仓/日志/前端）对齐复用；kid 机制**不**复用于 JWT（本 ADR 决策 5）。
- ADR-0003（基础设施栈）：不新增 Redis 认证依赖、不引入外部 IdP，单 JAR 约束保持。
- 契约文件：`docs/specs/P2-SPEC-JWT.md`（端点/字段/错误码/token 语义唯一签发处）。
