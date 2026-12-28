# ADR-0021: env 模式退役勘误留痕（2026-12-21）

- 状态：已接受（主理人拍板「立批移除 env 模式」；本 ADR 落地 ADR-0020 E-3）
- 日期：2026-12-21
- 决策者：主理人（拍板退役）；架构师（契约签发权）
- 依据：[P5-SPEC-ENV-RETIREMENT.md](../specs/P5-SPEC-ENV-RETIREMENT.md)、[P2-SPEC-JWT.md](P2-SPEC-JWT.md) §7.2 Contract 阶段

## 背景

P2-SPEC-JWT §7.2 签发 Expand→Migrate→Contract 退役路径，Contract = P3 移除 env 模式与 `DIMLU_P1_TENANT_ID`/`USER_ID`。全局评审 F2 指出该承诺悬空（P3 spec 零命中、告警仍称"P3 将移除"、deployment.md 留回滚路径），主理人拍板立批移除。本 ADR 记录落地状态与删除清单。

## 落地状态

- `AuthModeGuard`：mode 只接受 jwt；其余取值（含 env）启动失败指名字段；删除 env 弃用告警与 env tenant/user 必填校验。
- `TenantInterceptor`：删除 env 注入分支；所有 `/api/**`（除 auth/internal/hooks）强制 Bearer。
- 6 个 Controller（Connection/DataQuery/DataRow/FlowRun/FlowWebhook/FlowWebhookIngress）：删除 env 404 降级门；鉴权统一由 TenantInterceptor + RoleAuthorizer 承担（jwt 401/403 为诚实边界，不伪造 404）。
- `RoleAuthorizer`：删除 env 直通分支。
- `JwtCodec`：删除 env 无密钥 500 的 env 语义（密钥由 guard 启动强制，恒可用；保留防御性 500 兜底但不再是 env 分支）。
- `SigningKeyCoverageProbe`：删除 env 注入租户来源，恒走 users 表逐租户迭代。
- 配置/部署：`application.yml` 删除 tenant-id/user-id 绑定、auth.mode 默认 jwt；compose 删除两变量透传；`.env.example`、deployment.md、seed-users.sql 清理 env 回滚措辞。

## 测试删除清单（删除已不存在行为的测试，非降低覆盖）

| 文件 | 删除内容 | 原因 |
|---|---|---|
| `AuthModeGuardTest` | `envModeRequiresTenantAndUser`、`envModeSucceedsAndEmitsDeprecationWarning` | 替换为 `retiredEnvModeFailsFast`（验证 env 启动失败） |
| `TenantInterceptorAuthModeTest` | `envModeInjectsFromPropertiesIgnoringBearer`、`envModeSkipsAuthPathsUnchanged`、`envInterceptor()` | env 注入分支已删除 |
| `ApiKeyThreeStateDispatchTest` | `envModeWithApiKeyReturns401...`、`envModeWithoutKeyKeepsP1Behavior...`、`envInterceptor` | env 模式开放面关闭/直通语义已删除 |
| `DataRowApiTest` | `keyStateIsHiddenByC7GateAndEnvModeDataPlaneUnavailable`、`envMvc`、`envGuard()` | env 404 门已删除 |
| `DataRowExportApiTest` | env 404 断言段、`envMvc`、`envGuard()` | 同上 |
| `ConnectionEndpointApiTest` | `envModeConnectionEndpointsAreHidden`、`envMvc`、`envGuard()` | 同上 |
| `FlowRunApiTest` | `envModeIs404Everywhere`、`envMvc`、`envGuard()` | 同上 |
| `FlowWebhookApiTest` | `envModeBlocksManagementWith404`、`envManage`、`envGuard()` | 同上 |
| `FlowWebhookIngressApiTest` | `envModeBlocksIngressWith404`、`envGuard()` | 同上 |
| `SigningKeyCoverageProbeTest` | `envModeBehaviorUnchangedPassAndClear`、`envModeMissingKidFailsWithUnwrappedMessage`、`envProps()` | env 探针路径已删除 |
| `SigningKeyRingTest` | `probeProps` 改 jwt 模式、`noUsers()` → `oneProbeUser()` | 探针恒走 jwt 逐租户路径 |
| `Fakes` | `envRoleAuthorizer()` 改为 mock 直通（不再构造 env guard） | 保持 standalone 控制器测试的直通语义，不依赖已删除的 env 模式 |

后端测试数 327 → 315（-12 env 用例），全绿。

## 验收

- 后端 315/315、前端 tsc 0 / build 通过、门禁 P0 0/38、E/G 双基线全过、真库 E2E 19/19（jwt 栈，A-2 含）。
- 生产代码与配置 `Mode.ENV` / `mode=env` / `DIMLU_P1_TENANT_ID` / `DIMLU_P1_USER_ID` 零命中（deployment.md 历史实录表格除外，已标注失效）。

## 边界与纪律

- 本批**不改 jwt 行为**——登录/刷新/登出、Bearer 强制、role claim、租户隔离逐字节不变；真库 E2E 19/19 即证据。
- env 404 降级删除后，jwt 的 401/403 即诚实边界，对齐全项目「状态面谎言不可文档化治愈」纪律。
- deployment.md §12.2 表格为 P2 历史实况，保留不删，以本 ADR 与其段落说明标注失效——符合决策留痕纪律。

## 关联决策

- 落地 ADR-0020 E-3；替代 `P2-SPEC-JWT.md` 的 env 双模式承诺；上游认证决策为 ADR-0008，下游 RBAC 仅跑 jwt 路径见 ADR-0017。
