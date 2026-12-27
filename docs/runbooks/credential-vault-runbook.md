# Runbook：凭据主密钥治理（C5，P4-SPEC-INTEGRATION §15.1/§15.6）

> 适用批次：C5 外部集成（CredentialVault / credential_cipher 列 / notifyWebhook 凭据双轨）。
> 工具（Java 单文件源码直跑，PG 驱动复用 dimlu-core.jar classpath，零新依赖）：
> - `dimlu-core/scripts/credentials/MigrateCredentialsEnvToVault.java`（env → 加密列，可选幂等迁移）
> - `dimlu-core/scripts/credentials/RotateCredentialsMasterKey.java`（双钥窗口重加密，幂等）
> 纪律：主密钥与明文凭据不入 DB 备份、不入日志、不入异常消息（E16/E07）；本文件不含任何密钥值。
> 两工具输出 keyFp（SHA-256 前 8 hex）与应用启动日志 `credential_vault_ready ... current_fp=` 对账。

## 0. 部署前置步骤（首次启用加密列凭据时执行一次）

1. **生成主密钥**（任一密钥源机器，离线操作）：

   ```bash
   openssl rand -base64 32
   ```

2. **离线备份主密钥**（不可逆风险：丢失 = 全部 credential_cipher 凭据不可恢复，唯一补救 =
   管理员在各连接上手工重录 credential；连接元数据 name/kind/endpoint 不受影响）：
   - 打印/抄录到运维密钥库或离线介质（纸质保险柜 / 离线密码管理器），**不要**存入：
     - 数据库备份域（密钥与密文不共备份域——共域 = 备份泄露即凭据泄露）；
     - 代码仓库 / CI 变量明文 / 日志 / IM 会话。
   - 建议至少两份独立介质，登记持有人员与变更日期。
   - **离线封存工具**（D-05 整改，2026-12-27）：插入离线介质后执行
     `python dimlu-core/scripts/backup/escrow-master-key.py --out <离线目录>`（加 `--all-secrets` 可一并封存签名/JWT/RustFS 密钥）；
     工具拒绝输出到仓库或 `outputs/backup*` 密文备份域、收紧 ACL、只打印指纹不打印明文；
     再用 `--check` 校验一致性后，手工移除历史同域副本 `outputs/backup-log/master-key-backup.env`。
3. **配置注入**：部署环境注入 `DIMLU_C2_CREDENTIALS_MASTER_KEY`（32 字节 base64 44 字符或
   hex 64 字符）。缺失/非法 = 应用启动失败并指名字段（E18 fail-fast，不是静默降级）。
4. **验证**：应用启动日志出现 `credential_vault_ready a256gcm key_source=env dual_key_window=false`。

## 1. env 引用迁移到加密列（可选，手工触发）

存量 env 引用连接**零触碰继续工作**（永续双轨，§15.3）；仅当 env 引用面成为运维负担时迁移。

```bash
# dry-run：只列出将迁移的连接（不打印凭据）
java -cp dimlu-core/target/dimlu-core.jar dimlu-core/scripts/credentials/MigrateCredentialsEnvToVault.java --dry-run

# 执行：读 env 值 -> 加密落列 -> 置空 credential_env；失败即停指名连接 id
java -cp dimlu-core/target/dimlu-core.jar dimlu-core/scripts/credentials/MigrateCredentialsEnvToVault.java
```

前置：脚本执行环境注入 `DIMLU_PG_URL` 与主密钥；行内 env 引用指向的变量必须在脚本环境可用。
迁移后该连接 `credentialSource` = `encrypted`；回滚（仅本地/测试）= 置回 `credential_env`
并清空 `credential_cipher`（注意 `ck_conn_cred_exclusive` 互斥 CHECK 恒保持恰一非空）。

## 2. 主密钥轮换（双钥窗口，§15.6）

1. **生成新钥**（同 §0.1），离线备份后设为 `DIMLU_C2_CREDENTIALS_MASTER_KEY`；
   旧钥移到 `DIMLU_C2_CREDENTIALS_MASTER_KEY_PREVIOUS`；**重启应用**（窗口开启：
   启动日志 `dual_key_window=true`）。
2. **重加密**（幂等，可重复执行）：

```bash
java -cp dimlu-core/target/dimlu-core.jar dimlu-core/scripts/credentials/RotateCredentialsMasterKey.java --dry-run
java -cp dimlu-core/target/dimlu-core.jar dimlu-core/scripts/credentials/RotateCredentialsMasterKey.java
```

   已在新钥的行跳过；双钥均解密失败的行立即停止并指名连接 id（该连接需管理员手工重录）。
3. **关窗**：确认脚本报告全部行已在新钥后，移除 `..._PREVIOUS` 并重启。窗口关闭后未迁移行
   在执行时 fail-fast 指名 `credential_decrypt`（不静默）。
4. **旧钥处置**：关窗确认后旧钥按 §0.2 纪律从介质销毁/归档。
5. 轮换**不走 API**（平台运维操作；API 轮换 = 主密钥权限面暴露，否决）。

## 3. 故障处置

| 症状 | 处置 |
|---|---|
| 启动失败指名 `DIMLU_C2_CREDENTIALS_MASTER_KEY` 缺失/非法 | 按期望格式（base64 44 / hex 64）重新注入；不要降级绕过 |
| #42/执行器/notifyWebhook 返回 `credential_decrypt` | 密文损坏或 AAD/密钥不匹配；确认当前钥与轮换窗口状态，必要时管理员手工重录该连接 credential |
| 轮换脚本双钥均解密失败 | 该行凭据不可恢复——管理员在该连接 PATCH 新 `credential` 重录 |
| 主密钥介质丢失且无备份 | 全部加密凭据不可恢复（AC-INT-16 已登记不可逆）；逐连接手工重录，连接元数据不受影响 |
