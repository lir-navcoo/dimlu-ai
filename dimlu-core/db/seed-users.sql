-- Dimlu P2 JWT 初始用户种子模板（P2-SPEC-JWT §3.6；无注册端点，开户 = 部署方一次性执行本脚本）。
-- 幂等：ON CONFLICT DO NOTHING，可重复执行；重复执行不会覆盖既有行（含密码重置——重置请走运维流程）。
-- 占位符（部署方替换后再执行；明文密码不入 git、不入日志，提交的只有 hash）：
--   <USER_ID>    = 存量 DIMLU_P1_USER_ID 的 UUID 值（§3.5 坑 4：必须显式对齐，
--                  否则存量 draft.user_id / deployment_pointer.activated_by 归属悬空）
--   <TENANT_ID>  = 存量 DIMLU_P1_TENANT_ID 的 UUID 值
--   <USERNAME>   = 登录用户名（^[a-z0-9][a-z0-9_.-]{0,31}$，全局唯一不含租户）
--   <BCRYPT_HASH> = bcrypt cost 12 哈希。生成命令（二选一，实现可选等价工具）：
--     htpasswd -bnBC 12 "" <明文密码> | tr -d ':\n'   （htpasswd 输出前缀去冒号）
--     python -c "import bcrypt;print(bcrypt.hashpw(<明文>.encode(),bcrypt.gensalt(12)).decode())"
-- 校验格式：$2[aby]$12$ 开头 60 字符。
INSERT INTO users (id, tenant_id, username, password_hash, status)
VALUES ('<USER_ID>', '<TENANT_ID>', '<USERNAME>', '<BCRYPT_HASH>', 'active')
ON CONFLICT DO NOTHING;
