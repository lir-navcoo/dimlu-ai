# QA-REPORT — P2-D 独立验收（P2-SPEC + ADR-0006）

- 角色：QA 测试工程师（严过关 / mvp-dev-expert-team-qa）；日期：2026-12-12；署名：严过关
- 被验对象：`docs/specs/P2-SPEC.md`（已锁定）+ ADR-0006；后端 app 表 version 列 + 4 端点；前端 S1–S7 迁移编排 + `directoryRemote` 开关
- 方式：全部结论由 QA **独立复跑或独立解析**，不采信执行者口述。真 HTTP 验证全部使用一次性隔离栈（随机端口 + 一次性凭据，跑完即清理，零残留）
- 纪律：未改源码/契约/门禁/阈值；未 git 提交；未碰生产；fail 如实判 fail
- 证据目录：`outputs/p2d-acceptance/`（本报告与全部原始输出同目录）

---

## 概览

| 指标 | 值 | 目标 | 结果 |
|---|---|---|---|
| mvn test（后端回归） | **64/64**，BUILD SUCCESS | 64/64 | ✅ |
| vitest（前端回归） | **2500 passed / 3 skipped / 181 文件**，exit 0 | 2500 | ✅ |
| npm build（tsc + vite） | exit 0 | 0 | ✅ |
| gates_engineering（P0/P1 全档） | **P0 0 · P1 0 · 0/38 命中**，exit 0 | P0 0 | ✅ |
| 后端契约真 HTTP（56 检查点） | 42 PASS / **14 FAIL（同一根因）** | 全过 | ❌ |
| 迁移编排真 HTTP（37 检查点） | 36 PASS / **1 FAIL（真缺陷复现）** | 全过 | ❌ |
| **P0 缺陷** | **2 个** | 0 | ❌ 阻断 |
| P1 缺陷（含本批引入门禁违规） | **4 个** | ≤20% | ❌ 需返工 |
| 错误码零新增（AC-P2-17） | ErrorCode 枚举 diff 为空 + 运行时观测 3 种 code 全在 P1 五码内 | 零新增 | ✅ |

**裁决：FAIL（有阻断项，不得交付）**。回归基线全绿掩盖了真实集成缺陷——64/64 mvn 全部跑在内存 Fakes 上，mapper SQL 层零覆盖，`GET /apps` 与 `GET /apps/{id}/releases` 两个本批旗舰端点在真实 PostgreSQL 上**必现 500**。

---

## 必验项 1：分页契约（越界 400 不 clamp）

**PASS（除列表端点本身 500 外的契约行为全部正确）**

| 检查 | 结果 | 证据 |
|---|---|---|
| `page=0/-1`、`limit=0/-5/101`、`page=NaN` → 400 `VALIDATION_FAILED`，不静默 clamp | ✅ 6/6 | backend-e2e-steps.log AC-P2-02 六条 |
| `limit=100` 边界 → 200 | ❌ **500**（被 B-1 遮蔽） | 同上 |
| `page=999` 大页码 → 200 空列表（不 clamp、不 404） | ✅ | 同上 |
| releases `limit=101` → 400 不 clamp | ✅ | 同上 |
| appKey 过滤未命中 → 200 空列表非 404（§3.2 #12） | ✅ | 同上 |
| appKey 精确命中 → 恰 1 条 | ❌ **500**（被 B-1 遮蔽） | 同上 |
| created_at DESC / 响应形状 / 字段完整性 | ❌ **500**（被 B-1 遮蔽） | 同上 |

## 必验项 2：CAS 409 + currentVersion

**PASS（全部真 HTTP 验证）**

| 检查 | 结果 | 证据 |
|---|---|---|
| PATCH If-Match `"v1"` → 200，version=2，ETag 刷成 `"v2"`，title 持久化 | ✅ | AC-P2-05 |
| 陈旧 If-Match `"v1"` 二次 PATCH → **409 `REVISION_CONFLICT` + `data.currentVersion=2`**，title 逐字节不变 | ✅ | AC-P2-06 |
| If-Match 与 expectedVersion 同时出现不一致 → 400；一致 → 200 | ✅ | AC-P2-07 |
| 仅 body expectedVersion 通道 → 200 | ✅ | 同上 |
| PATCH body 带 `appKey` → 被忽略（app_key 不可改，无端点路径可达成） | ✅ | AC-P2-08 |
| title 空白 → 422 `VALIDATION_FAILED` | ✅ | 同上 |

## 必验项 3：DELETE 重复删除第二次 404（契约口径）

**PASS（全部真 HTTP + DB 直查验证）**

| 检查 | 结果 | 证据 |
|---|---|---|
| DELETE → 200 `{appId}`；列表不含；GET app 404；GET releases 404 | ✅ | AC-P2-09 |
| `deployment_pointer.deleted_at` 同事务置位、行保留（DB 直查 `deleted_at IS NOT NULL`=1） | ✅ | AC-P2-09（psql 取证） |
| draft/release 行保留（历史不可变） | ✅ | AC-P2-09 |
| **第二次 DELETE → 404，无二次副作用**（pointer 墓碑仍恰 1 条） | ✅ | AC-P2-10 |

## 必验项 4：releases DESC / 空 200

**部分验证（被 B-1 同根因遮蔽）**

| 检查 | 结果 | 证据 |
|---|---|---|
| 无 release → **200 `total=0 items=[]`（不是 404）** | ✅ | AC-P2-12 |
| app 不存在 → 404 | ✅ | AC-P2-12 |
| 有 release → `release_no DESC` / `activated` 恰一条 / 条目字段全 / 无 signature·bundleKey·ir 泄漏 | ❌ **500**（同 B-1 根因，`ReleaseListItem` 同为 record） | AC-P2-11 |

## 必验项 5：迁移真 HTTP 联调（真实编排器代码 + 真后端）

**36/37 PASS。`vite-node` 直接驱动生产模块**（`packages/editor/directory-migration.ts` + `src/api/directory-remote.ts` 装配）打真 HTTP，两设备 = 独立 adapter/identityStore/HttpClient。

| 场景 | 结果 | 证据 |
|---|---|---|
| 幂等重入：首迁 created+imported → tombstone → 重跑 skipped + **零 HTTP 请求** + 无重复身份 | ✅ | B1 |
| AC-P2-13：服务端 `documentHash == sha256(canonical(schema))` | ✅ | B1 |
| 本地字节：Migrate 期全部**既有条目逐字节不变**，新增键仅 tombstone/import-key/active-preference | ✅ | B1 |
| activeAppId 折叠 §6.2（全完成后写 `dimlu.workbench.active-app.v1` 服务端 UUID） | ✅ | B1 |
| 脏 id 确定性派生 `app-<sha256[:8]>` | ✅ | B1d |
| 失败本地零丢失：服务端不可达 → 条目 failed、**快照逐字节相等**、无 tombstone（可重试） | ✅ | B3 |
| S7 单条失败不阻塞：缺本地数据条目 failed，其余 imported；重入收敛 | ✅ | B3 |
| 开关关闭：默认 OFF、零 HTTP、本地字节逐字节一致、无墓碑写入；开关 ON 经独立进程 env 注入实测 `FLAGCHECK=true` | ✅ | B4 |
| S5 三选一：keep-server / use-local（PUT If-Match CAS 后服务端 hash==本地）/ defer（无墓碑可重入），**绝不自动覆盖** | ✅ | B5 |
| 两设备并发（AC-P2-14） | ❌ **F-3：败者 500，不自愈**（见缺陷清单） | B2 |

## 必验项 6：回归复跑

| 项 | 执行者声明 | QA 独立复跑 | 判定 |
|---|---|---|---|
| mvn | 64/64 | 64/64，exit 0 | ✅ 一致 |
| vitest | 2500 | 2500 passed / 3 skipped / exit 0 | ✅ 一致 |
| build | — | tsc + vite exit 0 | ✅ |
| 门禁 P0 | 0/38 | P0 0 · P1 0 · exit 0 | ✅ 一致 |

⚠️ 但回归全绿 **不构成** 集成正确性证据：后端 64 个测试全走 Fakes 内存端口，mapper XML（`appListItemMap`/`releaseListItemMap`）零真实执行——这正是本轮两个 P0 漏网的结构原因。

---

## 缺陷清单

### P0（阻断，不得交付）

**B-1｜GET /api/v1/apps 与 GET /apps/{appId}/releases 真实 DB 必现 500 INTERNAL_ERROR**
- 复现：隔离栈（PG 16 + 真 schema.sql）`POST /apps` 3 条 → `GET /api/v1/apps` → 500；任何**命中 ≥1 行**的列表请求全 500；0 行（appKey 未命中 / 空 releases）反而 200——精确锁定映射层。
- 根因（QA 定位，栈见 `backend-a.log:57-63`）：`AppMapper.xml` 的 `appListItemMap` / `ReleaseMapper.xml` 的 `releaseListItemMap` 对 **record 类型**（`AppListItem`/`ReleaseListItem`，无 setter）使用 `<result>` setter 映射 → MyBatis `ReflectionException: There is no setter for property named 'appId'`。`ReleaseListItem` 同病（`migration-backend.log` 中 releases 有行即 500）。
- 影响：AC-P2-01/02(边界)/03/11 无法成立；**前端目录数据源切换在该端点上完全不可用**；迁移编排 `findAppByKey` 命中路径（重入自愈）同样被打断（B2(a) 实证）。
- 单测漏因：`AppDirectoryListApiTest` 用 `Fakes.FakeApps`，SQL/映射层未被任何测试执行。
- 处置建议（需架构/后端定）：record 换 `<constructor>` 映射或改为普通 DO+转换；修复后必须以真 DB 复测（Fakes 不会再给出绿灯信号）。

**B-2｜遗留脏 id 应用无法迁移（422 `schema validation failed`），违反 P2-SPEC §5.2 S2**
- 复现：本地 schema.id=`本地 脏 id 测试!` → 派生 appKey 成功、POST /apps 成功 → `POST /draft/import` 422（`migration-e2e-result.json` B1d）。
- 根因：P1 `application.v0.1.json` `$defs.id.pattern=^[a-zA-Z][a-zA-Z0-9_.-]*$` 拒绝脏 id 草稿文档；P2-SPEC S2 只派生了 **appKey**，草稿文档仍按原样上送，spec 未定义该矛盾。该条目永远 failed、无 tombstone、无法重入成功。
- 影响：任何存量脏 id 本地应用（真实用户数据常见）在 Migrate 阶段永久卡死——**用户侧表现为「上传 N 个应用」永远失败**。
- 归属：架构级契约缝（P2 §5.2 与 P1 校验器矛盾），需架构师回 P2-SPEC 拍板（如：迁移时派生文档 id + 声明 hash 语义、或校验器放行迁移上下文）。QA 不代定。

### P1（需返工或显式裁决）

**P-1｜本批把 `packages/editor/project-storage.ts` 推过 G03 红线（293→660 行，+370）**
- `gates_engineering.py` P0/P1 档不扫 G03（G 系列独立），QA 另跑 `gates.py filesize`：**119 文件 >300 行 FAIL**，其中 118 个为存量，`project-storage.ts` 为**本批新增超额**（git diff --stat +370）。新增 P2 文件全部达标（directory-migration 256 / directory-remote 186 / DirectoryMigrationNotice 77）。
- AC-P2-18 明确以 G03 为门禁；本批归责的违规需返工拆分或主理人豁免登记。

**F-3a｜并发 `POST /apps` 同 appKey → 败者 500，不自愈（违 P2-SPEC §5.4）**
- 真 HTTP 并发双设备：一边 201、另一边 `DuplicateKeyException(uq_app_tenant_key)` → **500 INTERNAL_ERROR**（`migration-backend.log:56-78`），编排器期待 400 `VALIDATION_FAILED` 以走采用自愈（§5.2 S1/§5.4）→ 条目 failed。唯一约束兜住了数据（无重复应用），但契约承诺的自愈语义失效。

**F-3b｜并发 `POST /draft/import` 不同 Idempotency-Key → 败者 500（违 §5.4「一边 noop 或 409」）**
- 同根因类：`uq_draft_owner` 唯一约束冲突未转译为业务码 → 500（`migration-backend.log:184+`）。稳定复现（B2(b) 两轮均命中）。
- 建议：后端将两类 DuplicateKeyException 转译为对应业务错误（duplicate→400 / 已存在同 hash→noop 或 409）。

### P3（登记不阻断）
- `gates.py emoji` exit 1：命中全部在 `tests/`（emoji 作为测试**数据**，非 UI 功能图标）；`src/` 零命中 → P0 规则（emoji 作 UI 图标）实际达标，判 pre-existing，非本批引入。
- G03 其余 118 个超标文件：存量债务，非本批引入。

---

## 覆盖四态（评审协议必填）

| 检查域 | 状态 | 说明 |
|---|---|---|
| 分页/CAS/DELETE/releases 契约（真 HTTP 56 检查点） | **已测** | 42 PASS / 14 FAIL |
| 迁移编排 S1–S7 + 开关（真 HTTP 37 检查点） | **已测** | 36 PASS / 1 FAIL |
| 回归复跑（mvn/vitest/build/门禁） | **已测** | 全绿（并证明其不构成集成证据） |
| 错误码零新增（静态 diff + 运行时观测） | **已测** | 通过 |
| 越权 404（双租户重启真 HTTP） | **已测** | GET/PATCH/DELETE/releases 四路径全 404、零字节泄漏 |
| 多断点/暗色/浮层等浏览器视觉验收 | **未检查** | 本批为数据层与 API + 数据源切换，无新增页面视觉面；`DirectoryMigrationNotice.tsx` 为唯一新 UI，未做浏览器实测——如需，主理人可另发视觉验收指令 |
| Lighthouse 性能 / LCP | **未检查** | 本批无首屏改动指令范围；未跑 |
| 变异测试 | **未检查** | 本轮以「真 DB 集成验证」为最高杠杆项，变异测试未排入；如实声明 |

---

## 上线建议

**不通过（FAIL）** — P0 × 2 未清（B-1 两个旗舰端点真实环境不可用；B-2 脏 id 用户数据无法迁移）+ P1 × 3 需裁决。生产就绪总档：**Bronze**（测试维度：单测绿但集成层被两个 P0 击穿；契约维度：record 映射与 §5.4 自愈语义均未兑现）。

修复后复验路径：后端修 mapper 映射 + 约束转译 → QA 重跑 `e2e_p2d_backend.py` + `e2e_p2d_migration.py`（脚本与栈已就绪，单轮 ~4 分钟）→ 架构师回 P2-SPEC 拍板 B-2 语义 → G03 返工或豁免登记。
