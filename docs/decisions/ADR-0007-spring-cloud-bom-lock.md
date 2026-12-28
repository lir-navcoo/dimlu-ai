# ADR-0007: Spring Cloud BOM 与核心依赖版本锚定（补记 2026-12-28）

- 状态：已接受（补记 P1-SPEC §0.2、ADR-0005 编号台账与 `architecture-review.md` F6 承诺的「ADR-0007 待补」缺口；本文件只记录既有事实，不新定技术方向）
- 决策者：首席架构师高见远（版本锚定）；主理人（编号占用与依赖治理拍板）
- 编号说明：ADR-0001 与 ADR-0002 各自预留过「ADR-0004」，ADR-0002 另预留 ADR-0005 于流程引擎隔离；主理人 2026-12-12 将 **0005 用于签名密钥治理**、**0007 用于 Spring Cloud BOM 版本锁定**（详见 `ADR-0005-signing-key-lifecycle.md` §编号冲突台账）。0004 双预留作废，见本文「关联决策」。

## 背景

`P1-SPEC.md §0.2` 要求开工首日锁定明确 GA 版本并写入 ADR-0007，禁止 `latest` / `RELEASE` / `+`。2026-12-19 全局评审 `architecture-review.md` F6 指出：实际 `dimlu-core/pom.xml` 已锁定 `2025.0.3`，但权威记录仍停留在「待补」，且 `P1-SPEC.md:918` 实现注记还停留在旧版本、指向已被占用的 ADR-0005，版本锚定留痕断裂。

## 决定

以 `dimlu-core/pom.xml` 当前生效值为唯一权威锚点，登记如下（全部写死 GA 版本）：

| 组件 | 锁定版本 | 依据 / 备注 |
|---|---|---|
| JDK / Maven | 21.0.13 / 3.9.16 | 本机已装，ADR-0003 |
| Spring Boot Parent | `3.5.14` | `pom.xml:17` |
| Spring Cloud BOM | `2025.0.3`（Northfields 线） | `pom.xml:33`，与 Boot 3.5.x 兼容矩阵对齐 |
| Tomcat | `10.1.59` | `pom.xml:31`，显式覆盖 Boot BOM 管理的 `10.1.54`（OSV 14 条公告含 CRITICAL CVE-2026-43515；`10.1.59` 同 minor patch 级 OSV 0 条） |
| MyBatis-Plus | `3.5.14` | `pom.xml:34`；JSqlParser 拦截器拆独立 artifact `mybatis-plus-jsqlparser:3.5.14` |
| PostgreSQL Driver | `42.7.15` | `pom.xml:35` |
| AWS SDK v2 | `2.29.29` | `pom.xml:36` |
| json-schema-validator | `1.5.9` | `pom.xml:37` |
| nimbus-jose-jwt | `10.3` | `pom.xml:42`，P2-SPEC-JWT §0.2 HS256 最小 API 面；`spring-security-crypto` 随 Boot BOM（6.5.10） |
| Flowable | `7.1.0` | `pom.xml:48`，`flowable-process-engine` starter-process 最小嵌入形态（ADR-0016 / P4-SPEC-ORCHESTRATION §0.2） |

### 版本演进史（按提交时间）

1. `069b9dc`（2026-12-12）：P1 后端控制面开工，按 `P1-SPEC.md:918` 实现注记锁定 `2024.0.3` / Boot `3.4.13`。
2. `13a8847`（2026-12-12）：签名密钥 `key_id` 治理轮次同步升级依赖至 `2025.0.3` / Boot `3.5.14`，并显式覆盖 Tomcat `10.1.59`；`P1-SPEC.md` 实现注记未同步回写（本 ADR 补记闭合）。
3. `06526b0`（2026-12-13）：P2-JWT 引入 `nimbus-jose-jwt:10.3`。
4. `a750772`（2026-12-16）：C3 引入 `flowable:7.1.0`（starter-process）。

## 后果

- 版本升级必须走依赖治理轮次：写死 GA 版本、记录 OSV/兼容矩阵依据、同步本 ADR 与 `P1-SPEC.md §0.2`；禁止动态版本。
- 升级 Boot / Cloud BOM 时须复验启动探针、JWT 密钥环、Flowable 表结构与真库 E2E（`.github/workflows/e2e.yml`）。

## 关联决策

- **取代/闭合**：`P1-SPEC.md §0.2` 与 §实现注记 §1 的「ADR-0007（待补）」承诺；`ADR-0005-signing-key-lifecycle.md` §编号台账的 0007 留位。
- **编号作废**：ADR-0001 `:47,92` 预留的「ADR-0004 流程引擎执行隔离策略」与 ADR-0002 `:83` 预留的「ADR-0004 多租户边界」均已由后续决策覆盖（流程引擎见 ADR-0016；多租户边界见 ADR-0017 与 TenantContext 实现），**ADR-0004 双预留作废，不再补号**。
- **上游**：ADR-0002（Java 后端架构）、ADR-0003（Spring Cloud 技术栈选型）。
- **下游**：ADR-0005（签名密钥，0005 占用）、ADR-0008（JWT / nimbus-jose-jwt）、ADR-0016（Flowable 7.1.0）。
