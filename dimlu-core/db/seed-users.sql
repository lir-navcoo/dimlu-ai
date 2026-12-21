-- Dimlu P2 JWT 初始用户种子模板（P2-SPEC-JWT §3.6；无注册端点，开户 = 部署方一次性执行本脚本）。
-- P4-B5 RBAC（P4-SPEC-RBAC §3.3/§12.1）：加 role 列（租户级角色，下限保证）；
--   ON CONFLICT DO NOTHING 语义不变——重复执行不覆盖既有行（含 role 不回改，存量 role 变更走部署面 SQL）。
-- 占位符（部署方替换后再执行；明文密码不入 git、不入日志，提交的只有 hash）：
--   <USER_ID>    = 首管账号 UUID（P5 env 退役后不再取 env 注入值；仍须显式固定，
--                  否则存量 draft.user_id（P4-B5 起语义 = created_by）/ deployment_pointer.activated_by 归属悬空）
--   <TENANT_ID>  = 首管账号所属租户 UUID（需与存量业务数据的 tenant_id 对齐以保归属连续）
--   <USERNAME>   = 登录用户名（^[a-z0-9][a-z0-9_.-]{0,31}$，全局唯一不含租户）
--   <ROLE>       = 租户级角色，∈ {admin, editor, viewer}（P4-SPEC-RBAC §3.1；首管账号恒 admin）
--   <BCRYPT_HASH> = bcrypt cost 12 哈希。生成命令（二选一，实现可选等价工具）：
--     htpasswd -bnBC 12 "" <明文密码> | tr -d ':\n'   （htpasswd 输出前缀去冒号）
--     python -c "import bcrypt;print(bcrypt.hashpw(<明文>.encode(),bcrypt.gensalt(12)).decode())"
-- 校验格式：$2[aby]$12$ 开头 60 字符。
-- membership 分配不走本脚本（终签版裁定）：全部经 #35-37 管理端点（§3.6），无 seed-app-memberships.sql。
INSERT INTO users (id, tenant_id, username, password_hash, status, role)
VALUES ('<USER_ID>', '<TENANT_ID>', '<USERNAME>', '<BCRYPT_HASH>', 'active', '<ROLE>')
ON CONFLICT DO NOTHING;
