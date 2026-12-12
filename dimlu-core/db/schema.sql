-- Dimlu P1 手动初始化脚本（幂等、固定建表顺序）
-- 依据 P1-SPEC.md §3；主理人拍板 P1 不引入迁移工具。
-- 重复执行安全：CREATE TABLE / INDEX 全部 IF NOT EXISTS。
-- 建表顺序（外键依赖）：app -> draft -> revision -> release -> deployment_pointer -> idempotency_key
-- 日后转迁移工具时，本文件原样成为第一条 V1__init.sql。
-- 归属约定：每表第一列归属 tenant_id；所有复合唯一索引以 tenant_id 打头（E09/E17）。

CREATE EXTENSION IF NOT EXISTS pgcrypto;  -- gen_random_uuid()

-- 1) app 应用元数据
CREATE TABLE IF NOT EXISTS app (
    id            uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id     uuid        NOT NULL,
    app_key       text        NOT NULL,
    title         text        NOT NULL,
    status        text        NOT NULL DEFAULT 'active',
    revision_seq  bigint      NOT NULL DEFAULT 0,
    release_seq   bigint      NOT NULL DEFAULT 0,
    -- P2 目录改名乐观锁（P2-SPEC §2.3）：CAS 递增，PATCH 不匹配 409。
    version       bigint      NOT NULL DEFAULT 1,
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now(),
    deleted_at    timestamptz NULL,
    CONSTRAINT ck_app_status  CHECK (status IN ('active', 'archived')),
    CONSTRAINT ck_app_key     CHECK (app_key ~ '^[a-zA-Z][a-zA-Z0-9_.-]*$'),
    CONSTRAINT ck_app_version CHECK (version > 0)
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_app_tenant_key     ON app (tenant_id, app_key) WHERE deleted_at IS NULL;
CREATE UNIQUE INDEX IF NOT EXISTS uq_app_tenant_id      ON app (tenant_id, id);
CREATE INDEX        IF NOT EXISTS idx_app_tenant        ON app (tenant_id, created_at DESC);

-- P2 目录迁移 Expand 登记（P2-SPEC §2.3，2026-12-12；沿用 §8.3 手工 DDL + 惯例，无迁移工具）：
--   备份 → 下列 ALTER → 校验：
--     ALTER TABLE app ADD COLUMN IF NOT EXISTS version bigint NOT NULL DEFAULT 1;
--     ALTER TABLE app ADD CONSTRAINT ck_app_version CHECK (version > 0);  -- 重跑需先判重
--   校验：现有行数不变；SELECT count(*) FROM app WHERE version <> 1 为 0。
--   回滚（仅本地/测试）：ALTER TABLE app DROP COLUMN IF EXISTS version;
--   同步：本文件 app 表定义已含 version 列与 ck_app_version CHECK（建表语句与存量库一致）。

-- 2) draft 工作副本（一人一 app 一份；不是状态机状态）
CREATE TABLE IF NOT EXISTS draft (
    id             uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id      uuid        NOT NULL,
    app_id         uuid        NOT NULL,
    user_id        uuid        NOT NULL,
    version        bigint      NOT NULL DEFAULT 1,
    document       jsonb       NOT NULL,
    document_hash  char(64)    NOT NULL,
    schema_version text        NOT NULL,
    created_at     timestamptz NOT NULL DEFAULT now(),
    updated_at     timestamptz NOT NULL DEFAULT now(),
    deleted_at     timestamptz NULL,
    CONSTRAINT ck_draft_version CHECK (version > 0),
    CONSTRAINT fk_draft_app FOREIGN KEY (tenant_id, app_id) REFERENCES app (tenant_id, id)
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_draft_owner      ON draft (tenant_id, app_id, user_id) WHERE deleted_at IS NULL;
CREATE UNIQUE INDEX IF NOT EXISTS uq_draft_tenant_id  ON draft (tenant_id, id);
CREATE INDEX        IF NOT EXISTS idx_draft_app       ON draft (tenant_id, app_id);

-- 3) revision 不可变快照（一旦写入禁止 UPDATE）
CREATE TABLE IF NOT EXISTS revision (
    id               uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id        uuid        NOT NULL,
    app_id           uuid        NOT NULL,
    revision_no      bigint      NOT NULL,
    draft_id         uuid        NOT NULL,
    draft_version    bigint      NOT NULL,
    document         jsonb       NOT NULL,
    schema_hash      char(64)    NOT NULL,
    compiler_version text        NOT NULL,
    gate_result      text        NOT NULL,
    diagnostics      jsonb       NOT NULL DEFAULT '[]'::jsonb,
    created_at       timestamptz NOT NULL DEFAULT now(),
    updated_at       timestamptz NOT NULL DEFAULT now(),
    deleted_at       timestamptz NULL,
    CONSTRAINT uq_revision_no     UNIQUE (tenant_id, app_id, revision_no),
    CONSTRAINT uq_revision_draft  UNIQUE (tenant_id, app_id, draft_id, draft_version),
    CONSTRAINT uq_revision_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT fk_revision_app FOREIGN KEY (tenant_id, app_id) REFERENCES app (tenant_id, id),
    CONSTRAINT fk_revision_draft FOREIGN KEY (tenant_id, draft_id) REFERENCES draft (tenant_id, id)
);
CREATE INDEX IF NOT EXISTS idx_revision_app ON revision (tenant_id, app_id, revision_no DESC);

-- 4) release 不可变发布产物（无 status 字段：激活是 Pointer 的职责）
CREATE TABLE IF NOT EXISTS release (
    id                 uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id          uuid        NOT NULL,
    app_id             uuid        NOT NULL,
    release_no         bigint      NOT NULL,
    revision_id        uuid        NOT NULL,
    bundle_key         char(64)    NOT NULL,
    bundle_size        bigint      NOT NULL,
    ir_format          text        NOT NULL,
    compiler_version   text        NOT NULL,
    schema_hash        char(64)    NOT NULL,
    diagnostics_digest char(64)    NOT NULL,
    capabilities       jsonb       NOT NULL DEFAULT '[]'::jsonb,
    signature          text        NOT NULL,
    -- P0-A（§3.6 / §6.4.4）：kid 是信封元数据，不参与 bundle_key 计算。
    -- DEFAULT 仅用于存量库 Expand 期兼容旧写入；新代码始终显式写 active kid。
    key_id             text        NOT NULL DEFAULT 'legacy-v1',
    idempotency_key    text        NULL,
    created_at         timestamptz NOT NULL DEFAULT now(),
    updated_at         timestamptz NOT NULL DEFAULT now(),
    deleted_at         timestamptz NULL,
    CONSTRAINT uq_release_no UNIQUE (tenant_id, app_id, release_no),
    CONSTRAINT uq_release_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT fk_release_app FOREIGN KEY (tenant_id, app_id) REFERENCES app (tenant_id, id),
    CONSTRAINT fk_release_revision FOREIGN KEY (tenant_id, revision_id) REFERENCES revision (tenant_id, id)
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_release_idem ON release (tenant_id, idempotency_key) WHERE idempotency_key IS NOT NULL;
CREATE INDEX        IF NOT EXISTS idx_release_app ON release (tenant_id, app_id, release_no DESC);
-- 启动覆盖检查与泄露影响面查询（P0-A / §3.6）；tenant_id 打头符合归属约定（E09/E17）。
CREATE INDEX        IF NOT EXISTS idx_release_key ON release (tenant_id, key_id);

-- P0-A 存量库变更登记（§8.3，Expand → Migrate，本轮不做 Contract）：
--   备份 → ALTER TABLE release ADD COLUMN key_id text
--        → UPDATE release SET key_id='legacy-v1' WHERE key_id IS NULL
--        → ALTER TABLE release ALTER COLUMN key_id SET NOT NULL（可加 DEFAULT 'legacy-v1' 兼容旧写入）
--        → CREATE INDEX idx_release_key ON release (tenant_id, key_id)
--        → 校验行数未变且 distinct key_id 均可由 active/accepted 验签。
--   Contract（移除 legacy-v1）须先确认该类 release 引用为 0 或完成审批的密钥迁移，本轮不执行。

-- 5) deployment_pointer 部署指针（唯一可变状态）
CREATE TABLE IF NOT EXISTS deployment_pointer (
    id           uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id    uuid        NOT NULL,
    app_id       uuid        NOT NULL,
    release_id   uuid        NOT NULL,
    version      bigint      NOT NULL DEFAULT 1,
    activated_at timestamptz NOT NULL DEFAULT now(),
    activated_by uuid        NOT NULL,
    created_at   timestamptz NOT NULL DEFAULT now(),
    updated_at   timestamptz NOT NULL DEFAULT now(),
    deleted_at   timestamptz NULL,
    CONSTRAINT ck_pointer_version CHECK (version > 0),
    CONSTRAINT uq_pointer_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT fk_pointer_app FOREIGN KEY (tenant_id, app_id) REFERENCES app (tenant_id, id),
    CONSTRAINT fk_pointer_release FOREIGN KEY (tenant_id, release_id) REFERENCES release (tenant_id, id)
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_pointer_app ON deployment_pointer (tenant_id, app_id) WHERE deleted_at IS NULL;
CREATE INDEX        IF NOT EXISTS idx_pointer_app ON deployment_pointer (tenant_id, app_id);

-- 6) idempotency_key 幂等支撑表
CREATE TABLE IF NOT EXISTS idempotency_key (
    id           uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id    uuid        NOT NULL,
    scope        text        NOT NULL,
    key          text        NOT NULL,
    request_hash char(64)    NOT NULL,
    response_ref uuid        NULL,
    status       text        NOT NULL DEFAULT 'in_progress',
    created_at   timestamptz NOT NULL DEFAULT now(),
    updated_at   timestamptz NOT NULL DEFAULT now(),
    expires_at   timestamptz NOT NULL DEFAULT (now() + interval '24 hours'),
    CONSTRAINT uq_idem       UNIQUE (tenant_id, scope, key),
    CONSTRAINT ck_idem_status CHECK (status IN ('in_progress', 'completed', 'failed'))
);
CREATE INDEX IF NOT EXISTS idx_idem_expiry ON idempotency_key (expires_at);

-- 7) users 用户实体（P2-SPEC-JWT §3.1，Expand 2026-12-13）
-- 存量库变更登记（P2-SPEC-JWT §3.4，沿用 P1 §8.3 手工 DDL + 惯例，无迁移工具）：
--   备份 → 下列 CREATE TABLE/INDEX（幂等）→ 校验：
--     既有 6 表行数不变；\dt 多出 users/refresh_tokens。
--   回滚（仅本地/测试）：DROP TABLE refresh_tokens; DROP TABLE users;
--   users/refresh_tokens 不进 TenantLineConfig.TENANT_TABLES（§3.5 坑 1：
--   登录发生在租户上下文建立前，加入即登录路径全挂；AC-JWT-20）。
--    不进 TenantLineConfig.TENANT_TABLES（§3.5 坑 1：登录发生在租户上下文建立前）；
--    username 全局唯一不含 tenant_id（§3.3）；password_hash = bcrypt cost 12（永不记日志）。
CREATE TABLE IF NOT EXISTS users (
    id              uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id       uuid        NOT NULL,
    username        text        NOT NULL,
    password_hash   text        NOT NULL,
    status          text        NOT NULL DEFAULT 'active',
    failed_attempts int         NOT NULL DEFAULT 0,
    locked_until    timestamptz NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    deleted_at      timestamptz NULL,
    CONSTRAINT ck_users_username CHECK (username ~ '^[a-z0-9][a-z0-9_.-]{0,31}$'),
    CONSTRAINT ck_users_status   CHECK (status IN ('active', 'disabled'))
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_users_username ON users (username) WHERE deleted_at IS NULL;
CREATE INDEX        IF NOT EXISTS idx_users_tenant  ON users (tenant_id);

-- 8) refresh_tokens 刷新凭证支撑表（P2-SPEC-JWT §3.2，Expand 2026-12-13）
--    token_hash = sha256(原文)，原文永不落库（§3.5 坑 3）；过期行由
--    dimlu-core/scripts/gc-refresh-tokens.sh 清理（沿 gc-orphan-bundles.sh 模式）。
CREATE TABLE IF NOT EXISTS refresh_tokens (
    id          uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id     uuid        NOT NULL,
    token_hash  char(64)    NOT NULL,
    expires_at  timestamptz NOT NULL,
    rotated_at  timestamptz NULL,
    revoked_at  timestamptz NULL,
    created_at  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT fk_refresh_user FOREIGN KEY (user_id) REFERENCES users (id)
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_refresh_token_hash ON refresh_tokens (token_hash);
CREATE INDEX        IF NOT EXISTS idx_refresh_user      ON refresh_tokens (user_id, expires_at);
CREATE INDEX        IF NOT EXISTS idx_refresh_expiry    ON refresh_tokens (expires_at);
