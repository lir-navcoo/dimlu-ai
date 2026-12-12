# ADR-0005: 签名密钥 kid 与双密钥无损轮换（P0-A）

- 状态：已接受（2026-12-12 用户拍板 P0-A：实现 `key_id` + 双密钥并存，支持无损轮换；起草：首席架构师 高见远）
- 日期：2026-12-12
- 决策者：用户（方向）/ 项目主理人（派发）；契约签发：首席架构师
- 适用范围：Dimlu P1 bundle HMAC 签发与验签、`release` 数据模型、部署配置契约、泄露处置
- 取代：`evidence/p1/production-readiness-20261202/signing/ADR-0006-signing-key-governance.md` §3.2 中「不改 bundle 格式、不加 keyId」这一子决定；该 ADR 的方案层其余决定继续有效（见「关联决策」）

## 背景

N3 只读盘点确认：P1 用单把全局 HMAC-SHA256 密钥（`application.yml:64` → `DimluProperties.java:22-23`），无 `key_id`、无多密钥并存；每次读 bundle（含 Redis HIT）都用"当前"密钥验签（`BundleBuilder.java:100-101`、`ReleaseService.java:154-181`）。因此直接换 env 会让全部历史 release 的 `GET bundle` 变 422，按 `P1-SPEC.md §6.4` 不降级、不重试；仓库也没有泄露应急路径。

此前 ADR-0006 选择「假名密钥环 + 验签遍历候选 + 不加 keyId」，明确理由是「加 keyId 会改变 canonical 输入 → 改变 bundle_key → 破坏历史 bundle」。**这个前提不成立**：`key_id` 可以作为信封元数据与 `signature` 一起排除在内容 payload 之外，`bundle_key = sha256(canonical(八个内容字段))` 的值与对象路径都不变（已写入 `P1-SPEC.md §6.4.1`）。用户据此在 2026-12-12 改选 P0-A：显式 kid + 双密钥并存。

## 决策

我们将采用「**显式 kid 信封 + 单一 active 签发、active+accepted 验签**」的密钥生命周期，使正常轮换对历史 release 零 422，并使泄露可以按 kid 精准失效。

1. **kid 进信封，不进内容**：bundle JSON 增 `key_id`，`release` 表增 `key_id`（NOT NULL，历史回填 `legacy-v1`）。`bundlePayload` 仍只有八个内容字段；`signature` 与 `key_id` 都不参与 `bundle_key` 与缓存 key。kid 格式 `^[a-z0-9][a-z0-9_-]{0,31}$`，退役后永不复用；`legacy-v1` 为历史保留字。
2. **签发与验签分离**：签发只用 active kid；验签先断言 `bundle.key_id == release.key_id`，再按 kid 显式选 active/accepted 对应的 secret，**不遍历候选试签**。签名比较仍用 `constantEquals`；未知 kid 返回 422 `/key_id unknown_key`，不回显候选密钥。
3. **配置契约与 fail-fast**：`DIMLU_P1_SIGNING_ACTIVE_KID`（必填）、`DIMLU_P1_SIGNING_SECRET`（必填，语义收窄为 active 的 secret）、`DIMLU_P1_SIGNING_ACCEPTED_KEYS`（可选，JSON 对象字符串，默认 `{}`）。密钥材料 ≥32 字节 CSPRNG；格式非法/重复 kid/熵不足一律启动失败并指名字段，不回显值。禁止字面默认值、`export` 明文、入仓、入日志、入前端。
4. **历史不 422 由构造保证**：启动时查 `SELECT DISTINCT key_id FROM release WHERE deleted_at IS NULL`，每个 kid 必须在 `{active} ∪ accepted` 内，否则启动失败并列出缺失 kid；历史无 kid 的 bundle 按 `legacy-v1` 处理，只要仍有该类 release 就保留其 secret 在 accepted。
5. **退役条件是引用计数，不是时间**：旧 kid 仅在"非删除 release 中已无任何行引用它"时才可从 accepted 移除。这与 ADR-0006 §3.3 的「观察 ≥7 天」不同：P1 允许按 releaseNo 直接读取任意历史 release 且无 DELETE 端点，时间不能证明引用为 0。验收标准是轮换前后抽样全部历史 releaseNo 均 HTTP 200、零 422。
6. **泄露处置与正常轮换分开**：泄露时先把该 kid 标记 revoked 并从 accepted 移除（此后该 kid 的 bundle 返回 422 属主动拒绝），启用新 active；受影响 release 只能"新建等价 Release + 切 Pointer"或"经主理人书面批准的密钥迁移"（覆盖对象签名、同步 release 行、清缓存、留审计），**禁止原地静默重签**。
7. **迁移按 Expand→Migrate→Contract**：本轮只做 Expand+Migrate（`ADD COLUMN` → 回填 → `NOT NULL` → 索引）；Contract（移除 `legacy-v1`）本轮不执行，需先确认引用为 0 或完成审批迁移。
8. **沿用 ADR-0006 未失效的治理**：受管密钥库/编排 Secret 注入、最小权限/双人授权、只记密钥元数据不记明文、E07/E18/E27/E28 为第一道防线、#37 隔离合成签名值不等于生产签名治理完成。

## 后果

- **变容易的**：正常轮换不再使历史 release 失效；泄露可以按 kid 精准撤销与统计影响面；验签失败能区分"未知 kid"与"签名不符"，排障不再只能看一个 `/signature mismatch`。
- **变困难的**：多一套 kid 台账与不可复用规则；`release` 行和 bundle 都要带 kid，双写必须同事务；启动多一次 DB 覆盖查询（本就依赖 PG，额外一次轻量 distinct）；配置面从 1 个 env 变成 3 个，需要运维模板同步更新。
- **引出的新决策**：密钥库选型（ADR-0006 未决项 A/B/C）仍待运维/主理人；E39–E41 门禁是否落地仍待拍板；`ADR-0007`（Spring Cloud BOM 版本锁定）待补，缺口已登记在 `P1-SPEC.md §0.2`。

## 备选方案

| 方案 | 为什么没选 |
|---|---|
| ADR-0006 假名密钥环（bundle 无 kid、验签遍历所有候选） | 实现改动最小，但无法按 kid 精准撤销：泄露时必须信任"全部候选"，影响面与审计不可判定；失败信息也不区分未知密钥与签名篡改。其"加 kid 会改 bundle_key"的否决前提已被 §6.4.1 证伪 |
| `bundleVersion=2` + kid 进入 canonical 输入 | 会改变 bundle_key、RustFS 对象路径与缓存 key，历史 release 全部失联；为选钥提示付这个代价不划算 |
| 维持单密钥、承诺不轮换、泄露时全量重签（N3 的 D1-A） | 用户已拍板 P0-A；该方案把风险记为"带账放行"，不具备无损轮换能力 |

## 关联决策

- `docs/specs/P1-SPEC.md`：§0.2（版本号引用改号）、§3.6（`release.key_id` 与索引）、§4.2/#6–#8（`keyId` 响应字段）、§4.3（`/key_id` issue 契约）、§5.4（禁止原地重签）、§6.4（完整签名契约与轮换语义）、§8.3（DDL 登记）、§9 AC-27–AC-31（验收）。
- ADR-0002 / ADR-0003：状态已于 2026-12-12 追认为「已接受」（只改状态，不改内容）。
- ADR-0006（evidence 目录）：方案层的密钥来源、注入、最小权限、审计、禁止入仓/日志/前端、放行条件继续有效；仅 §3.2「不加 keyId」与 §3.3「7 天窗口」的退役口径被本 ADR 取代。
- **编号冲突台账**：ADR-0001 与 ADR-0002 各自预留了不同的 ADR-0004；ADR-0002 把 ADR-0005 预留给"流程引擎执行隔离"，`P1-SPEC.md` 实现注记又把 ADR-0005 指向"Spring Cloud BOM 版本锁定"，evidence 已存在 ADR-0006。本文件按主理人 2026-12-12 指令占用 **0005**；BOM 版本锁定改指 **ADR-0007（待补）**；`dimlu-core/pom.xml:11` 的旧引用须在后端改动时同步（本轮不改源码配置）。

> **不可变**：已接受后不得修改本文件；改变主意请新建 ADR 并标注「取代」。
