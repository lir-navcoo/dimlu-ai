# Dimlu 文档路由（ROUTER）

> 唯一入口：按阶段 / 按症状 / 按契约定位文档，避免 `docs/` 与 `outputs/` 中的历史材料淹没现行口径。
> 冲突时以**最新 Spec + ADR 勘误/裁决**为准；历史 ADR 正文保留原貌，勘误与裁决见 `docs/decisions/ADR-0020..0023`。

## 一、按阶段（开工前必读）

| 阶段 | 必读 | 产出 / 门禁 |
|---|---|---|
| 开工 / 状态接手 | `PROJECT_STATE.md` → 本文件 | 确认当前批与待决策 |
| 契约 / 架构 | `docs/specs/P1-SPEC.md`、`docs/architecture.md`、`docs/tech-stack.md`、`docs/decisions/ADR-0007-spring-cloud-bom-lock.md` | 契约变更须架构师签发，不改历史 ADR |
| 设计 / 前端 | `docs/specs/P4-SPEC-CONSOLE.md`、`docs/specs/P1-SPEC.md`（AC-24 锁 lucide-react） | `scripts/gates/gates.py` G 系列、首屏预算门禁 |
| 后端 / 数据 | `docs/api/openapi.yaml`、`dimlu-core/db/schema.sql` | `mvn -f dimlu-core/pom.xml test`、E 系列门禁 |
| 验收 / 部署 | `docs/deployment.md`、`docs/runbooks/credential-vault-runbook.md` | 真库 E2E `scripts/e2e/run-e2e.sh`、CI `.github/workflows/e2e.yml` |
| 评审整改 | `outputs/global-review/GLOBAL-REVIEW.md` → `REMEDIATION-20261220.md` → 各维度 review | 逐条留痕，不静默降阈值 |

## 二、按症状 / 主题

| 症状或主题 | 去哪查 |
|---|---|
| 登录 / JWT / 刷新 / env 模式退役 | `docs/specs/P2-SPEC-JWT.md`、`docs/decisions/ADR-0008-jwt-authentication.md`、`ADR-0021-env-retirement-errata.md`、`docs/specs/P5-SPEC-ENV-RETIREMENT.md` |
| 开放 API / 含写端点 / SignedBundle schema | `docs/specs/P4-SPEC-OPENAPI.md`、`docs/api/openapi.yaml`、`SignedBundleOpenApiContractTest` |
| 数据行 / 凭据加密 / CSV 导出 / HTTP allowlist | `docs/specs/P4-SPEC-DATA.md`、`docs/runbooks/credential-vault-runbook.md`、`ADR-0011-dual-data-source.md` |
| 流程 / Flowable / BPMN / Webhook / deadletter | `docs/specs/P4-SPEC-ORCHESTRATION.md`、`ADR-0015-orchestration-lightweight-engine.md`、`ADR-0016-orchestration-flowable-engine.md`、`ADR-0018-integration-increment.md`、`ADR-0022-flowhashes-contract-errata.md` |
| 扩展 / SDK / descriptor / AST 策略 | `docs/specs/P4-SPEC-EXTENSIBILITY.md`、`ADR-0012/0013/0014`、`docs/extension-guide.md` |
| RBAC / 应用 membership / 共编 | `docs/specs/P4-SPEC-RBAC.md`、`ADR-0017-rbac-tenant-level-roles.md`、`dimlu-core/scripts/check-rbac-single-point.py` |
| 集成 / Webhook 入站 / 连接管理 / O1–O4 advisory | `docs/specs/P4-SPEC-INTEGRATION.md`（§16.4 A-1/A-2、§16.6 O1–O4） |
| 控制台 / 首屏预算 / CSP / Trusted Types / 懒加载 | `docs/specs/P4-SPEC-CONSOLE.md`、`ADR-0023-first-load-budget-contract.md`、`outputs/global-review/FIRST-LOAD-FEASIBILITY-20261221.md`、`outputs/global-review/TT-CHROME-EVIDENCE-20261228.md`、`scripts/check-first-load-budget.mjs` | 预算口径以 ADR-0023 三层契约为准（旧 180KB 退役）；TT 二期经真实 Chrome 实测否决直接启用 |
| 备份 RPO/RTO / 主密钥 / 健康检查 / TLS | `docs/deployment.md`、`docs/runbooks/credential-vault-runbook.md`、`docs/runbooks/observability-bronze.md`、`outputs/global-review/REMEDIATION-20261220.md`（P0-2 / D-05 / D-04） |
| SLI/SLO / 告警 / 备份新鲜度 / 失败通知 | `docs/runbooks/observability-bronze.md`、`dimlu-core/scripts/backup/check-backup-freshness.py`、`dimlu-core/scripts/backup/scheduled-backup.sh` |
| “页面保存丢编辑” / “懒加载没生效” / “门禁假绿假红” | `outputs/global-review/frontend-review.md`、`backend-review.md`、`qa-review.md` |
| CI / 门禁矩阵 / 发布前检查 | `.github/workflows/ci.yml`、`.github/workflows/e2e.yml`、`docs/deployment.md` §15 |
| ADR 决策链 / 依赖版本锚定 / 审计证据 / 商业化放行 | `docs/decisions/ADR-0007-spring-cloud-bom-lock.md`、`docs/decisions/ADR-0020..0023`、`outputs/global-review/COMMERCIAL-READINESS-20261228.md`、`outputs/global-review/`、`evidence/p1/QA-REPORT.md` | 生产放行条件以 `COMMERCIAL-READINESS-20261228.md` §四为准 |

## 三、新增内容登记规则

任何新增 Spec / ADR / Runbook / 检查脚本：
1. 登记进本文件对应行（否则查不到）；
2. 属于新 ADR 时，写清与既有 ADR 的关系，矛盾以**新建勘误 ADR**留痕，不改历史正文；
3. 新门禁检查器挂进 `npm run build` / `scripts/gates/` 自检 / CI，否则不会被执行。
