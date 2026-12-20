-- 真库 E2E 固定种子用户（CI 一次性隔离栈；明文密码仅存在于 e2e.yml / 本地 run-e2e.sh，不入 DB/日志）。
-- 明文：E2eTestAdmin!2026 ；bcrypt cost 12 由 spring-security-crypto 生成。
-- jwt 模式：auth.mode=jwt，禁止设置 DIMLU_P1_TENANT_ID/USER_ID；用户由本脚本入库。
-- 幂等：ON CONFLICT DO NOTHING，重复执行不覆盖。
INSERT INTO users (id, tenant_id, username, password_hash, status, role)
VALUES (
  'e2e00000-0000-0000-0000-000000000001',
  'e2e00000-0000-0000-0000-0000000000ee',
  'e2e-admin',
  '$2a$12$Fkoq/0DVPgINdCwkQJiUxOkPHGhZJOihdqGnRyIV6g/.2EQ9KLomG',
  'active',
  'admin'
)
ON CONFLICT DO NOTHING;
