# Dimlu P1 放行决策记录（2026-12-12）

**决策：GO**。主理人（BOSS）于 2026-12-12 23:19 明确签字放行并授权 push。
本文件不覆盖 `evidence/p1/final-20261202/GO-NOGO.md` 的历史 NO-GO 裁决（该裁决针对当时快照），仅记录在此之后缺口闭合与最终放行。

## 放行依据（全部有实证，证据在 outputs/ 与 evidence/p1/）

| 项 | 结论 | 关键证据 |
|---|---|---|
| 签名密钥轮换（P0 缺陷） | 已修复并实证：key_id 双密钥、无损轮换、启动覆盖检查 | 真 HTTP 轮换 E2E 47 步 PASS（最终 JAR）、ADR-0005、`outputs/p0d-acceptance/`、`outputs/p0f-closure/` |
| Redis bundle 缓存 HIT P95 | 9.088ms（单并发 1000 样本）/ 6.789ms（8 并发），≤200ms，四重命中证明 | `outputs/qa-redis-hit-107b/` |
| 编辑器 LCP | 5 次模拟 609–657ms（均 633.2ms），≤2500ms，较 4415ms 基线降 85.7% | `outputs/n1b-first-shell/`（模拟口径，见边界） |
| 依赖治理 | Boot 3.5.14 / Cloud 2025.0.3 / PG 42.7.15 / Tomcat 10.1.59 / plugin-react 6.2.1，OSV：Boot/PG/npm 侧 0 | `outputs/p0b-evidence/`、`outputs/p0d-acceptance/osv-new-versions.log` |
| 恢复演练 | RPO=3.422s / RTO=14.566s（≤300s/1800s），最终 JAR（jarSha256 精确一致） | `evidence/p1/ac25-cfe05029a982-drill/` |
| 工程门禁 | `--min-sev P0` → P0 0/38、exit 0 | `outputs/p0f-closure/README.md` |
| 兼容矩阵 | A=iOS Safari / B=微信 X5 / C=低端安卓明确不支持；桌面 Chrome 158 / Edge 159 实测支持 | P1-SPEC §8.6、`outputs/n4-compat-matrix-availability.md` |
| 代码与契约 | 5 个提交已 push（6c6b023..d27474f）：后端控制面+缓存、DOMPurify 3.5.1、key_id+依赖升级、首屏壳、ADR+契约 | origin/main |

## 边界与残留（放行附带，需记账）

1. **LCP 为移动端模拟口径**（静态壳段落为 LCP 元素），非真机数据；与 §8.6 不支持声明一致，不外推 A/B/C。
2. **spring-web 6.2.18 两条 OSV**（GHSA-7m2p-62gw 修于 6.2.19）——BOM 管理版本，未授权覆盖，仅标注。
3. **恢复演练为合成数据**，非生产实库；备份调度（每日全量+WAL 保留+异地副本+新鲜度告警）未纳入流程。
4. **E08 stats 端点**：SECURITY-WAIVER 成立的前提是 P1 内网可信+单租户；公网化或多租户前必须迁 `/internal/**` 或加鉴权并按 tenant 分键。
5. **部署前置**：新必填 env `DIMLU_P1_SIGNING_ACTIVE_KID`（`DIMLU_P1_SIGNING_SECRET` 语义收窄为 active 的 secret），部署前必须按 ADR-0005 配置，否则启动失败（fail-fast）。
6. 未 push 的本地内容：17 个 M 无关 WIP 与证据产物目录，按项目惯例不入库。

## 放行范围

- 放行的是 **P1 契约范围**（单租户、内网、无认证），不包含 P2/P3 项（JWT 多租户、流程引擎、Node 编译等）。
- push 已执行（用户授权）：`git push origin main` → `6c6b023..d27474f`，未部署生产。
