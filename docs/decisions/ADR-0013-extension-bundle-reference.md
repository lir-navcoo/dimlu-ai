# ADR-0013: 扩展声明内嵌进签名 bundle，扩展代码仅以 codeHash 引用

- 状态：**已接受（主理人 2026-12-15 签字，全按倾向）**
- 日期：2026-12-15
- 决策者：首席架构师 高见远（提议）；主理人 2026-12-15 签字采纳（§16 #2 全按倾向 A）

## 背景

P1 已签发 `CompiledBundle` 九字段（bundleVersion/irFormat/ir/schemaHash/compilerVersion/diagnostics/key_id/signature），CanonicalJson 签名 + 内容寻址、发布后不可变、`GET /releases/{no}/bundle` 对外可消费。ApplicationSchema 的 `extensions` 是已签发扩展位（`propertyNames` 带命名空间 pattern，值 `$defs/json`），C2 已用它承载 `dimlu:dataModels`/`dimlu:connections` 且零兼容负担。

扩展机制要回答：扩展的「声明」和「代码」分别如何进入这套不可变+签名体系。若把第三方 JS 源码塞进签名 JSON，会撑大签名载荷、每次改动触发重签、且体积失控；若完全不放进 bundle，则「某应用用了哪些扩展版本」无法被签名锁定、可事后抵赖，破坏可审计性。

## 决定

我们将**扩展声明（Descriptor 全字段）内嵌进 bundle** 的 `ir.extensions["dimlu:extensions"]`，使其自然被 `schemaHash`/`key_id`/`signature` 覆盖；**扩展代码（JS 产物）不进 bundle JSON**，以 `codeHash`（`sha256:<64hex>`）引用宿主同源静态资源 `/assets/extensions/<codeHash>.js`，运行时加载前比对哈希，不符则拒绝加载并结构化报错、不静默降级。bundle 九字段不变、验签边界不变。

## 后果

- 变容易的：「哪个应用用了哪个扩展版本」被签名冻结、可审计、不可事后抵赖；签名载荷不被代码体积撑大；存量 draft/release/bundle 零兼容负担（走既有扩展位、不动 schemaVersion）；离线/内网可用。
- 变困难的：扩展代码一改就要重算 codeHash 并重新发布声明（不能只热替换静态文件）；需要构建期与运行时两处做哈希校验。
- 引出的新决策：①同域静态分发是否可接受、是否要 CDN（§16 #2 用户过目；本 ADR 倾向同域、不去 CDN）；②扩展声明变更须遵循 P1 Expand→Migrate→Contract，禁止「发布后改声明」。

## 备选方案

| 方案 | 为什么没选 |
|---|---|
| 声明与代码全内嵌 bundle JSON | 撑大签名载荷、体积失控、每次代码改动触发重签，与内容寻址的高效性冲突 |
| CDN/远程 descriptor 运行时拉取 | 发布后内容可变，摧毁 bundle 不可变语义；离线不可用；引入供应链与 XSS 面 |
| 完全不进 bundle（仅构建配置记录） | 扩展版本无法被签名锁定、可事后抵赖，破坏可审计性与「发布快照」完整性 |

## 关联决策（2026-12-28 勘误补记，不修改原文）

- 上游：ADR-0005（签名密钥 kid 与双密钥无损轮换）、ADR-0012（构建期可插拔 npm 包）、`ADR-0002` bundle 不可变语义。
- 同批：ADR-0012 / ADR-0014；契约全文 = `docs/specs/P4-SPEC-EXTENSIBILITY.md`。
- 下游：ADR-0022（bundle `flowHashes` 口径勘误，同为随签名锁定的内容字段）；`docs/api/openapi.yaml` `SignedBundle` schema。
