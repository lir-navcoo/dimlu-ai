# ADR-0018: C5 外部集成——连接管理面与出站通知动作的增量圈定

- 状态：**已接受（主理人 2026-12-17 签字：at-most-once 通知 / admin only CRUD / 加密列升级 / 主密钥入密钥库·离线备份——全部裁定闭合，Spec §13 #1–10 全落定）**；已接受后本 ADR 不可变，修订须新 ADR
- 日期：2026-12-16（2026-12-17 锁定）
- 决策者：首席架构师（契约签发）；主理人评审与终局拍板（用户过目项见 Spec §13，2026-12-16 拍板三项 + 2026-12-17 主密钥备份终局拍板）
- 适用范围：外部连接管理面（#38–42）、流程出站 Webhook 通知、编译期连接存在性校验口径、权限点增量、凭据加密列与主密钥治理
- 重签说明：初版决定 7 为「凭据治理维持 env 引用」；主理人 2026-12-16 拍板推翻（用户选自助闭环：加连接不依赖运维配 env）。初版论证保留在备选方案表（代价如实登记，不藏）；加密列设计全量落 Spec §15（主密钥治理 / AES-256-GCM / AAD 行绑定 / 双轨共存 / 写入面 / 轮换 runbook / AC-INT-15..20 / 工程量落账）

## 背景

C2 数据面已落地外部连接底座：`data_connections` 表（kind=postgres|http、`credential_env` 引用、软删、复合唯一）、三执行器（`SqlTemplateExecutor`/`HttpQueryExecutor`/`DataQueryService`）、统一查询端点 #27、host allowlist（空则全拒）。连接两条来源已契约化（bundle 声明优先 → 物理表回退），但物理表写入仍是运维 SQL 预置——无管理端点、无连接测试。C3 编排已实现 Webhook **入站**安全域（`flow_webhooks` + secret 域），且显式登记「外部 HTTP 写不做：需 outbox/幂等/对账，MVP 无消费者；触发条件 = 真实外部写集成需求」。C4 RBAC 提供了管理端点先例（#35–37、`FORBIDDEN` 403、DELETE 二次 404、防自利升级裁决）。C5 即「真实外部集成需求」兑现批次：以**增量**为骨架，不重复 C2 已有能力，不盲目对标竞品连接器水位（24–2800+）。

## 决定

1. **增量圈定**：本批做「连接管理面 + 出站通知动作 + 凭据加密列（裁定升级）」。复用既有表/执行器/allowlist，**零新表 + 1 expand 列、零新错误码、新配置项 +1（主密钥）**；不扩连接类型（postgres|http 维持）、不做连接器市场/数据源内省/Schema 浏览。
2. **连接管理面 = #38–42 五端点**：CRUD（#38–41，admin 门控 `connection:manage` app 域，鉴权/幂等形态逐字复用 C4 #35–37 裁决）+ 连接测试（#42，只测已存连接，拒绝内联 endpoint 探测——内联探测 = SSRF 探针面，构造上否决）。API 建的连接落物理表、**不进 bundle**（连接是运行期数据，改连接不触发重发版）；解析顺序不动（bundle 声明优先 → 表回退）。审计降级为用户态日志（连接是配置面非授权面，无权限 diff 价值；审计表触发条件登记）。
3. **编译期连接存在性校验放宽**：TS（node sidecar 无 DB，P3 §5.1 契约边界不可破）对 connectionId 只做形状校验；存在性权威判定移至运行期（bundle 内查 + 表点查，fail-fast 指名）。登记为双模式既有语义差距——与 `$path` 叶子路径同款先例，不新增编译期门禁。
4. **出站 Webhook = `notifyWebhook` 通知动作，at-most-once**：动作白名单 6→7；POST + 固定头 + `credential_env` 认证；目标 host 必须在既有 `DIMLU_C2_HTTP_ALLOWLIST`；3s 超时、body ≤16KB（编译期）、响应 ≤64KB 丢弃不存。**无重试、无 outbox、无投递账本**——失败 = run 失败指名（复用 ACT_HI 步骤 + lastError，不新增投递表）；非 2xx = 失败（fail-fast，不把 4xx 当成功）；流程重跑 = 重复通知，外部系统按业务键幂等。outbox 档位升级须回签（Spec §13-1，2026-12-16 已拍板 = A）。
5. **delegate 白名单 5→6 bean**：新增 `flowNotifyWebhookDelegate`，翻译器闭合集合同步；C3 §6.1 三判据不变（Java 无 `flow.*` issue 逻辑、引擎只收 `bpmnHash` 比对产物、delegate 白名单封闭）——任意 Java 调用仍构造上不可达。
6. **权限点 16→18**：`connection:read`（app 域，三值 Y——editor/viewer 起草 transport 与流程需要列连接）、`connection:manage`（app 域，admin only——出站面配置与 `webhook:manage`/`apikey:manage` 同级）。`notifyWebhook` 不设新权限点（动作白名单是能力边界不是权限边界）。
7. **凭据治理 = 加密列升级（主理人 2026-12-16 裁定，推翻初版 env 引用倾向）**：`data_connections` +1 expand 列 `credential_cipher`（可空 + `num_nonnulls(credential_env, credential_cipher)=1` 互斥 CHECK）；算法 AES-256-GCM（JDK JCA，零新依赖），格式 `v1.<nonce>.<ciphertext>`，**AAD 绑定 `tenantId|appId|connectionId`**（跨行挪用密文必然解密失败）；主密钥 env 配置 `DIMLU_C2_CREDENTIALS_MASTER_KEY`（启动 fail-fast 指名字段，E18；**丢失 = 全部加密凭据不可恢复，显式登记**；托管定案 = 主理人 2026-12-17 拍板：**主密钥入密钥库/离线备份**，为部署前置 runbook 步骤——见 Spec §15.1）；#39/#40 凭据二选一写入（`credentialEnv` 或明文 `credential`，**写后不可读回**），`credentialSource:'env'|'encrypted'` 回显；**双轨共存**：存量 env 引用行行为逐字节不变，env→vault 迁移为可选 runbook 脚本（不自动执行——隐式副作用违背显式失败纪律）；主密钥轮换 = 双密钥窗口（`..._PREVIOUS`）+ 重加密 runbook，不走 API；解密只发生在 #42/#27/notifyWebhook 三个既有消费点，失败 503 `credential_decrypt` 指名。设计全量见 Spec §15（AC-INT-15..20、工程量落账）。
8. **主密钥 env 命名定案（架构师）**：`DIMLU_C2_CREDENTIALS_MASTER_KEY`——对齐 C2 配置命名空间（`DIMLU_C2_DATA_MODE`/`DIMLU_C2_HTTP_ALLOWLIST` 同族）；主密钥是平台配置（启动校验），连接凭据是数据（运行期 fail-fast）——两层校验时点不同、裁定并存。

## 后果

- **变容易的**：连接增删改免运维 SQL；配置错误在 #42 当场暴露（从「业务查询时才发现」提前）；外部系统可收到流程事件通知；**加连接自助闭环——凭据直接填入、平台加密保管，不再依赖运维配 env**；Expand-only 单列迁移，存量 env 引用连接升级零触碰；C3 登记的触发条件闭环。
- **变困难的**：连接是运行期数据——发布后改/删连接影响历史 release 的查询行为（bundle 内声明不受影响；「连接随版本冻结」需求需回签）；编译期不再保证 connectionId 存在（无效连接在运行期 fail-fast）；notifyWebhook 丢失/重复语义由外部系统承担（at-most-once 的直接代价）；连接变更溯源弱于 membership 审计（日志轮转）；**加密子系统是本批工程量最大增量**（`CredentialVault` + 端点写入面 + 执行链三处改造 + 迁移/轮换双 runbook + AC +6，落账见 Spec §15.8）；主密钥丢失不可逆（全部加密凭据仅能手工重录）。
- **引出的新决策**：投递保障档位、连接 CRUD 角色档位、凭据治理升级时机——三项已拍板（2026-12-16：A/A/**B**）；主密钥托管与备份纪律（Spec §13-9，用户过目待拍板）、env 双轨退役时限（§13-10 可定知会默认永续双轨）；mysql/OAuth/引用级联/审计表各带触发条件登记。

## 备选方案

| 方案 | 为什么没选 |
|---|---|
| outbox + 投递账本 + 重试 + 对账 | 独立子系统体量（≈半个 C3）；通知场景容忍偶发丢失；MVP 消费者要求「恰好一次」的实证为零——留作 §13-1 拍板项而非本批默认 |
| 连接声明整体迁回 bundle（API 建连接也随版本冻结） | 改连接必重发版，运维负担反噬管理面的存在理由；运行期数据与发布快照职责错配（webhook secret 同款裁定先例） |
| TS 编译期直连 DB 校验 connectionId | 打破 node sidecar「无状态、无 DB」契约（P3 §5.1）；校验权威分裂 |
| #42 支持内联 endpoint 探测 | 开放 SSRF 探针面（任意 host 3s 探测），构造上否决，永久不做 |
| 连接 CRUD 放宽 editor | 出站面配置风险与 secret 治理同级；放宽是矩阵一行变更，留 §13-2 拍板 |
| 本批扩 mysql/OAuth 连接类型 | 无消费者；方言/连接池/OAuth 生命周期各是独立面，防蔓延 |
| 凭据加密列随管理面同步做（初版倾向，**已被裁定推翻**——加密列升级为本批决定 7） | 初版否决理由：主密钥治理/轮换/re-encrypt 全套无消费者、env 引用未实证阻塞——论证如实保留；用户拍板自助闭环价值 > 子系统成本，代价已落 Spec §15.8 |
| secret manager / 外部托管 KMS | 主密钥自管（env + fail-fast）够 MVP；托管 KMS 引入外部依赖与云锁定，触发条件：合规审计要求托管 KMS |
| env→vault 自动迁移（启动时改写 DB） | 启动时隐式读 env 改写数据 = 隐式副作用，违背显式失败纪律；剥夺运维知情权——改用可选 runbook 脚本（Spec §15.3） |
| 主密钥轮换走 API | 平台运维操作非租户语义；API 轮换 = 主密钥权限面暴露——改用双密钥窗口 runbook（Spec §15.6） |
| 凭据历史版本保留（轮换留旧密文） | 无消费者；审计需求并入 §5.3 审计表触发条件重签 |
| notifyWebhook 可配置 method/自定义头 | 头注入面 + 语义膨胀；POST+固定头覆盖通知场景 |
| 非 2xx 可配置容忍 | fail-fast 纪律；容忍 = 静默吞错变体 |
| outbox + 投递账本 + 重试 + 对账 | 独立子系统体量（≈半个 C3）；通知场景容忍偶发丢失；MVP 消费者要求「恰好一次」的实证为零——留作 §13-1 拍板项而非本批默认 |

## 关联决策

- 依赖：ADR-0011（双数据源/连接表/凭据模型——本 ADR 是其管理面与出站面增量；决定 7 按裁定升级其凭据治理条款）、ADR-0016（Flowable 引擎/delegate 白名单/ACT_HI 历史复用）、ADR-0017（RoleAuthorizer 两形态/管理端点先例/403 语义）。
- 修订：C3 §5.3 五 bean 闭合集合 → 6 bean（本文件扩签登记）；C3 §12「外部 HTTP 写不做」触发条件兑现并重述为「outbox 档位不做，通知档位本批做」；C2 §14-3「凭据 env 引用」拍板由本文件决定 7 按主理人裁定升级（env 引用降级为双轨兼容面）。
- 后续触发：Spec §8 明确不做表逐条登记（连接类型/outbox/引用级联/审计表/Schema 内省/托管 KMS 等）；主密钥托管备份纪律已拍板（2026-12-17 = 入密钥库/离线备份）。
