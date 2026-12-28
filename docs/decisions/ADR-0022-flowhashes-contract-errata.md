# ADR-0022: bundle 内容字段 `flowHashes` 契约勘误留痕（2026-12-27）

- 状态：已接受（按主理人「新建勘误留痕、不直接改历史 ADR」纪律落地）
- 日期：2026-12-27
- 决策者：主理人（2026-12-19 拍板勘误留痕方式）；架构师（契约签发权）
- 依据：[GLOBAL-REVIEW.md](../../outputs/global-review/GLOBAL-REVIEW.md) §四 P2 架构「bpmnHash→flowHashes 字段漂移」、[P4-SPEC-ORCHESTRATION.md](../specs/P4-SPEC-ORCHESTRATION.md) §N-4、`BundleBuilder.java`

## 背景与事实口径

C3 实现按 `P4-SPEC-ORCHESTRATION §N-4` 在 bundle 顶层落内容字段 `flowHashes`（`{flowId: bpmnHash}`，参与 bundle_key 与签名；无流程声明时省略）。但早期 spec / ADR / schema 注释沿用了「bundle 内含 `bpmnHash`」的简写，造成契约名词漂移（GLOBAL-REVIEW P2 架构项）。现统一口径如下，不改写历史 ADR 正文：

| 名词 | 真实归属 | 说明 |
|---|---|---|
| `bpmnHash` | TS 翻译器输出（`TranslatedFlow.bpmnHash`）、`flow_deployments.bpmn_hash` 列 | 单个流程的翻译产物 sha256 |
| `flowHashes` | **bundle 顶层内容字段**（`bundle.flowHashes[flowId]`） | `flowId → bpmnHash` 映射；参与 `bundle_key` 与 HMAC 签名；无流程声明时省略 |
| `key_id` | bundle 顶层信封字段 | 签名 kid，不参与 `bundle_key`；注意是 snake_case，不是 `keyId` |

## 勘误清单（逐条留痕）

| 位置 | 原表述 | 现口径 / 处置 |
|---|---|---|
| `ADR-0016` §3、§4 | 「定义源（JSON 声明 + `bpmnHash`）进 bundle 随签名冻结」 | 历史 ADR 不改；以本 ADR 为准：进 bundle 的是 `flowHashes`（值为各流程的 `bpmnHash`） |
| `P4-SPEC-ORCHESTRATION.md` §3.3 表 | 「流程 JSON 声明 + `bpmnHash` 进 bundle」 | 修为「JSON 声明 + `flowHashes`（`flowId → bpmnHash`）」 |
| `P4-SPEC-ORCHESTRATION.md` §5.2 激活 | 「TS 翻译产物与 `bpmnHash` 比对」 | 修为「与 `bundle.flowHashes[flowId]`（即该流程 `bpmnHash`）比对」 |
| `dimlu-core/db/schema.sql` `flow_deployments.bpmn_hash` 注释 | 「与 bundle 内 `bpmnHash` 一致」 | 修为「与 `bundle.flowHashes[flow_id]`（即该 flow 的 `bpmnHash`）一致」 |
| `P4-SPEC-ORCHESTRATION.md` §5.2 台账 DDL 注释 | 「与 bundle 内 `bpmnHash` 一致」 | 同上，修为 `bundle.flowHashes[flow_id]` |
| `FlowDeploymentRecord.java` / `FlowRunDeployer.java` 类注释 | 「与 bundle 内 `bpmnHash` 一致」/「与 bundle 内 `bpmnHash` 比对」 | 修为 `bundle.flowHashes[flow_id]` / `bundle.flowHashes[flowId]` |
| `docs/api/openapi.yaml` `SignedBundle` | 原为空 schema（无 properties，描述称 `keyId`） | 补齐 11 个真实字段（含可选 `flowHashes`、正确 `key_id`）与 `required`；新增 `SignedBundleOpenApiContractTest` 双向防漂移 |

## 不变量

- 无流程声明的 release：bundle 不包含 `flowHashes`，签发/验签/`bundle_key` 逐字节不变（存量兼容）。
- 含流程声明的 release：`flowHashes` 参与 `bundle_key` 与签名，篡改任一 hash 即 422 验签失败。
- `flow_deployments.bpmn_hash` 与 `bundle.flowHashes[flow_id]` 内容寻址一致，部署前重译比对。

## 验收

- `SignedBundleOpenApiContractTest` 2/2：无流程/含流程两种序列化与 OpenAPI `properties` / `required` 双向一致，`flowHashes` 参与 `bundle_key`，验签通过。

## 关联决策

- 上游：ADR-0005（bundle 签名）、ADR-0013（扩展声明内嵌 bundle）、ADR-0016（Flowable 流程声明随 bundle 冻结）。
- 关联契约：`P4-SPEC-ORCHESTRATION.md`、`dimlu-core/db/schema.sql`、`docs/api/openapi.yaml` `SignedBundle`。
