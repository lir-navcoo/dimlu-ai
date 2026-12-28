# Dimlu 当前 schema 真库备份/恢复演练（2026-12-28）

- 目的：闭合全局评审 P2「恢复演练证据早于 C5/C6 schema 变更」——用当前 `dimlu-core/db/schema.sql` 证明 `pg_dump -Fc` → `dropdb` → `pg_restore` 可无损恢复 C2/C3/C5/C6 列与约束。
- 环境：一次性隔离容器 `postgres:16.16` + 一次性网络，演练结束由 trap 清理，零接触共享栈。
- 过程：
  1. `psql -v ON_ERROR_STOP=1 < dimlu-core/db/schema.sql` 建当前全量 schema（16 表）；
  2. `scripts/e2e/seed-e2e-users.sql` 灌入 JWT 种子用户；
  3. 写入 `app` 与 `data_connections`（`credential_cipher='v1:k1:AAAA'`，验证 C5 互斥约束可在加密轨落行）；
  4. `pg_dump -Fc` → `pg_restore --list` 校验包结构 → `dropdb --force` → `createdb` → `pg_restore --no-owner --exit-on-error`；
  5. `psql` 回读校验。

## 恢复后实测断言

| 检查 | 实测值 | 结论 |
|---|---|---|
| public 表总数 | 16 | PASS |
| `data_connections.credential_cipher` 列 | 1 | PASS（C5） |
| `ck_conn_cred_exclusive` 约束 | 1 | PASS（C5） |
| `flow_deployments.bpmn_hash` 列 | 1 | PASS（C3） |
| 加密连接行 `credential_cipher='v1:k1:AAAA'` | 1 | PASS（密文落盘可逆恢复） |
| `users` 种子行 | 1 | PASS（JWT 登录主体可恢复） |

- 产物：`drill.dump`（本地二进制，`.gitignore` 排除）、`schema-apply.log`、`seed.log`、`seed-extra.log`、`restore-list.log`、`restore.log`、`verify.log`。
- 边界：本演练覆盖 PG 快照恢复；RustFS 卷快照（bundle 对象）恢复链与本脚本产物兼容（见 `docs/deployment.md` §12.1），本轮未重复演练对象存储恢复。调度 RPO≤5min 仍取决于用户侧 `schtasks` 注册（P0-2）。
