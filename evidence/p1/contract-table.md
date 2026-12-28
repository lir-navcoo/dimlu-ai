# P1 契约一致性对照表（§4.2 × 前端 src/api/*）

评审人：QA 严过关 | 日期：2026-11-30 | 方法：读源码（URL 由 `ApiClient.url()` = baseUrl `/api/v1` + path 拼接），不靠 grep 字面量。

## 11 条对外 API 对照

| # | §4.2 契约 | 后端实现 | 前端调用 | 结论 |
|---|---|---|---|---|
| 1 | POST /apps `{appKey,title}` → 201 `{appId,appKey,title}` | AppController.create ✓ | **无** `POST /apps` 客户端（src/api 无 apps 模块）；app 由本地 ApplicationDirectory 创建 | 后端有前端没用（flag-gated 联调阶段，见 advisory A-01） |
| 2 | GET /apps/{appId} → 200 `{...status}` | AppController.get ✓ | **无**独立调用；草稿/发布链不依赖它 | 后端有前端没用（同上） |
| 3 | PUT /apps/{appId}/draft `If-Match` `{schema}` → 200 `{version,documentHash,updatedAt}`+ETag | DraftController.save ✓ | draft.ts put：`{schema}` body + `If-Match: "vN"` ✓ | 一致（ETag 格式缺陷见 D-01） |
| 4 | GET /apps/{appId}/draft → 200 `{version,schema,documentHash,updatedAt}`+ETag | DraftController.get ✓ | draft.ts get ✓ | 一致 |
| 5 | POST /apps/{appId}/revisions `{draftVersion}` → 201 `{revisionId,revisionNo,schemaHash,gateResult}` | RevisionController.create ✓ | release.ts createRevision `{draftVersion}` ✓ | 一致 |
| 6 | POST /apps/{appId}/releases `Idempotency-Key` `{revisionId}` → 201 `{...}` | ReleaseController.create ✓ | release.ts createRelease `{revisionId}`+header ✓ | 一致 |
| 7 | GET /apps/{appId}/releases/{releaseNo} → 200 `{...activated}` | ReleaseController.get ✓ | release.ts getRelease ✓ | 一致 |
| 8 | GET /apps/{appId}/releases/{releaseNo}/bundle → 200 `{bundle}`+Cache-Control | ReleaseController.bundle ✓ | release.ts getBundle ✓ | 一致 |
| 9 | GET /apps/{appId}/pointer → 200 `{releaseId,releaseNo,version,activatedAt}` | PointerController.get ✓ | release.ts getPointer ✓ | 一致 |
| 10 | POST /apps/{appId}/pointer `{releaseId,expectedVersion}` → 200 | PointerController.switchTo ✓ | release.ts setPointer `{releaseId,expectedVersion}` ✓ | 一致 |
| 11 | POST /apps/{appId}/draft/import `Idempotency-Key` `{savedAt,schema,localHash}` → 200 `{version,documentHash,resolution}` | DraftController.importDraft ✓ | draft.ts import：body 含 `savedAt/schema`，**localHash 由客户端计算**（draft-remote.ts sha256Hex(canonicalJson)）✓ | 一致 |
| I1 | GET /internal/health | StorageProbeController.health ✓ | 前端不调用（内部端点） | 合理 |
| I2 | GET /internal/storage/capabilities | StorageProbeController.capabilities ✓ | 前端不调用（内部端点） | 合理 |

## 三类差异结论

- **后端有前端没用**：#1 POST /apps、#2 GET /apps/{appId}。属于 flag-gated 联调阶段的有意取舍（`VITE_DIMLU_SERVER_DRAFT` 默认关闭，app 由本地 ApplicationDirectory 创建）；不是字段/错误码不一致，非缺陷，记 advisory A-01。
- **前端调了后端没有**：0 处。前端 `src/api/*` 的 9 条调用（#3–#11）全部能在后端找到对应端点。
- **字段/错误码不一致**：1 处真实缺陷 D-01（ETag 引号）。错误码 5 种（VALIDATION_FAILED/NOT_FOUND/REVISION_CONFLICT/STORAGE_UNSUPPORTED/INTERNAL_ERROR）前端 client.ts API_ERROR_CODES 全覆盖；409 统一语义一致。

## 前端 appId 来源说明（不是缺陷，但影响 D-01 的可达性）
- 前端 appId 为 `application-N` 等字符串（application-directory.ts:268），非 UUID。
- 后端所有 `{appId}` 绑定 `@PathVariable UUID appId`。
- §4.2 #1 返回 UUID appId。**正确用法**：前端 serverDraft 模式下应先用本地 appKey 调 `POST /apps` 换取 UUID appId，再调用 #3–#11。当前前端 src/api 无 apps 客户端、也未做 appKey→UUID 映射；由于 serverDraft 默认关闭，P1 默认路径不触发。记 advisory A-02（联调开通前需补）。
