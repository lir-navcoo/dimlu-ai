# Dimlu 商业化对齐总账（2026-12-28）

> 目标：把全局评审、竞品对标与 P2 治理中的**每一个问题**对齐到「可商业化低代码平台」的明确处置状态。
> 判定口径：**代码/契约/证据侧问题全部闭环**；生产放行仍 **NO-GO**，仅剩 2 项用户本机侧硬阻断（安全策略拦截，不可绕过）。

## 一、平台能力对齐（对标 10 个低代码平台共性核心 C1–C9）

| 能力 | 状态 | 契约 / 实现 / 真库证据 |
|---|---|---|
| C1 可视化拖拽 + 组件库 | 已成熟 | 29 物料 + 画布 + 多页面；P1-SPEC |
| C2 自建数据模型 | 已闭环 | `data_rows` JSONB、参数化 SQL、HTTP allowlist、加密凭据双轨；`P4-SPEC-DATA.md`、`ADR-0011`；E2E CRUD |
| C3 逻辑编排 | 已闭环 | Flowable 7.1.0 嵌入式 + TS→BPMN + Webhook + forEach + 图编辑器 + deadletter→failed 收敛；`P4-SPEC-ORCHESTRATION.md`、`ADR-0015/0016`；E2E A-2 段 |
| C4 RBAC + 共编 | 已闭环 | 租户级三角色 + 应用级 membership + 草稿共编 + 发布放宽 editor + 16 权限点单点；`P4-SPEC-RBAC.md`、`ADR-0017`；RBAC 单点检查 OK |
| C5 外部集成 | 已闭环 | 连接管理面 admin only + AES-256-GCM 加密列 + 双钥轮换 + at-most-once；`P4-SPEC-INTEGRATION.md`、`ADR-0018`；E2E C5 段 |
| C6 数据后台 | 已闭环 | 服务端流式 CSV 导出 + `X-Dimlu-Export-Total` 完整性 + 查询面板；`P4-SPEC-CONSOLE.md`、`ADR-0019`；E2E C6 段 |
| C7 OpenAPI 含写 | 已闭环 | 14 端点开放面 + `X-Api-Key` + 管理面 404 隐藏 + 读写分设限流 + 写审计；`P4-SPEC-OPENAPI.md`、`ADR-0010`；E2E C7 10 条断言 |
| C8 发布与分发 | 已成熟 | Draft→Revision→Release→Pointer、签名 bundle、key_id 双钥轮换、缓存；`ADR-0005` |
| C9 代码逃生舱 | 已闭环 | 构建期 npm 包 + descriptor + AST policy 四道闸门 + codeHash；`P4-SPEC-EXTENSIBILITY.md`、`ADR-0012/0013/0014` |

**复核**：`outputs/gap-analysis/gap-synthesis.md` §六已修正 2026-12-13 立项期「C2–C9 缺位」历史快照。

## 二、全局评审问题逐项处置

### P0（2 项）

| 项 | 处置 | 证据 |
|---|---|---|
| P0-1 列级 schema 漂移 | **已闭环** | C5 三条幂等 ALTER + 约束落 `dimlu-core/db/schema.sql`；2026-12-28 恢复演练用当前 schema 回读确认 `credential_cipher` 与 `ck_conn_cred_exclusive` 存在 |
| P0-2 定时备份断档 | **用户侧待执行（唯一硬阻断）** | `schtasks.exe` 受安全策略黑名单拦截，不能绕过；`scheduled-backup.sh` + 失败通知 + `check-backup-freshness.py` 已备；当前新鲜度实测 ALERT（marker 距约 8.8 天），与调度未注册一致 |

### P1（14 项交叉去重）

| 项 | 处置 | 证据 |
|---|---|---|
| F-01 源码视图保存丢编辑 | 已闭环 | `1aa5f42` + `tests/flow-editor-dual-view.test.tsx` |
| F-02 首屏预算假绿 | 已闭环（ADR-0023 方案 C） | 静态依赖图门禁 + 三层契约 main ≤350KB / 入口图 ≤500KB / lazy ≤250KB；实测 342.2 / 494.1 / 46.9KB |
| F-03 AST policy 绕过 | 已闭环 | `4a3b579` 成员名归一化 + CLI 递归扫描 + 假阴性夹具 |
| F-04 导出错误态卡死 | 已闭环 | `4a3b579` `clearExportError` |
| P1-1 DataRowService/FlowTrigger 事务 | 已闭环 | `1aa5f42` `@Transactional` |
| P1-2 nextReleaseNo 序号空洞 | 已闭环 | `1aa5f42` 序号入事务 + `ReleaseNoAtomicityTest` |
| A-2（F1）deadletter→failed | 已闭环 | `57ec479` 扫描收敛 + `ADR-0020` E-2；E2E A-2 段 6 条断言 |
| F2 env 模式存废 | 已闭环 | `5ade4cd` + `ADR-0021` + `P5-SPEC-ENV-RETIREMENT.md`，env 全退役 |
| F3 ADR-0010 状态矛盾 | 已闭环 | `77f577e` `ADR-0020` 勘误留痕 |
| D-03 `.env.example` 起栈 | 已闭环 | `P5` 清理 + compose 验证 |
| D-04 Bronze SLO/告警/healthcheck | 已闭环 | `docs/runbooks/observability-bronze.md`、失败 webhook、条件 HSTS、`GET /actuator/health` 200 探测 |
| D-05 主密钥离线备份 | **用户侧待执行** | `escrow-master-key.py` 已备（拒绝仓库/备份域、只打印指纹、`--check`）；需插离线介质执行并移除同域副本 |
| 真库 E2E 入 CI / E 规则端点 scope / 假阴性夹具 / 变异复验 / P2D 报告矛盾 / vitest 超时 | 已闭环 | `.github/workflows/e2e.yml`、`ci.yml`、`6054973`、`9c80f8c`、E2E 33/33 |

### P2 治理债

| 项 | 处置 | 证据 |
|---|---|---|
| 草稿并发 500 / RBAC 正则漏报 / variablesOf tenantId / JwtCodec aud / webhook 注释 | 已闭环 | `bd4e93d` + RBAC 假阴性夹具 |
| 冲突弹层重复（F-13 [P3]） | 已登记为非阻断技术债 | 形态一致、交互已过焦点/无障碍验收；E32 重复命中全在测试夹具 |
| bpmnHash→flowHashes 漂移 | 已闭环 | `ADR-0022` 勘误 + OpenAPI SignedBundle 11 字段 + 契约测试 2 例 |
| 七份 ADR 缺关联决策 / ADR-0007 待补 / 编号冲突 / 回退口 | 已闭环 | `3e1f774`：`ADR-0007` 补记、12 份 ADR 补关联决策/勘误、0004 双预留作废、回退口作废、P1-SPEC/pom 同步 |
| C5 O1–O4 观察仅存 HANDOFF | 已闭环 | `P4-SPEC-INTEGRATION.md` §16.6 正式 advisory 表；**O4 空 revisionId 500 已修为 400** 并补回归测试 |
| outputs/ 4G 未忽略 / 证据未入库 | 已闭环 | `.gitignore` 排除二进制、放行 61 份文本证据，`ed9844e` 入库 |
| 恢复演练证据早于 C5/C6 schema | 已闭环 | `outputs/restore-drill-20261228/DR-DRILL-REPORT.md`（16 表 + C5 列/约束 + C3 列 + 加密行 + 种子用户） |
| G08 图标库假红 / ROUTER.md 缺失 / docs/architecture.md 过期指针 | 已闭环 | `9ed17ca` + `3e1f774` |
| F-07 Trusted Types 二期 | **已真实 Chrome 实测裁决：不启用** | `TT-CHROME-EVIDENCE-20261228.md`：`require-trusted-types-for 'script'` 下 Ajv `new Function` 编译 schema 直接阻断首屏；维持 CSP 一期，不写「已闭合」 |
| TLS/HSTS | 一期已就绪，TLS 终止属部署侧 | 条件 HSTS + nosniff + Referrer-Policy 实测；nginx 监听 80，生产 TLS 由前置 LB/反代承担并透传 `X-Forwarded-Proto` |

## 三、验证基线（2026-12-28 实测）

- 后端 **308/308**（含 `ReleaseListApiTest.emptyRevisionIdReturns400Not500`）
- 前端 **2744/2744 / 0 pending**、tsc 0、`npm run build` EXIT=0、三层首屏预算 `--strict` EXIT=0
- 工程门禁 **P0 0/38 + E 38/38 + G 21/21**、RBAC 单点检查 OK
- 真库 E2E **33/33**（隔离栈当前脚本复跑 EXIT=0）
- 当前 schema `pg_dump` → `pg_restore` 恢复演练 PASS
- 真实 Chrome TT 二期验证完成并留证（结论：不启用）

## 四、生产放行条件（仅剩用户本机 2 项）

1. **注册备份调度**（管理员 CMD）：
   ```
   schtasks /Create /TN "Dimlu Scheduled Backup" /SC MINUTE /MO 5 /TR '"D:\Projects\dimlu-ai\dimlu-core\scripts\backup\backup-task.cmd"' /F
   ```
   复验：`python dimlu-core/scripts/backup/check-backup-freshness.py --json` 返回 `"ok": true`。
2. **主密钥离线封存**（插 U 盘后）：
   ```
   python dimlu-core/scripts/backup/escrow-master-key.py --out E:/dimlu-offline-keys
   python dimlu-core/scripts/backup/escrow-master-key.py --out E:/dimlu-offline-keys --check
   ```
   校验通过后手工删 `outputs/backup-log/master-key-backup.env`。

两项完成后生产放行可由 NO-GO 转 GO；TLS 终止由前置 LB/反代配置并透传 `X-Forwarded-Proto`。
