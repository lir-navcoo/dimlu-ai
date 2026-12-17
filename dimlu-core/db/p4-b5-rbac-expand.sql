-- Dimlu P4-B5 RBAC Expand 迁移脚本（P4-SPEC-RBAC §3.3 + §8.5，2026-12-16 锁定版；手工 DDL + 惯例，无迁移工具）
-- 执行序（§12.1）：备份 → users.role DDL → app_membership 建表 → app_membership_audit 建表
--                → 本文件草稿合并迁移 + uq_draft_app 换绑 → 校验 → 重启
-- 本脚本幂等（全部 IF EXISTS / WHERE 守卫）；可重复执行。

-- ============ 1. users.role（租户级角色，加列；存量行全经 DEFAULT 'admin' 承接） ============
ALTER TABLE users ADD COLUMN IF NOT EXISTS role text NOT NULL DEFAULT 'admin';
ALTER TABLE users DROP CONSTRAINT IF EXISTS ck_users_role;
ALTER TABLE users ADD CONSTRAINT ck_users_role CHECK (role IN ('admin','editor','viewer'));
-- 校验 1a：SELECT DISTINCT role FROM users; 期望 {'admin'}；既有 users 行数不变。

-- ============ 2. app_membership（应用级 membership，新表零存量） ============
CREATE TABLE IF NOT EXISTS app_membership (
    id           uuid        NOT NULL PRIMARY KEY,
    tenant_id    uuid        NOT NULL,
    app_id       uuid        NOT NULL,
    user_id      uuid        NOT NULL,
    role         text        NOT NULL,
    created_at   timestamptz NOT NULL DEFAULT now(),
    updated_at   timestamptz NOT NULL DEFAULT now(),
    deleted_at   timestamptz NULL,
    CONSTRAINT ck_membership_role CHECK (role IN ('admin','editor','viewer')),
    CONSTRAINT uq_membership_user_app UNIQUE (tenant_id, app_id, user_id),
    CONSTRAINT uq_membership_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT fk_membership_app FOREIGN KEY (tenant_id, app_id) REFERENCES app (tenant_id, id),
    CONSTRAINT fk_membership_user FOREIGN KEY (user_id) REFERENCES users (id)
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_membership_user_app_active
    ON app_membership (tenant_id, app_id, user_id) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_membership_user ON app_membership (tenant_id, user_id);

-- ============ 3. app_membership_audit（membership 变更审计，C7 纪律同款，新表零存量） ============
CREATE TABLE IF NOT EXISTS app_membership_audit (
    id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id      uuid        NOT NULL,
    operator_id    uuid        NOT NULL,
    target_user_id uuid        NOT NULL,
    app_id         uuid        NOT NULL,
    action         varchar(16) NOT NULL,
    old_role       text        NULL,
    new_role       text        NULL,
    request_id     varchar(64) NOT NULL,
    status_code    int         NOT NULL,
    created_at     timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_mem_audit_tenant_time ON app_membership_audit (tenant_id, created_at);
CREATE INDEX IF NOT EXISTS idx_mem_audit_target ON app_membership_audit (tenant_id, target_user_id, created_at);

-- ============ 4. 草稿合并迁移（破坏性，用户知情项 §17-4；survivor 规则 = 每 app updated_at 最新） ============
-- 语义（§8.5，裁定确认）：每 (tenant, app) 保留 updated_at 最新的活跃草稿为共享稿；
-- 其余活跃草稿 deleted_at = now() 软删（内容可恢复：行保留，重加 = 清 deleted_at）；
-- survivor 的 version / document_hash / document 逐字节不变（AC-RBAC-21）。
-- 并发安全：CTE 内按 (tenant_id, app_id, updated_at DESC, created_at DESC, id) 稳定排序，
-- 同 updated_at 并列时以 created_at/id 决出唯一 survivor（同 app 活跃稿约束目标 ≤1）。
WITH ranked AS (
    SELECT id,
           row_number() OVER (
               PARTITION BY tenant_id, app_id
               ORDER BY updated_at DESC, created_at DESC, id DESC) AS rn
    FROM draft
    WHERE deleted_at IS NULL
)
UPDATE draft SET deleted_at = now()
WHERE deleted_at IS NULL
  AND id IN (SELECT id FROM ranked WHERE rn > 1);

-- 索引换绑（§3.5）：uq_draft_owner -> uq_draft_app（一 app 一活跃共享草稿）
DROP INDEX IF EXISTS uq_draft_owner;
CREATE UNIQUE INDEX IF NOT EXISTS uq_draft_app
    ON draft (tenant_id, app_id) WHERE deleted_at IS NULL;

-- ============ 5. 校验（§8.5 迁移校验，任一不过 = 迁移失败，停止重启） ============
-- 校验 5a：每 (tenant, app) 活跃草稿数 <= 1（无 >1 行返回）：
--   SELECT tenant_id, app_id, count(*) FROM draft WHERE deleted_at IS NULL
--   GROUP BY tenant_id, app_id HAVING count(*) > 1;
-- 校验 5b：survivor 的 version/document_hash 逐字节不变（与备份比对）：
--   SELECT d.id, d.version, d.document_hash FROM draft d
--   JOIN <备份表> b ON b.id = d.id WHERE d.deleted_at IS NULL;
-- 校验 5c：users 行数不变；SELECT DISTINCT role FROM users ⊆ {admin}（存量承接）。
-- 校验 5d：\dt 多出 app_membership / app_membership_audit，且两表 count(*) = 0。

-- ============ 回滚（仅本地/测试，§3.3/§8.5 登记） ============
-- 回滚草稿合并（恢复被软删的个人稿）：UPDATE draft SET deleted_at = NULL WHERE deleted_at IS NOT NULL;
-- 回滚索引换绑：DROP INDEX IF EXISTS uq_draft_app;
--   CREATE UNIQUE INDEX uq_draft_owner ON draft (tenant_id, app_id, user_id) WHERE deleted_at IS NULL;
--   （注意：恢复后同 app 多份活跃稿将违反 uq_draft_owner，须先按 updated_at 保留一份）
-- 回滚 users.role：ALTER TABLE users DROP CONSTRAINT IF EXISTS ck_users_role;
--   ALTER TABLE users DROP COLUMN IF EXISTS role;
-- 回滚新表：DROP TABLE app_membership_audit; DROP TABLE app_membership;
