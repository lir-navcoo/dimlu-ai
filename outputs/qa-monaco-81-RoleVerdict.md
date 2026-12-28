# #81 真实隔离栈 E2E 验收 RoleVerdict（QA 独立）

- 任务：#81 发布态 Workbench、首次导入与发布链真实浏览器 E2E
- run：ca970e0087c5；入口 http://127.0.0.1:23589（同源 /api/v1 代理 23110，strictPort，无 mock）
- 浏览器：Google Chrome 扩展（browser_id=3，Tab 10），真实 DOM 点击/输入 + 键盘 + 截图
- 服务端证据：outputs/e2e80/access.log（run 权威日志，本轮快照 outputs/e2e81/network/access-snapshot-e2e81.log），只含 method/path/status/requestId/etag/if-match，无请求体或敏感值
- 授权：主理人明确批准本轮隔离栈内创建两条临时应用，仅本轮、不共享 QA/生产

## verdict

**pass（局部：#81 六步 E2E 在真实隔离后端 + 真实 Chrome 下全部成立）**。生产维持 **NO-GO**；本裁决不解除 #53 任何前置，不代表跨租户、真实生产环境或性能预算达标。

## blocking

无。

## 六步结果

| 步骤 | 判定 | 关键证据 |
|---|---|---|
| 环境前置 | PASS | QA 独立探针：GET / =200 无 redirect、深链 /editor/page/home=200、不存在 UUID 返回 404 NOT_FOUND 无 Location、响应头 X-Dimlu-E2E80=ca970e0087c5。见 `outputs/e2e81/environment-probe.md`。 |
| 1. V1 发布→Workbench 显示 V1 | PASS | 首次导入后手动发布链 POST /revisions 201→POST /releases 201→GET /pointer 404→POST /pointer 200（ts16:27:47Z）；Workbench 截图显示 `QA81 V1 20261207 da6f3a`。V1 交叉核对 `network/v1-crosscheck.md`：Pointer/Release1 releaseNo=1、releaseId=159d283a-… 一致；Release1/bundle schemaHash=bc798f2e… 一致，bundle IR 含 V1 标记。 |
| 2. 仅服务端保存 V2、不发布→刷新仍 V1、If-Match 正确 | PASS | 改 V1→V2 后 PUT /draft 200，If-Match="v1"、响应 ETag="v2"（ts16:29:15.524Z，req cfb2460c…）。该 PUT 后无任何 POST /revisions|releases|pointer。刷新 Workbench 读链 GET /pointer 200（仍 releaseNo=1）→GET /draft 200 ETag="v2"→GET /releases/1→GET /releases/1/bundle 200；截图仍显示 V1。见 `network/step2-v2-draft-only.md`。 |
| 3. 手动发布 V2→刷新显示 V2 | PASS | 发布链 POST /revisions 201→POST /releases 201→GET /pointer 200→POST /pointer 200（ts16:30:49–50Z）。刷新 Workbench 截图显示 `QA81 V2 20261207 da6f3a`。V2 交叉核对 `network/v2-crosscheck.md`：Pointer/Release2 releaseNo=2、releaseId=f01c7c48-… 一致；Release2/bundle schemaHash=a322c201… 一致，bundle IR 含 V2 不含 V1。 |
| 4. 未发布本地应用负向 | PASS | 第二临时应用 application-2（仅本地创建、从未发布）打开 /application-2/workbench 显示"无法打开已发布应用 / 应用 application-2 尚未建立服务端身份映射"，不展示本地草稿；负向窗口零新增 API 请求；`api/v1/apps/application-2` 无命中（appKey 未当 UUID）；全程 POST /api/v1/apps 精确 1 次。见 `network/step4-negative.md`。 |
| 5. 首次导入成功→旧错误消失、不自动写发布链、仅手动再发布才写 | PASS | 首次点「发布应用」弹"检测到本地草稿尚未上传，是否上传？"，点「上传到服务端」：POST /apps 201（UUID 9f16dd3e-2096-4f00-9459-54b376aaabef）→GET /draft 404→POST /draft/import 200；导入后 DOM 无"服务端草稿尚未导入"陈旧错误条（#56 显式清理），且无 revisions/releases/pointer 写入；随后手动再次点发布才产生发布链（见步骤 1）。见 `network/step5-first-import.md`。 |
| 6. access.log 观察 | PASS | 本轮核心 26 行（ts16:18:51–16:30:50）含完整 method/path/status/requestId/etag/if-match；PUT /draft 的 If-Match="v1"→ETag="v2" 精确记录；POST /apps 精确 1 次、POST /revisions=2、/releases=2、/pointer=2、/draft/import=1、PUT /draft=1。快照 `network/access-snapshot-e2e81.log`，字段审计无额外字段。 |

合成应用身份：
- 正向 appKey=application-1（标题 QA81 E2E），服务端 UUID=9f16dd3e-2096-4f00-9459-54b376aaabef；V1 标记 `QA81 V1 20261207 da6f3a`，V2 标记 `QA81 V2 20261207 da6f3a`。
- 负向 appKey=application-2（标题"新建应用"），从未发布。
- 两者均为本轮新建临时应用；未触碰采购管理案例、QA/生产数据。

## 性能指标裁决

- **列表 P95<500ms：N/A（契约不适用）。** P1-SPEC.md:337 明确"P1 无列表接口，不需要分页"，:78 历史版本/releases 列表属 P4 占位，:539 应用目录 `dimlu.workbench.applications.v1` 保留本地。无服务端列表 API 可供测量；按委托口径不用 GET /apps 详情或本地目录替代，标适用性待确认/不适用，不计 PASS。
- **bundle Redis HIT P95≤200ms：未验证（不宣称通过）。** P1-SPEC.md:43 的 200ms 门限仅适用于"命中缓存"路径；后端 ReleaseService 直接 `store.get(objectKey)`（RustFS S3 GetObject），无可证 Redis HIT 路径或 HIT 指标。配置/暖请求/浏览器缓存均不等于 Redis HIT。
- **RustFS 直读（诊断，不作门禁）：** 同源 GET /releases/2/bundle，10 预热 + 30 单并发样本、nearest-rank，全 200，P50=37.44ms、P95=45.70ms、min=35.72ms、max=47.37ms。见 `network/bundle-direct-read-diagnostic.json`。这是对象直读、非缓存命中，仅作诊断，不用于判定 200ms 缓存门限。该诊断产生 40 次 GET /bundle 追加到 access.log（快照已含，故快照 GET /bundle 总数 45 含本轮 5 次业务读 + 40 次诊断）。

## Advisory

1. 截图未落盘为文件：浏览器工具仅返回内联图像，无 save-to-path；六步关键渲染（V1/V2 Workbench、负向错误页）均为会话内联截图，文字化描述与像素尺寸写入证据。硬证据以 access.log + REST 响应为准。
2. bundleVersion=1 而 releaseNo=1/2：bundle 内部结构版本与发布序号是不同语义（#30/#36 亦如此），按路径+Release 元数据+schemaHash 核对，非缺陷。
3. 首次发布多一步（导入确认）——本次正是步骤 5 的验证目标，行为符合设计：确认导入后不自动发布，需手动再次发布；陈旧错误提示已由 #56 显式回调清除。
4. 本轮写入的临时应用与 40 次诊断 GET 仅影响隔离栈本轮数据；未清理、未删除任何 Storage 或容器/卷/进程，未停 #80 保活进程 9oNifS。
5. 未做漏洞复现、越权攻击、跨租户验证；未碰 #65、共享 QA、生产。

## 四态覆盖

- **检查过，无额外问题：** 六步 E2E、V1/V2 Pointer→Release→bundle schemaHash 交叉、If-Match 乐观锁、首次导入清理、负向本地应用、access.log 字段合规。
- **已修并复检：** #56 陈旧错误清理在真实浏览器 E2E 中复验通过（导入成功后错误条消失）。
- **发现未解决：** 无阻断项。列表 P95=N/A、Redis HIT P95=未验证为契约/环境限制，非缺陷。
- **未检查：** 跨租户越权、真实生产环境、Lighthouse/性能预算、多端兼容、漏洞复现——不在 #81 授权范围。

## 证据路径（相对 D:/Projects/dimlu-ai）

- 本裁决：`outputs/qa-monaco-81-RoleVerdict.md`
- 环境探针：`outputs/e2e81/environment-probe.md`
- 步骤证据：`outputs/e2e81/network/step{2,3,4,5}-*.md`、`v1-crosscheck.md`、`v2-crosscheck.md`
- REST 响应：`outputs/e2e81/network/v{1,2}-{pointer,release*,bundle*}.json`
- 诊断：`outputs/e2e81/network/bundle-direct-read-diagnostic.json`
- 日志快照：`outputs/e2e81/network/access-snapshot-e2e81.log`
- 权威日志：`outputs/e2e80/access.log`（run ca970e0087c5）
