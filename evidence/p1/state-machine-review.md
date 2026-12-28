# 发布状态机评审（§5：4 类允许 / 7 类禁止）

评审人：QA 严过关 | 日期：2026-11-30 | 方法：读 PointerService / ReleaseService / DraftService 源码 + JUnit 设计测试 + curl E2E。

## 允许转换（4 类）

| 转换 | 实现 | 守卫 | 证据 |
|---|---|---|---|
| (无)→Draft / Draft→Draft | DraftService.save:47-76 | 首次插 v1；CAS `version=expectedVersion` 不匹配→409 | E2E：首次 v1 200；过期 If-Match v1（当前 v2）→409 REVISION_CONFLICT + currentVersion:2（e2e-errors.log） |
| Draft→Revision | RevisionService（AppRepositoryImpl.nextRevisionNo） | 行锁 `SELECT ... FOR UPDATE` + `UNIQUE(tenant_id,app_id,draft_id,draft_version)` | E2E：revisionNo=1，schemaHash 与 draft documentHash 一致（e2e-full.log） |
| Revision→Release | ReleaseService.create:61-119 | revision 属本租户本 app；gateResult=structural-pass；Idempotency-Key + 唯一键 | E2E：RustFS 先写 bundle→HeadObject size；同 key 同体重放 201 同一 release；异体 409（e2e-full.log） |
| Release→Pointer / Pointer→Pointer（含回退） | PointerService.switchTo:48-81 | release 属本 app + HeadObject 存在 + CAS version | E2E：expectedVersion=1 切换 200；同 target 重放 version 不变=1（AC-14）；JUnit 回退到 rel1 通过（PublishChainTest.java:197-201） |

## 禁止转换（7 类）— 读代码逐条

| 禁止 | 代码是否提供路径 | 结论 |
|---|---|---|
| Revision→Draft 回写快照 | RevisionMapper.xml 只有 select/insert，无 update document | 无路径 ✓ |
| Release→Revision 改发布内容 | ReleaseMapper.xml 无 update；Release 不可变，无 status | 无路径 ✓ |
| Pointer→Release 指针产生发布 | PointerService 只引用 `releaseId`，ObjectStorePort 只 `exists()`（HeadObject），无写 bundle | 无路径 ✓ |
| Draft→Release 跳过 Revision | ReleaseService.create 强制 `revisions.findById(revisionId)` + gateResult 检查 | 被守卫拒绝 ✓ |
| 跨 app 复用 release 对象 | ReleaseService:80 `if (!revision.appId().equals(appId)) notFound()`；PointerService:52 同款检查 | 被拒绝 ✓ |
| 删除已激活 Release/bundle | 全局无 DELETE 端点（ReleaseController 只有 POST/GET） | 无路径 ✓ |
| 无 tenant_id 上下文执行写 | TenantContext.tenantId():22-24 无 context 直接抛 IllegalStateException；TenantInterceptor 每请求注入；TenantLineConfig 对 6 表统一注入 | 源头拒绝 ✓ |

## 结论
7 类禁止转换无一类存在可用代码路径；4 类允许转换均有守卫且有测试/E2E 证据。状态机验收通过。
