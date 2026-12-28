# #105 后端提交候选盘点（2026-12-12）

依据 `.workbuddy/HANDOFF.md`，对 `dimlu-core/` 与 `scripts/production-sim/` 做只读盘点。
**本轮不暂存、不提交、不改动任何工作树文件。**

## 结论

| 项 | 结果 |
|---|---|
| 候选文件（可提交） | **104 个**：dimlu-core 非 target 103 + production-sim 1 |
| 明确排除 | `dimlu-core/target/` 162 个文件（53M 构建产物） |
| 敏感扫描 | 无 `.env`、`.log`、`.key`、`.pem`、真实密钥、本机绝对路径、备份/快照/隔离制品混入 |
| 离线验证 | `mvn -o -B -ntp -f dimlu-core/pom.xml test` → **25/25 通过，exit 0** |

## 候选明细

### dimlu-core/（103 个）
- 构建与文档：`README.md`、`pom.xml`、`db/schema.sql`、`db/drop.sql`
- 基础设施定义：`docker-compose.yml`（含本地开发固定凭据，见「待拍板」）
- 运维脚本：`scripts/bluegreen/` 4 个、`scripts/restore/` 6 个
- 主源码：`src/main/java/` 65 个 Java 文件（app/capability/common/draft/infra/pointer/release/revision/storage 八个模块，分层一致：api→application→domain→infra→port）
- 资源配置：`src/main/resources/` 6 个 Mapper XML、`application.yml`、`schema/application.v0.1.json`
- 测试：`src/test/java/` 8 个、`src/test/resources/` 4 个

### scripts/production-sim/（1 个）
- `verify-cross-tenant-http.sh`（#97 同库双租户隔离验证脚本）

## 排除项与原因

| 路径 | 文件数 | 原因 |
|---|---|---|
| `dimlu-core/target/` | 162 | Maven 构建产物，53M；全局 `.gitignore` 与 `dimlu-core/` 下均无 `target/` 规则，直接 `git add dimlu-core/` 会误纳入 |

## 敏感信息核对

- `application.yml`：全部为 `${ENV}` 占位，无明文生产密钥。
- `application-test.yml` 与测试源码：固定测试值 `test-signing-secret-*`、`test-secret`、`dimlu`，属测试夹具，非生产凭据。
- `docker-compose.yml`：`dimlu/dimlu`（PG）、`dimluaccess/dimusecret0123456789`（RustFS）为**本地开发固定凭据**——提交后会在 git 历史留存，是否纳入见「待拍板」。
- 文件名命中的 `ac25_local.py`（本机边界的 AC-25 演练脚本）与 `CapabilitySnapshot.java`（能力快照领域对象）为合法源码，非本机状态残留。

## 待拍板（不阻塞清单交付）

1. **`docker-compose.yml` 是否纳入**：含本地开发固定凭据。选项 A 纳入（保持后端可一键起环境，凭据仅本地开发用）；选项 B 改为 env 引用再纳入。**我按 A 准备，你选 B 我就改。**
2. **是否补 `.gitignore`**：建议加 `dimlu-core/target/`，否则后续任何 `git add dimlu-core/` 都会重演误纳入。**本轮未改，等你拍板。**

## 收尾决策（用户拍板，已执行）

1. `docker-compose.yml` 凭据 → **改 env 引用**：PG/RustFS 固定凭据已改为 `${VAR:?...}` 强制引用；新增 `dimlu-core/.env.example` 模板（CHANGE_ME 占位，变量名与 `application.yml` 对齐）。本地启动需先 `cp .env.example .env` 并填值。
2. `.gitignore` → **补上**：新增 `dimlu-core/target/`、` .env`、`dimlu-core/.env`。复验：`git status` 中 target 纳入数由 162 → **0**；`.env` 已被忽略、`.env.example` 可提交。
3. 本轮仍未暂存、未提交；改动文件为 `.gitignore`、`dimlu-core/docker-compose.yml`、新增 `dimlu-core/.env.example`。

## 下一步

- #106 已完成（见 `outputs/handoff-106-redis-contract-check-20261212.md`）：Redis 缓存未实现、P95 不可签。
- #107 用户拍板「本期实现+验收」：#107a 实现（后端进行中）→ #107b 独立验收（QA，带 HIT 证明 + ≥200 样本）。未实测前不得声称 Redis HIT P95 达标。
