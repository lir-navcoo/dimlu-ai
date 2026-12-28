# C4 RBAC + 共编 独立验收报告（QA 严过关）

- 日期：2026-12-17
- 验收对象：`D:/Projects/dimlu-ai`（dimlu-core 后端 + 前端），契约 = `docs/specs/P4-SPEC-RBAC.md`（锁定版）+ ADR-0017（已接受）
- 验收方式：新鲜视角独立复验，不采信前后端自检结论。静态机械核查 + 隔离栈真实 HTTP 实测 + 破坏性迁移重放
- 隔离栈：一次性容器 `qa-c4-pg`(postgres:16.16, :55432) / `qa-c4-redis`(:55433) / `qa-c4-rustfs`(1.0.7, :55434)，后端 jar 以 jwt 模式(:55435)与 env 模式(:55436)各起一实例，与共享 dimlu 栈零接触；**验收后已全部清理（0 容器残留、0 端口残留）**。凭据一次性生成、不入 git/不入日志/不入本报告

---

## 一、裁决

**VERDICT: PASS —— 有条件放行项 0，P0 = 0，P1 = 0，P2 登记 2 条（见 §五）。AC-RBAC-01..33 全部有证据，未发现任何阻断缺陷。**

## 二、回归四件套（真实输出）

| 项 | 结果 | 证据 |
|---|---|---|
| mvn test（后端全量） | **261/261 PASS，0 fail，0 skip** | `mvn-test.log`（Tests run: 261, Failures: 0, Errors: 0, Skipped: 0; BUILD SUCCESS） |
| vitest（前端全量） | **2652 passed / 3 skipped（0 fail）**，199 文件 | `vitest.log`；3 个 skip 为存量基线（data-definition-authoring ×2、project-storage-acceptance ×1，均非本批文件） |
| npm run build | PASS（BUILD_EXIT=0） | `npm-build.log` |
| tsc --noEmit | PASS | `tsc.log` |
| 工程门禁 gates_engineering.py | **38/38 PASS，P0 0，P1 0** | `gates-engineering-p0.log` / `gates-engineering-full.log` |
| G 系列门禁（gates.py emoji/color/filesize/fontsize/radius/testdishonest） | 命中项**全部为存量基线**，与本批 58 个变更文件零交集（逐条核对 g01/g02/g03/g06/g07/g10 输出无 rbac/membership/新文件命中） | `g01.log`...`g10.log` |

## 三、测试完整性反作弊

| 检测项 | 结果 |
|---|---|
| 测试文件删除 | 无（本批无测试文件删除） |
| skip/xfail 新增 | 无（backend diff 无 @Disabled/@Ignore/@Tag 新增；前端 3 skip 为存量） |
| 断言弱化 | 无。前端唯一测试改动 `tests/project-storage-app.test.tsx` 断言数 3→5（增加 currentVersion 断言与按钮数断言），且改期望附 Spec 依据（P4-SPEC-RBAC §8.3：PUT 409 走二选一弹层，原三选一只服务导入路径）——合规的契约变更同步，非凑绿 |
| 硬编码断言 | 未发现（断言值与 Spec 字段一致） |
| 框架配置篡改 | 无（package.json/pom test 配置零变更） |

## 四、逐项验收（AC-RBAC-01..33）

### 静态机械核查
| AC | 项 | 结论 | 证据 |
|---|---|---|---|
| AC-01 | users.role/app_membership.role 双 CHECK + DEFAULT 承接 | ✅ 迁移重放实测：存量 3 行全 admin、行数不变；非法 role 插入被 CHECK 拒绝 | `mig-evidence.log`（A1/A9 断言） |
| AC-13 | 角色判定 + membership 读取单点 | ✅ `check-rbac-single-point.py` 复跑 OK（角色字面量白名单仅 RoleAuthorizer/JwtCodec/ReservedAppKey；app_membership 引用面白名单 8 文件） | `rbac-single-point.log` |
| AC-25 | app_membership 进 TENANT_TABLES、复合键 tenant_id 打头 | ✅ DDL 逐字段核对（uq_membership_user_app / fk_membership_app 复合外键） | `p4-b5-rbac-expand.sql:13-30` |
| AC-26 | revision/release 零 DDL 变更 | ✅ git diff schema.sql 仅 users.role/app_membership/audit/draft 索引，revision/release 表定义未动 | git diff |
| AC-30 | 单文件 ≤300 行、lucide-react、无 emoji 图标 | ✅ 16 个后端新文件 + 3 个前端新文件全部 ≤181 行；图标 AlertTriangle/Upload/X 均为 lucide-react | wc -l 输出（本报告 §四.5） |
| AC-31 | 无权限表达式/策略引擎/DB 存矩阵/deny | ✅ pom/package.json 无 casbin/SpEL/policy-engine；矩阵硬编码 RoleAuthorizer 16 行 EnumMap；无 deny 分支 | grep 输出 |
| AC-22 | extensions 零新增命名空间 | ✅ 本批 diff 中 extensions 相关无新增 | git diff |
| AC-32 | #34/auth 三端点//internal/** 认证域零变化 | ✅ FlowWebhookIngressController(#34) 0 处 authorizer；auth 三端点 0 处；flow-webhook 管理端点(#31–33) 按 webhook:manage 挂接（N-8 注记与实现一致） | grep FlowWebhookIngressController = 0 |
| AC-33 | openapi.yaml #35–37/FORBIDDEN/RoleClaim/Member 逐字段一致 | ✅ 三 path + Forbidden response(data.permission) + RoleClaim enum[admin,editor,viewer] + Member(userId/role/createdAt/updatedAt) + MemberPage(items/total/page/limit/hasMore) + login user.role + refresh role 全部在位 | `docs/api/openapi.yaml:1015-1330` 区段 |

### 破坏性迁移重放（隔离库，AC-21）
- 旧态模拟（drop RBAC 增量 + 重建 uq_draft_owner + 多稿数据：appA 3 份活跃稿/1 份已软删、appB 并列 updated_at tie）→ `p4-b5-rbac-expand.sql` 执行 → 9 组 SQL 断言全过 → **二次重放幂等通过**。
- 断言覆盖：survivor=updated_at 最新（a03）；tie 场景 created_at DESC 决出（b01 存活、a06 软删）；被合并稿行保留可恢复；survivor version/document_hash 逐字节不变；uq_draft_app 换绑且拦截同 app 第二活跃稿（unique_violation）；每 app 活跃稿 ≤1。
- 证据：`mig-1-prestate.sql`、`mig-2-verify.sql`、`mig-evidence.log`（ALL-MIGRATION-ASSERTIONS-PASSED ×2）

### 隔离栈真实 HTTP 实测（jwt 模式，60 项全 PASS）
证据：`qa-live.mjs` + `live-http-results.log`（60 [PASS]，exit 0）；审计直查见 `qa-live` 后的 psql 输出（已抄录本节）

**权限矩阵抽验 13 点 × 3 角色（超出 ≥8 点要求）**：
| 点 | admin | editor | viewer |
|---|---|---|---|
| #1 建应用 | 201 | 403{app:manage} | 403{app:manage} |
| #3 PUT draft | 2xx | 2xx | 403{draft:write} |
| #4 GET draft（共享稿） | 2xx | 2xx | 200（owner 键解除，viewer 可读） |
| #12 目录 | 200 | 200 | 200（可见全部 app，membership 不限可见性） |
| #19 建 API Key | 2xx | 403{apikey:manage} | 403{apikey:manage} |
| #22 业务行写 | — | 非403 | 403{data:write} |
| #23 业务行读 | — | — | 非403 |
| #28 flow run | — | 非403 | 403{flow:run} |
| #29 flow 历史 | — | — | 非403 |
| #35 members 列表 | 200 分页形态 | 403{user:manage} | 403{user:manage} |
| #36 members upsert | 200 | 403{user:manage} | — |
| 403 体 | 均只含 data.permission 权限点，**不含角色名/membership 状态** | 同 | 同 |

**防自利升级（P0 级攻击面，AC-15）**：租户 viewer 授 app membership admin 后（effective=admin），调 #35 → 403{user:manage}、#36 → 403{user:manage}——**app 级 admin 无法管理授权面，授权自我繁殖路径被封死**，且被拒 403 落审计。

**membership 三件套（AC-14/17/18）**：#36 新建/变更(editor→admin)/复活(软删后重授) 三形态实测 200；同 role 幂等重放 noop（updatedAt 不变）；role 非法值 400；#37 摘除 200 {userId} → 二次 404；分页 page/limit 越界 400 不 clamp、hasMore 正确；目标跨租户用户/不存在用户统一 404 无泄漏。

**审计（AC-16，psql 直查 app_membership_audit 15 行）**：
- old→new diff 正确：upsert NULL→editor、editor→admin、editor→viewer、admin→admin(noop 照记)；remove viewer→NULL
- 被拒操作落库：403×1（防自利升级攻击）、404×4（重复摘除/跨租户目标/不存在目标）
- request_id 零空值；表无 UPDATE/DELETE 代码路径（AppMembershipAuditMapper 仅继承 insert）

**单调取大（AC-06/07/24）**：租户 viewer + app membership editor → 该 app 写稿即时生效（不重登、同 token），其他 app 仍 403；租户 admin + membership viewer → 仍 admin（max 不降权）。

**共编冲突（AC-19/20）**：两 editor 同稿，后到者 409 REVISION_CONFLICT + currentVersion；**覆盖路径** = 以 currentVersion 重发 200，GET 证实覆盖内容生效；以旧版本再发仍 409；**让步路径** = GET 拉到服务端最新稿。#11 import：同 Idempotency-Key 重放 200 noop（共编穿插后仍 noop——幂等链不受共编影响）；不同 key 同 schema → 409 hash 冲突（幂等键隔离正确）。

**claim 语义（AC-08/09/24）**：同密钥手签缺 role claim 旧 token → 401 invalid_token（不降级 viewer）；role=superadmin → 401。部署面 SQL 降权 admin→viewer 后 refresh → 响应 role=viewer 且新 token 生效（15 分钟窗口下界实测）；refresh token 轮换（旧 cookie 重放 401 revoked_session）附带验证通过。

**key 态（AC-12）**：#35/#36/#37 key 态全 404（不进开放面）；key 写共享稿走同一乐观锁链非403；key 调非开放面端点 404 不变。

**403/404 二分（AC-10）**：T2 租户 admin 操作 T1 app → 404；跨租户读稿 404 与不存在 app 404 除 requestId 外逐字节同形；#35 对跨租户 app 404（app 归属前置）。

**env 直通（AC-11，第二实例 ：55436）**：无认证建应用 201、#35 members GET 200、draft PUT 200；env 租户 app_membership 0 行（RoleAuthorizer env 分支直通、不查 membership——代码+运行双证）。

### 前端（AC-27/28 + §9）
- `CoEditConflictDialog.tsx`（107 行）：两动作（覆盖/让步），无自动重试、无静默覆盖、不显示对方身份；让步破坏性动作有二次确认；焦点管理（冲突出现聚焦首按钮）。文案基线「他人已保存新版本」在位
- `permissions.tsx`（62 行）：useAuthRole/useViewerReadOnly/useCanPublish 只消费租户级 role，不维护 membership 副本；ForbiddenNotice viewer 文案「当前账号为只读角色」、不跳登录不清数据
- RBAC 测试文件 5 个 50 用例全过：`rbac-coedit-conflict.test.tsx` 覆盖「提供且仅提供覆盖/让步两动作(AC-27)」「覆盖重发 use-local / 让步确认后 keep-server 双路径」「键盘可达」；`rbac-role.test.ts` 13 例、`rbac-client.test.ts` 7 例（409/403/role claim 门控）、`rbac-visibility.test.tsx`、`project-storage-app.test.tsx`
- 证据：`vitest-rbac.log`（5 files / 50 tests passed）

## 五、发现项登记（P2，均不阻断）

| ID | 级别 | 发现 | 判断依据 | 建议 |
|---|---|---|---|---|
| F-1 | P2 | #36 upsert 被拒 403 的审计行 target_user_id 记录的是调用方传入目标（合法），但 #35 列表 403 不落审计 | 实现注记 N-5 已如实登记（action 语义=变更动作、target NOT NULL 约束，#35 只读无 target 可记），与 AC-16 断言范围（#36/#37）一致；不为凑数伪造 target 是正确取舍 | 后续若需要 #35 审计，回 Spec 扩展 action 枚举（列表访问审计），本批不改 |
| F-2 | P2 | G10 基线存在 3 个 it.skip（存量文件，非本批） | 变更文件清单与 skip 文件零交集；G 系列全部命中均为存量基线（G02 599 处硬编码色值等），本批 58 文件未新增任何命中 | 按既有 baseline 治理节奏处理，不属本批验收范围 |

**需浏览器实测项**：本批无 UI 门禁列「需浏览器实测」的 9 条新增（视觉类门禁跑的是静态子集；冲突弹层的浏览器级 E2E 由组件级测试覆盖（50 例），真实多浏览器多断点截图不在本批范围——本批前端改动为 1 弹层 + 1 兜底条 + 显隐，无新布局面）。

## 六、失效模式核对（逐类）

| 失效类 | 用例 | 结果 |
|---|---|---|
| 静默逻辑 | 迁移 tie 场景/边界值（limit>100、page=0、同 role noop） | ✅ |
| Happy-path 偏差 | 每条成功流配失败流（403×13 点、404 二分、二次 404） | ✅ |
| 并发竞态 | 同稿双 editor 409 链、import 幂等重放、#37 条件更新二次 404 | ✅ |
| 静默吞异常 | 防自利升级 403 落审计、被拒 404 落审计、refresh 旧 cookie 401 revoked_session | ✅ |
| 环境假设 | 缺 role claim → 401 fail-closed；env 直通零变化（实测） | ✅ |
| 幻觉依赖 | 无新依赖（前端零新依赖契约 + pom 无策略引擎） | ✅ |

## 七、覆盖四态声明

- 权限矩阵 16 权限点：13 点实测 HTTP（webhook:manage/release:publish/pointer:activate/apikey:manage 前两者经 #31–33 与 #10/#6 的 authorizer 调用点静态核对 + mvn 回归覆盖；其中 pointer:activate/#6 因需编译产物未做 live 成功流，**403 拒绝面已由 mvn 261 用例覆盖**）——如实声明
- membership 三件套/审计/防自利升级/共编两路径/迁移幂等/claim 窗口/key 态/env 直通：全部实测
- 浏览器多断点截图：未检查（本批前端无新布局面，弹层为既有 Dialog 先例同构；已用组件级测试覆盖交互）——原因：范围与体量权衡，登记不隐瞒

## 八、结论

C4 RBAC 契约 33 条 AC 全部有独立证据；P0 攻击面（防自利升级、403/404 二分、fail-closed、审计同事务、破坏性迁移）实测全部封死。**同意交付。**
