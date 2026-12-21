# P5 Spec · env 认证模式退役（Contract 阶段）

> 状态：契约签发（主理人拍板「立批移除 env 模式」；ADR-0020 E-3 登记）
> 日期：2026-12-21
> 前置：[P2-SPEC-JWT.md](P2-SPEC-JWT.md) §7.2 Expand→Migrate→Contract 退役路径、[ADR-0020](../decisions/ADR-0020-review-errata-20261220.md) E-3
> 本批 = Contract 阶段：移除 `env` 模式与 `DIMLU_P1_TENANT_ID` / `DIMLU_P1_USER_ID` 注入项，兑现 P2-JWT §7.2 承诺。

## 1. 范围与边界

- **做**：移除 `auth.mode=env` 分支；`auth.mode` 只接受 `jwt`；移除 `DimluProperties.tenantId/userId` 两个注入项及其 fail-fast 校验；清理所有 env 降级语义（Controller 的 env 404、JwtCodec 的 env 500、TenantInterceptor 的 env 注入分支）；清理配置/文档/tests 中的 env 残留。
- **不做**：不改 jwt 模式的任何行为（登录/刷新/登出、Bearer 强制、role claim、租户隔离逐字节不变）；不引入新认证模式；不改数据/流程/前端业务功能。

## 2. 契约决策（降级语义替代）

原 env 模式的降级语义在 C4/C5/C6 被反复用作"数据面不可用时诚实 404"。移除后，这些语义必须替换为 jwt 模式下的等价诚实表达，**不得静默放行**：

| 原 env 分支 | 位置 | 替代语义 | 理由 |
|---|---|---|---|
| `TenantInterceptor` env 注入 (`TenantContext.set(envTenant, envUser)`) | TenantInterceptor.preHandle | 删除分支；所有 `/api/**`（除 auth/internal/hooks）强制 Bearer，无 token → 401 `MISSING_TOKEN` | Contract 后不存在无凭证注入面 |
| 数据面 `env 模式 404`（DataRow/DataQuery/Connection/AppMembership/Membership 等） | 各 Controller `if mode==ENV → notFound` | 删除 env 判断；统一走 jwt 用户态鉴权（无 token 401 / 角色不足 403）。数据面仍只认 jwt 用户态，key 态由开放面门 404 保持不变 | env 模式已无，404 降级无对象；jwt 既有鉴权即诚实边界 |
| `JwtCodec` env 无密钥 → 500 `INTERNAL_ERROR` | JwtCodec.encode/refresh | 删除 env 分支；密钥由 AuthModeGuard 启动时强制（缺失/熵不足 fail-fast），运行期恒有密钥 | 500 分支在 Contract 后不可达 |
| `AuthModeGuard` mode=env 弃用告警 | AuthModeGuard 构造 | 删除 env case；非法 mode（含 env）→ 启动失败指名字段与「仅允许 jwt」 | 告警是 Migrate 阶段产物，Contract 后 env 是非法配置 |
| `AuthModeGuard` env 必填 tenant/user 校验 | requireEnvInjection | 删除；jwt 模式禁止设置 tenant/user（AC-JWT-18）保留 | 防双权威纪律不变 |
| 前端 env 模式「永不触发登录页」 | P2-SPEC-JWT §9（既有登记） | 前端本就按 401 触发登录；Contract 后所有部署都走 jwt，行为一致 | 无需前端改动 |
| `/internal/health` tenantContext 诊断 env 取值 | P2-SPEC-JWT §7.3 | jwt 模式恒 `none`（既有行为），删除 env 分支描述 | 诊断字段不变 |

## 3. 配置与部署清理

- `application.yml`：`dimlu.auth.mode` 默认值改为 `jwt`（或去掉默认值、由 AuthModeGuard 强制）；删除 `tenant-id`/`user-id` 的 env 占位符绑定。
- `docker-compose.yml`：删除 `DIMLU_P1_TENANT_ID` / `DIMLU_P1_USER_ID` 透传；`DIMLU_AUTH_MODE` 可选保留但仅接受 jwt（或移除，默认 jwt）。
- `.env` / `.env.example`：删除 tenant/user 两行及其回滚注释；`DIMLU_AUTH_MODE` 固定 jwt 或删除。
- `docs/deployment.md`：删除 env 回滚路径；种子用户改为 jwt 模式唯一开户方式（seed-users.sql）。
- `db/seed-users.sql`：删除"env 模式存量 UUID 对齐"的回滚注释（jwt 模式仍要求显式 id/tenant_id 以保 draft.user_id 归属连续——保留该纪律，仅去掉 env 回滚措辞）。

## 4. 测试体系适配（关键）

现状：
- `application-test.yml` 设 `tenant-id`/`user-id` 且未设 `auth.mode` → 默认 env。
- 14 个 MockMvc 测试用 `standaloneSetup` 手动注入 `envGuard()`/`jwtGuard()`，不注册 TenantInterceptor。
- 24 个测试直接 `TenantContext.set()` 调 Service/Controller，不经拦截器。

适配策略（**不改 24 个直接设 TenantContext 的测试**）：
1. `application-test.yml`：删除 tenant-id/user-id，设 `auth.mode=jwt` + `jwt-secret`（测试固定值 ≥32B）。
2. 测试 helper 中的 `envGuard()` 构造：改为 `jwtGuard()`（若测试本身是产品行为测试）；专门测"env 404 降级"的用例（如 DataRowApiTest 的 `envMvc`、ConnectionEndpointApiTest 的 env 分支）**删除**——env 模式已不存在，这些用例测的是已删除行为。
3. `TenantInterceptorAuthModeTest`：env 模式相关用例删除，保留 jwt 模式用例（garbage token / 无 token / 有效 token）。
4. `AuthModeGuardTest`：env 相关断言改为「mode=env 启动失败」。
5. `ConfigBindingJwtModeTest`：不变（已测 jwt）。

## 5. 验收标准

- 后端全量测试通过（原 327，删除 env 用例后数量下降属预期，需登记删除清单）。
- 前端 `npx tsc --noEmit`、全量 vitest、build 链通过。
- 真库 E2E（`.github/workflows/e2e.yml`）19/19 通过（其栈已用 jwt 模式，不受影响）。
- 工程门禁 P0 0/38、E/G 双基线全过。
- 全仓 grep `Mode.ENV` / `mode=env` / `DIMLU_P1_TENANT_ID` / `DIMLU_P1_USER_ID` 在生产代码与配置中零命中（测试删除清单除外）。

## 6. 决策留痕

- 本契约是 ADR-0020 E-3「env 移除批需先契约处理降级语义替代」的落地。
- env 404 降级语义删除后，jwt 模式的 401/403 即诚实边界——**不伪造 404、不静默放行**，对齐全项目「状态面谎言不可文档化治愈」纪律。
- 测试删除 env 用例属「删除已不存在行为的测试」，不是降低覆盖；删除清单写入 ADR-0021 勘误留痕。
