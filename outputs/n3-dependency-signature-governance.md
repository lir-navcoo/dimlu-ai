# N3 依赖与签名治理 —— 只读盘点与可执行建议清单

**角色**：架构师 高见远（mvp-dev-expert-team-architect）
**日期**：2026-12-12
**任务性质**：只读盘点。未改代码、未改契约、未改门禁、未 git 提交、未触碰生产。
**范围**：依赖治理现状（npm / Maven）、`signing-secret` 生命周期与轮换、ADR/契约一致性。

---

## 0. 取证口径与联网状态

| 数据源 | 状态 | 原始证据 |
|---|---|---|
| npmjs 公开 registry（dompurify / monaco-editor 元数据） | **已联网核实**（HTTP 200） | 本文引用 `https://registry.npmjs.org/dompurify`、`/monaco-editor` |
| npm audit（公开 registry，仅锁文件） | **已联网核实**：`critical 0 / high 0 / moderate 0 / low 0 / total 0` | `outputs/n3-evidence/npm-audit-public.json` |
| OSV.dev `querybatch` + `vulns/{id}` | **已联网核实**：150 个 Maven artifact、101 条唯一公告、21 个 artifact 命中 | `outputs/n3-evidence/osv-all-query.json`、`osv-all-result.json`、`osv-vulns/*.json` |
| Maven Central `maven-metadata.xml` | **已联网核实**（Spring Boot / PostgreSQL） | 正文引用 `repo.maven.apache.org/maven2/...`；版本存在性据此判定 |
| `mvn -o dependency:tree` | 本地执行成功（离线解析） | `outputs/n3-evidence/mvn-dependency-tree.txt` |
| `deps_check.py --offline --json` | 本地执行成功，退出码 1 | 见 D-03 |
| 项目默认 npm registry | `https://registry.npmmirror.com`；其 `/-/npm/v1/security/audits/*` 返回 **404 NOT_IMPLEMENTED**，本地 `npm audit` 无法工作 | 命令输出已记录；故改用公开 registry 复核 |

**不编造**：本文所有 CVE/GHSA 编号、受影响区间、修复版本均来自 OSV.dev / GitHub Advisory / Maven Central 原始响应，原始 JSON 已落 `outputs/n3-evidence/`，可逐条复核。凡"当前不可触发"均写明触发条件，不等于"无漏洞"。

---

## 1. 结论速览

1. **没有 npm 侧未闭合高危**：DOMPurify 双层修复已提交（`8e17c4a`），公开 registry 复扫 0 漏洞。但有两条治理债：`@vitejs/plugin-react: latest` 使门禁 L02 直接 FAIL；`overrides` 与构建守卫硬编码 3.5.1，长期维护需要明确触发条件与责任人。
2. **Maven 侧存在实质风险，不是"干净"**：OSV 全量传递扫描命中 21 个 artifact / 101 条公告。直接锁定的 PostgreSQL `42.7.7` 有 2 条 HIGH（修复版 42.7.12，最新 42.7.15），可低代价修；更麻烦的是 Spring Boot `3.4.13` 所在 3.4 线已无补丁版（3.5.14 / 4.0.6 才修），升级不是 patch bump，而是跨 minor + Spring Cloud BOM 对齐。多条 CRITICAL 的触发特性（Tomcat security constraints、SSE fragments、XsltView）P1 未使用，属"潜伏"而非"当前可打"。
3. **存在 P0 级设计缺陷 —— 签名密钥不可轮换**：签名用单把全局 HMAC 密钥、无 `key_id`、无多密钥并存；**每次读取 bundle 都用当前密钥验签**，因此轮换一次会让全部历史 release 的 `GET bundle` 变 422，缓存命中也救不了（HIT 同样验签，失败后删缓存回源仍验签失败）。仓库无任何轮换 / 泄露应急 SOP，`PROJECT_STATE.md:43` 甚至记录事故中"不变更原签名密钥"。
4. **ADR 完全未覆盖密钥治理**：3 份 ADR 无一定义密钥来源、生命周期、轮换或泄露处置；ADR-0002/0003 状态仍是"提议"，`pom.xml:8-12` 明写"待架构师补 ADR-0005"但仓库无该文件。

### 是否有 P0 风险

**有，但不是运行时爆炸，而是"不可逆治理缺陷"**：签名密钥轮换 = 全量历史 release 422，且泄露无可执行应急路径。是否**阻塞 P1 放行需主理人决策**（见 §4 决策门 D1）：若明确承诺 P1 期间不轮换、并接受"泄露即全量重签"的恢复代价，可带书面风险放行；若不接受，则应在放行前实现 `key_id` + 双密钥并存。**我不替用户/主理人定这个取舍。**

---

## 2. 建议清单（证据 + 风险 + 动作 + 是否阻塞）

### A. 依赖治理

| 编号 | 现状证据（文件:行） | 风险等级 | 推荐动作 | 是否阻塞 P1 放行 |
|---|---|---|---|---|
| **D-01** DOMPurify 修复已闭合 | `package.json:53-57` overrides 钉 `dompurify@3.5.1`；`package-lock.json:2663-2664` 实际解析 3.5.1；`package-lock.json:3901-3907` Monaco 0.57.0 原始声明 3.4.15；`scripts/monaco-purify.ts:9-14,36,50,53,69,79` 校验 wrapper/ESM 双哈希并拒绝旧副本；`vite.config.ts:5-7,18-19` 双入口装插件；公开 npm audit 0 漏洞 | 低（已修） | 保持现状；把"公开 registry 复扫 0 漏洞"写入放行证据。旧公告首修版 3.5.0、当前 latest 3.5.1（`registry.npmjs.org` 核实） | 否 |
| **D-02** `overrides` 长期维护风险 | 同一版本/摘要散落 3 处：`package.json:53-57`、`scripts/monaco-purify.ts:9-14`、`package-lock.json:2663-2664`；override 键是 `monaco-editor@0.57.0`（版本限定），守卫 `scripts/monaco-purify.ts:36` 强制 Monaco 必须 0.57.0；历史结论 `outputs/dimlu-monaco-dependency-90.md:12-17` 明确"暂时维护这条构建规则，待官方稳定版修两层后删除" | 中 | 给这条临时规则登记 owner + 失效触发条件（上游 Monaco 同时修 dependency 与内嵌 ESM 时删除）；把"override 版本 = 脚本 newVersion = 锁文件版本 = 摘要"做成一次性断言脚本，避免三处漂移 | 否（信息/跟进项） |
| **D-03** 依赖门禁当前 FAIL | `package.json:43` `"@vitejs/plugin-react": "latest"`；`scripts/gates/deps_check.py:166-168` L02 浮动版本即 FAIL；本地实跑 `deps_check.py --offline --json` 退出码 1，报 `L02 1 个依赖未固定版本：@vitejs/plugin-react` | 中（构建可复现性） | 将 `"latest"` 改为锁文件已解析的确切版本（1 行改动），重跑门禁到 0 | **是（门禁 FAIL，1 行修复）** |
| **D-04** 审计源盲区 | 项目 `npm config get registry` = `registry.npmmirror.com`；该镜像 audit 端点 404 NOT_IMPLEMENTED；`scripts/gates/deps_check.py:190-219` 审计失败只给 `[SKIP]`，`233-239` 注明"没审计 ≠ 通过" | 中 | CI 固定用 `npm audit --registry=https://registry.npmjs.org --package-lock-only`（或把镜像 audit 能力列为前置检查）；SKIP 不得作为放行依据 | 否（本次已人工复核；需制度化） |
| **D-05** PostgreSQL 驱动 2 条 HIGH | `dimlu-core/pom.xml:31` `postgresql.version=42.7.7`；`mvn-dependency-tree.txt` 解析 `org.postgresql:postgresql:42.7.7`；OSV：`GHSA-98qh-xjc8-98pq`/CVE-2026-42198（SCRAM PBKDF2 无界迭代 DoS，CVSS 3.1 A:H，修于 42.7.11）、`GHSA-j92g-9f8w-j867`/CVE-2026-54291（通道绑定静默降级，CVSS 4.0，修于 42.7.12）；Maven Central latest=42.7.15 | 高（可修） | `pom.xml:31` 升到 `42.7.15`（≥42.7.12 即闭合两条），重跑后端测试与 AC-25 恢复演练 | **强建议放行前修（低代价，非决策题）** |
| **D-06** Spring Boot 3.4.x 无补丁线 + 传递面广 | `dimlu-core/pom.xml:16` parent 3.4.13、`:29` Spring Cloud 2024.0.3；`osv-all-result.json`：21 个 artifact 命中。`spring-boot@3.4.13` → CVE-2026-40973（本地攻击者接管 `ApplicationTemp`，修于 3.5.14/4.0.6；Maven Central 3.4 线止于 3.4.13，**无 3.4.x 修复版**）；`spring-boot-starter-actuator@3.4.13` → 2 条 HIGH 鉴权绕过（修于 3.5.12/4.0.4）；`tomcat-embed-core@10.1.50` → 7 CRITICAL/8 HIGH（含 CVE-2026-43515，修于 10.1.55）；`spring-webmvc@6.2.15`、`netty-*@4.1.130.Final`、`jackson-databind@2.18.5` 同理命中多条 | 高 | **需要决策门**（§4 D2）。补偿控制（若选择暂留）：不启用 Tomcat security constraints（代码无 Spring Security，已核）、不启用 SSE/XsltView（P1 仅 JSON API）、actuator 只暴露 `health,info` 且 `show-details: never`（`application.yml:43-50`）、容器不开放本地非信任用户。升级方案的代价是跨 minor 到 3.5.14 + Spring Cloud BOM 对齐 2025.0.x + 全量回归，不是 patch bump | **是（决策门：接受/升级/延期）** |
| **D-07** 传递依赖扫描未制度化 | 本次 `osv-all-result.json` 是一次性快照；仓库门禁 `scripts/gates/deps_check.py` 只做 npm，不覆盖 Maven；`pom.xml:7-12` 还留着"待架构师补 ADR-0005"的空位 | 中 | 把 `mvn -o dependency:tree` + OSV querybatch 固化为后端门禁（输出 artifact 清单与命中数），并在 ADR-0005 定义扫描节奏与豁免审批人 | 否（跟进项） |

### B. 签名密钥治理

| 编号 | 现状证据（文件:行） | 风险等级 | 推荐动作 | 是否阻塞 P1 放行 |
|---|---|---|---|---|
| **S-01** 单密钥、无 `key_id`、无多密钥并存 | `application.yml:64` `signing-secret: ${DIMLU_P1_SIGNING_SECRET}`；`DimluProperties.java:22-23` 唯一 `@NotBlank signingSecret` 单例；`CanonicalJson.java:86-95` HMAC-SHA256 只接 `secret` 字符串；`BundleBuilder.java:44-48` 签发、`:100-101` 验签都用 `props.getSigningSecret()`；`db/schema.sql:74-96` release 表只有 `signature`，无 `key_id/kid/version`；`P1-SPEC.md:262-283,469-490` 契约同样无 kid | **P0（设计）** | 走 §4 D1 决策门：A=单密钥 + 明确"不轮换"承诺 + 全量重签 SOP；B=签发/验签引入 `key_id`，bundle 与 release 带 kid，验证期双密钥并存。二者不可兼得"无损轮换"以外的模糊状态 | **是（决策门；必须落 ADR）** |
| **S-02** 轮换 = 历史 release 全量 422 | `ReleaseService.java:154-181` 读链路：Redis HIT 也调 `decodeAndVerify`（`:163`），失败只删精确 key 后回源 RustFS，回源再 `decodeAndVerify`（`:178`）仍用当前密钥；`BundleBuilder.java:100-105` 不符即抛 422；`P1-SPEC.md:489` "不渲染、不重试、不静默放行"；`P1-SPEC.md:353` GET bundle 明确 422 语义；`PROJECT_STATE.md:43` 记录事故中"不变更原签名密钥" | **P0（设计）** | 若选 A：SOP 写明轮换等价于"停用旧密钥对应部署 + 全量重签/重建 release + 清 `bundle:*` 缓存"，并接受 release 不可变契约（`P1-SPEC.md:283`）被破例；若选 B：轮换窗口内按 kid 选旧/新密钥，Gradual 过渡后下线旧 kid。禁止"直接改 env 然后重启"这种无脚本操作 | **是（与 S-01 同一决策）** |
| **S-03** 密钥来源与强度无约束 | `dimlu-core/.env.example:20-21` 占位 `CHANGE_ME_signing_secret`；`dimlu-core/README.md:55` 示例 `'change-me-in-real-env-32chars-min'`（字面弱值）；`DimluProperties.java:22-23` 只校验非空、无长度/熵要求；`prodsim_common.py:24` 把它列为 managed key；`ac25_drill.py:76` 经 env 注入 | 高 | 启动校验最小 32 字节（`@Size(min=32)` 或显式 fail-fast），生成用 `openssl rand -hex 32`，经密钥管理/注入通道下发；禁止把示例字面值带进任何非本地环境。此项 1 处校验改动 + 1 条运维规范即可闭合 | 建议放行前补（低代价） |
| **S-04** 泄露应急路径不存在 | 全仓检索无 revoke / 轮换 SOP / 重签脚本；`P1-SPEC.md:283` release 不可变、`bundle_key` 不含 signature（`:487`），因此"同 key 覆盖对象重签"在技术上可行但会同时需要改 `release.signature`（`db/schema.sql:87`）与清 Redis，契约未授权 | 高 | 写一页 Runbook：发现泄露 → 隔离/停服 → 新密钥(带 kid)启用 → 按 bundle_key 重签并覆盖 RustFS 对象、同步 release.signature（走审批破例）→ 清 `bundle:*` → 抽查历史 release 200 → 复盘。无 Runbook 前不得声称"泄露可处置" | 是（文档即可，不阻塞代码） |
| **S-05** 作用域：一把密钥覆盖全租户 | `DimluProperties.java:14-23` 全局单例；`application.yml:61-62` tenant/user 为全局 env 注入；无 per-tenant 密钥维度 | 中高 | P1 至少明确这是"单部署单密钥"，禁止跨环境复用；多租户 SaaS 化时随 S-01 的 kid 一并按 tenant 分键 | 否（演进项） |
| **S-06** 验签只在服务端（边界澄清） | 前端 `src/api/release.ts:14` 只声明 `signature: string` 字段，无 HMAC 实现；`P1-SPEC.md:488-490` 规定 Java `CanonicalJson` 唯一实现、服务端验签后浏览器渲染 | 信息 | 在契约里写清"浏览器不持有密钥、不验签，服务端验签是唯一防伪边界"，避免后续有人误以为前端已验签而削弱服务端校验 | 否 |
| **S-07** ADR 未覆盖密钥治理 | `docs/decisions/ADR-0001-backend-stack.md:3` 已被取代；`ADR-0002:3` 与 `ADR-0003:3` 状态仍"提议"；`ADR-0002:30` 只说"Java 只验 hash/签名"，未定义密钥生命周期；`ADR-0003:22-39` 只管框架/依赖/存储/ORM；`pom.xml:8-12` 声明待补 ADR-0005 但 `docs/decisions/` 无该文件；仓库未找到 `openapi.yaml`/`API.md`，事实契约是 `P1-SPEC.md` | 高（治理） | 补 `ADR-0004` 签名密钥生命周期（来源/作用域/轮换/泄露/不可变契约破例），补 `ADR-0005` 依赖基线与扫描节奏；把 ADR-0002/0003 状态推进到"已接受"或标注为何停留。若采纳 kid，须同步更新 `P1-SPEC.md:262-283,469-490` 的字段定义（我未改契约，留待决策后由契约签发人执行） | 是（决策门产出物） |

---

## 3. 证据路径索引

- 扫描原始数据：`outputs/n3-evidence/`（`npm-audit-public.json`、`mvn-dependency-tree.txt`、`osv-all-query.json`、`osv-all-result.json`、`osv-ids.txt`、`osv-vulns/*.json`、`osv-query.json`、`osv-result.json`）
- 关键公告详情（已在 `osv-vulns/` 逐条落盘）：`GHSA-98qh-xjc8-98pq`、`GHSA-j92g-9f8w-j867`、`GHSA-wwpq-f5c3-7hvx`、`GHSA-5m62-pw8w-7w9f`、`GHSA-8hfc-fq58-r658`、`GHSA-c4c3-7fpv-j4q5`
- 本文：`outputs/n3-dependency-signature-governance.md`
- 既有相关结论：`outputs/dimlu-monaco-dependency-90.md`、`outputs/shared-dompurify-94-RoleVerdict.md`、`outputs/qa-shared-dompurify-95-RoleVerdict.md`
- 未改动：源码、`package.json`/锁文件、`pom.xml`、门禁脚本、ADR/契约、git 索引

---

## 4. 需要主理人/用户拍板的两件事（我不代决）

**D1 — 签名密钥策略（P0）**

| 选项 | 代价 | 回报 |
|---|---|---|
| A. 维持单密钥，书面承诺 P1 不轮换，补泄露 Runbook | 低（文档 + 一处强度校验）；泄露后必须全量重签、破例改 release 行 | P1 可按期放行，风险被明确记账 |
| B. 放行前实现 `key_id` + 双密钥并存 | 高（schema 加列、bundle/release 契约、验签逻辑、缓存清理、回归）；需重新走契约签发 | 可无损轮换、泄露可按 kid 精准失效 |

**D2 — Spring Boot 依赖线（高）**

| 选项 | 代价 | 回报 |
|---|---|---|
| A. 维持 3.4.13 + 补偿控制（本清单 D-06 列明） | 零代码改动；保留 21 artifact / 101 公告风险敞口 | 不打断 P1 节奏 |
| B. 升 3.5.14 + Spring Cloud 2025.0.x | 中高（跨 minor、BOM 对齐、全量回归与 AC-25 复跑） | 关掉 3.4 线无补丁的结构性债务 |
| C. 延期放行直到完成 B | 时间成本最高 | 依赖面最干净 |

**建议顺序**：先 D1（决定 P0 是否带病放行）→ D3 `pom.xml` 升 PostgreSQL 42.7.15（低代价立即做）→ D03 固定 `@vitejs/plugin-react` 版本让门禁转绿 → D2 决策 → S-03/S-04/S-07 文档补齐 → D-02/D-04/D-07 长期治理。

**署名**：高见远 / mvp-dev-expert-team-architect
