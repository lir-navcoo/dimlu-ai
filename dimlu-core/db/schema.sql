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

-- 2) draft 工作副本（P4-B5 共编解耦：一 app 一共享草稿；user_id 语义 = created_by）
-- P4-B5 RBAC Expand 登记（P4-SPEC-RBAC §3.5/§8.1/§8.5，2026-12-16 锁定版；手工 DDL + 惯例，无迁移工具）：
--   执行序：备份 → 本登记 DDL → db/p4-b5-rbac-expand.sql（草稿合并迁移）→ 校验 → 重启（§12.1）。
--   索引换绑：DROP INDEX IF EXISTS uq_draft_owner;
--             CREATE UNIQUE INDEX IF NOT EXISTS uq_draft_app
--               ON draft (tenant_id, app_id) WHERE deleted_at IS NULL;
--   合并迁移（破坏性，用户知情项 §17-4）：每 (tenant, app) 保留 updated_at 最新的活跃草稿
--     为共享稿（survivor），其余活跃草稿 deleted_at = now() 软删（内容可恢复：行保留，
--     重加 = 清 deleted_at）；survivor 的 version/document_hash 逐字节不变（AC-RBAC-21）。
--   user_id 语义重注解：列名不改、零 DDL 列变更，语义改为 created_by（草稿创建者），
--     不再参与任何读写键控；DO 注释与本文件注释同步。
--   回滚（仅本地/测试）：DROP INDEX uq_draft_app; 恢复 = 清 deleted_at + 换回旧索引：
--     CREATE UNIQUE INDEX uq_draft_owner ON draft (tenant_id, app_id, user_id) WHERE deleted_at IS NULL;
--   校验：SELECT tenant_id, app_id, count(*) FROM draft WHERE deleted_at IS NULL
--         GROUP BY tenant_id, app_id 无 >1 行。
CREATE TABLE IF NOT EXISTS draft (
    id             uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id      uuid        NOT NULL,
    app_id         uuid        NOT NULL,
    -- P4-B5 重注解（P4-SPEC-RBAC §3.5）：created_by（草稿创建者），不参与读写键控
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
CREATE UNIQUE INDEX IF NOT EXISTS uq_draft_app        ON draft (tenant_id, app_id) WHERE deleted_at IS NULL;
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

-- 7) users 用户实体（P2-SPEC-JWT §3.1，Expand 2026-12-13；P4-B5 增 role 列）
-- 存量库变更登记（P2-SPEC-JWT §3.4，沿用 P1 §8.3 手工 DDL + 惯例，无迁移工具）：
--   备份 → 下列 CREATE TABLE/INDEX（幂等）→ 校验：
--     既有 6 表行数不变；\dt 多出 users/refresh_tokens。
--   回滚（仅本地/测试）：DROP TABLE refresh_tokens; DROP TABLE users;
--   users/refresh_tokens 不进 TenantLineConfig.TENANT_TABLES（§3.5 坑 1：
--   登录发生在租户上下文建立前，加入即登录路径全挂；AC-JWT-20）。
--    不进 TenantLineConfig.TENANT_TABLES（§3.5 坑 1：登录发生在租户上下文建立前）；
--    username 全局唯一不含 tenant_id（§3.3）；password_hash = bcrypt cost 12（永不记日志）。
-- P4-B5 RBAC Expand 登记（P4-SPEC-RBAC §3.1/§3.3，2026-12-16 锁定版）：
--   ALTER TABLE users ADD COLUMN IF NOT EXISTS role text NOT NULL DEFAULT 'admin';
--   ALTER TABLE users DROP CONSTRAINT IF EXISTS ck_users_role;
--   ALTER TABLE users ADD CONSTRAINT ck_users_role CHECK (role IN ('admin','editor','viewer'));
--   校验：SELECT DISTINCT role FROM users = {'admin'}（存量行全经 DEFAULT 承接）；既有行数不变。
--   DEFAULT 'admin' = 迁移工件定性（存量用户全 admin，权限零减损，§7.3）；新用户经 seed 模板显式给 role。
--   回滚（仅本地/测试）：DROP CONSTRAINT ck_users_role; ALTER TABLE users DROP COLUMN IF EXISTS role;
CREATE TABLE IF NOT EXISTS users (
    id              uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id       uuid        NOT NULL,
    username        text        NOT NULL,
    password_hash   text        NOT NULL,
    status          text        NOT NULL DEFAULT 'active',
    -- P4-SPEC-RBAC §3.1：租户级角色（下限保证，§3.4）；DEFAULT 仅承接存量行（迁移工件）
    role            text        NOT NULL DEFAULT 'admin',
    failed_attempts int         NOT NULL DEFAULT 0,
    locked_until    timestamptz NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    deleted_at      timestamptz NULL,
    CONSTRAINT ck_users_username CHECK (username ~ '^[a-z0-9][a-z0-9_.-]{0,31}$'),
    CONSTRAINT ck_users_status   CHECK (status IN ('active', 'disabled')),
    CONSTRAINT ck_users_role     CHECK (role IN ('admin', 'editor', 'viewer'))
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

-- 9) api_keys 开放 API 凭据表（P4-SPEC-OPENAPI.md §3.1，Expand 2026-12-14）
-- 存量库变更登记（P4-SPEC §3.1，沿用 P1 §8.3 手工 DDL + 惯例，无迁移工具）：
--   备份 → 下列 CREATE TABLE/INDEX（幂等）→ 校验：
--     既有表行数不变；\dt 多出 api_keys/api_write_audit；新表零行。
--   回滚（仅本地/测试）：DROP TABLE api_keys;（P4-SPEC §9：开放面回滚 = 业务数据零损失）
--   注意：api_keys 不进 TenantLineConfig.TENANT_TABLES（§3.1 已知坑：key 认证发生在
--   TenantContext 建立之前，查询不得依赖拦截器注入；管理面查询显式携带 tenant_id，E09）。
CREATE TABLE IF NOT EXISTS api_keys (
    id           uuid        PRIMARY KEY,
    tenant_id    uuid        NOT NULL,                -- 归属维度（E09：每表必有）
    name         varchar(64) NOT NULL,                -- 人类可读名称（集成方标识）
    key_hash     char(64)    NOT NULL,                -- sha256 hex(key 明文)；明文不落库
    key_prefix   varchar(16) NOT NULL,                -- key 明文前 12 字符，列表辨识用
    created_by   uuid        NOT NULL,                -- 创建者 users.id（审计锚点）
    created_at   timestamptz NOT NULL DEFAULT now(),
    last_used_at timestamptz,                          -- 最近使用（内存聚合 + 60s 批量落库，分钟级延迟，§5.3 坑 2）
    revoked_at   timestamptz,                          -- 吊销即软删；NULL=活跃
    version      bigint      NOT NULL DEFAULT 1
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_api_key_hash  ON api_keys (key_hash);
CREATE INDEX        IF NOT EXISTS idx_api_keys_tenant ON api_keys (tenant_id);

-- 10) api_write_audit key 态写操作审计表（P4-SPEC-OPENAPI.md §3.3 契约 C7，Expand 2026-12-14）
--     同事务落库（含被拒写 4xx/5xx）；不含请求体；只增不改不删（无 UPDATE/DELETE 代码路径）；
--     不进 TenantLineConfig.TENANT_TABLES：tenant_id 由写入方显式携带（认证前无上下文 + 显式归属，E09）。
--     已知坑：无界增长——MVP 不做分区/归档（写配额 60/min/key 上界可推算），登记为合规批次事项。
CREATE TABLE IF NOT EXISTS api_write_audit (
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id     uuid NOT NULL,
    api_key_id    uuid NOT NULL,
    method        varchar(8)  NOT NULL,                -- POST|PUT|PATCH
    path          varchar(256) NOT NULL,               -- 归一化请求路径（含资源 id）
    resource_type varchar(32) NOT NULL,                -- app|draft|revision|release|pointer
    resource_id   uuid,                                -- 主资源 id（import/pointer 记 appId）
    request_id    varchar(64) NOT NULL,                -- 与信封 requestId 贯穿（E16 同源）
    status_code   int NOT NULL,                        -- 2xx 成功；4xx/5xx 也记（含被拒写）
    created_at    timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_audit_tenant_time ON api_write_audit (tenant_id, created_at);
CREATE INDEX IF NOT EXISTS idx_audit_key         ON api_write_audit (api_key_id, created_at);
-- 追溯查询索引（E17：resource_id/request_id 关联列；无外键为有意设计——resource_id 是
-- 多态引用 app/draft/revision/release/pointer，不可加 FK；request_id 用于 E16 贯穿排查）。
CREATE INDEX IF NOT EXISTS idx_audit_resource ON api_write_audit (resource_id, created_at);
CREATE INDEX IF NOT EXISTS idx_audit_request  ON api_write_audit (request_id);


-- 11) data_rows 自建业务数据行（P4-SPEC-DATA §2.3，Expand 2026-12-14）
-- 存量库变更登记（P4-SPEC-DATA §2.3，沿用手工 DDL + 惯例，无迁移工具）：
--   备份 → 下列 CREATE TABLE/INDEX（幂等）→ 校验：
--     既有表行数不变；\dt 多出 data_rows；新表零行。
--   回滚（仅本地/测试）：DROP TABLE data_rows;
--   data_rows 纳入 TenantLineConfig.TENANT_TABLES（第一列 tenant_id，E09/E11）；
--   app_id 为第二隔离维度，复合索引以 tenant_id 打头（E17）。
CREATE TABLE IF NOT EXISTS data_rows (
    id          uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id   uuid        NOT NULL,
    app_id      uuid        NOT NULL,
    model_id    text        NOT NULL,
    data        jsonb       NOT NULL,
    version     bigint      NOT NULL DEFAULT 1,
    created_at  timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now(),
    deleted_at  timestamptz NULL,
    CONSTRAINT ck_data_row_version CHECK (version > 0),
    CONSTRAINT fk_data_row_app FOREIGN KEY (tenant_id, app_id) REFERENCES app (tenant_id, id)
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_data_row_tenant_id ON data_rows (tenant_id, id);
CREATE INDEX        IF NOT EXISTS idx_data_rows_scope   ON data_rows (tenant_id, app_id, model_id, created_at DESC);
CREATE INDEX        IF NOT EXISTS idx_data_rows_gin     ON data_rows USING GIN (data jsonb_path_ops);

-- 12) data_connections 外部连接声明（P4-SPEC-DATA §2.4，Expand 2026-12-14；C5 补签 Expand 2026-12-16）
--   credential_env 只存环境变量名（^DIMLU_C2_[A-Z0-9_]+$）；凭据值永不入 DB/schema/bundle/日志（§2.4/C4）。
--   C5 凭据加密列（P4-SPEC-INTEGRATION §15.2 补签）：credential_cipher 可空列，双轨互斥
--   （num_nonnulls = 1：env 引用与加密列单来源）；明文永不落库，只存 v1.<nonce_b64>.<ciphertext_b64>
--   密文（AES-256-GCM，AAD 绑定 tenant|app|connection）。credential_env 放宽为可空（加密行无 env 引用）。
--   回滚（仅本地/测试）：DROP TABLE data_connections;
CREATE TABLE IF NOT EXISTS data_connections (
    id            uuid    PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id     uuid    NOT NULL,
    app_id        uuid    NOT NULL,
    name          text    NOT NULL,
    kind          text    NOT NULL,
    endpoint      text    NOT NULL,
    credential_env text   NULL,
    credential_cipher text NULL,
    created_by    uuid    NOT NULL,
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now(),
    deleted_at    timestamptz NULL,
    CONSTRAINT ck_conn_kind CHECK (kind IN ('postgres','http')),
    CONSTRAINT ck_conn_env  CHECK (credential_env IS NULL OR credential_env ~ '^DIMLU_C2_[A-Z0-9_]+$'),
    CONSTRAINT ck_conn_cred_exclusive CHECK (num_nonnulls(credential_env, credential_cipher) = 1),
    CONSTRAINT fk_conn_app FOREIGN KEY (tenant_id, app_id) REFERENCES app (tenant_id, id)
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_conn_tenant_id ON data_connections (tenant_id, id);
CREATE UNIQUE INDEX IF NOT EXISTS uq_conn_app_name  ON data_connections (tenant_id, app_id, name) WHERE deleted_at IS NULL;

--   存量库变更登记（C5 Expand-only，AC-INT-01：零新表、既有列/约束语义不变、存量行零迁移）：
--     备份 → 下列 3 条幂等 ALTER（P4-SPEC-INTEGRATION §15.2）→ 校验：
--       既有行数不变、全部 credential_env 非空（num_nonnulls = 1 天然满足）。
--     DROP NOT NULL 为 Expand-safe（旧代码读 NOT NULL 列不受影响）；互斥 CHECK 对存量 env 行恒真。
--     回滚（仅本地/测试）：DROP COLUMN credential_cipher;
--     ALTER TABLE data_connections ADD COLUMN IF NOT EXISTS credential_cipher text NULL;
--     ALTER TABLE data_connections ALTER COLUMN credential_env DROP NOT NULL;
--     ALTER TABLE data_connections DROP CONSTRAINT IF EXISTS ck_conn_cred_exclusive;
--     ALTER TABLE data_connections ADD CONSTRAINT ck_conn_cred_exclusive
--       CHECK (num_nonnulls(credential_env, credential_cipher) = 1);

-- 13) flow_webhooks Webhook 入站凭据表（P4-SPEC-ORCHESTRATION §8.2，Expand 2026-12-15）
-- 存量库变更登记（§9，沿用手工 DDL + 惯例，无迁移工具）：
--   备份 → 下列 CREATE TABLE/INDEX（幂等）→ 校验：
--     既有表行数不变；\dt 多出 flow_webhooks/flow_deployments；新表零行。
--   回滚（仅本地/测试）：DROP TABLE flow_webhooks;（webhook secret 重建即可，无业务数据损失）
--   flow_webhooks 不进 TenantLineConfig.TENANT_TABLES（#34 入站发生在租户上下文建立之前，
--     纳入拦截器即入站全挂；查询/写入显式携带 tenant_id + app_id，E09/E17）；
--   secret_hash = sha256 hex 单向（C7 凭据先例 ADR-0010）；明文永不落库/入日志（E16/E07）。
CREATE TABLE IF NOT EXISTS flow_webhooks (
    id              uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id       uuid        NOT NULL,
    app_id          uuid        NOT NULL,
    flow_id         text        NOT NULL,        -- 须存在于 active release 且 trigger.type=webhook
    name            text        NOT NULL,
    secret_hash     text        NOT NULL,        -- sha256 hex（C7 凭据先例）
    enabled         boolean     NOT NULL DEFAULT true,
    created_by      uuid        NOT NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    last_rotated_at timestamptz NULL,
    deleted_at      timestamptz NULL,
    CONSTRAINT fk_flow_hook_app FOREIGN KEY (tenant_id, app_id) REFERENCES app (tenant_id, id)
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_flow_hook_id ON flow_webhooks (tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_flow_hook_scope ON flow_webhooks (tenant_id, app_id, flow_id) WHERE deleted_at IS NULL;

-- 14) flow_deployments 部署台账（P4-SPEC-ORCHESTRATION §5.2，Expand 2026-12-15）
--   releaseKey→deploymentId 映射（ADR-0002 §9 恢复）；同 release 重激活幂等键 uq_flow_dep。
--   回滚（仅本地/测试）：DROP TABLE flow_deployments;（台账丢失 → 重激活重建，§10.3）
CREATE TABLE IF NOT EXISTS flow_deployments (
    id            uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id     uuid        NOT NULL,
    app_id        uuid        NOT NULL,
    release_id    uuid        NOT NULL,           -- 对应 release.id
    flow_id       text        NOT NULL,
    deployment_id text        NOT NULL,           -- Flowable deployment id
    definition_id text        NOT NULL,           -- Flowable process definition id
    bpmn_hash     text        NOT NULL,           -- 与 bundle.flowHashes[flow_id]（即该 flow 的 bpmnHash）一致，见 ADR-0022
    created_at    timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT fk_flow_dep_app FOREIGN KEY (tenant_id, app_id) REFERENCES app (tenant_id, id)
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_flow_dep ON flow_deployments (tenant_id, app_id, release_id, flow_id);
CREATE INDEX IF NOT EXISTS idx_flow_dep_scope ON flow_deployments (tenant_id, app_id, created_at DESC);

-- 15) ACT_* Flowable 引擎表（P4-SPEC-ORCHESTRATION §5/§9，Expand 2026-12-15）
--   由 Flowable 自动建表（databaseSchemaUpdate="true"，引擎自建自管，约 30 张 ACT_GE_/ACT_RE_/
--   ACT_RU_/ACT_HI_/ACT_ID_，实现注记登记实际数量）；不进 TenantLineConfig.TENANT_TABLES
--   （E17 显式偏差登记）：隔离契约 = 全部引擎读写经 FlowRunAccessService 单点强制注入
--   tenantId（AC-OR-12 P0 评审项）。
--   回滚：移除 starter 装配 + 引擎表留存（不清不删，回滚不丢历史，§9）。

-- 16) app_membership 应用级成员角色表（P4-SPEC-RBAC §3.2，Expand 2026-12-16 锁定版）
-- 存量库变更登记（§3.3，沿用手工 DDL + 惯例，无迁移工具）：
--   备份 → 下列 CREATE TABLE/INDEX（幂等）→ 校验：既有表行数不变；\dt 多出 app_membership；新表零行。
--   回滚（仅本地/测试）：DROP TABLE app_membership;（新表零存量，无业务数据损失）
--   app_membership 纳入 TenantLineConfig.TENANT_TABLES（AC-RBAC-25）：第一列 tenant_id、
--   复合唯一索引/复合外键以 tenant_id 打头——与全部业务表同款 E09 纪律，不另起授权模型。
--   软删除 deleted_at 语义：摘除 membership = 置 deleted_at（保留审计痕迹）；唯一索引带
--   WHERE deleted_at IS NULL 允许重加（复活 = PUT 同 userId，deleted_at 置 NULL + role 更新，§6.5）。
--   无种子脚本（终签版裁定）：分配全走 #35-37 管理端点（§3.6）；查询路径 = RoleAuthorizer 单点（§5.1）。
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

-- 17) app_membership_audit membership 变更审计表（P4-SPEC-RBAC §3.7，Expand 2026-12-16 锁定版）
-- 审计纪律（逐字复用 C7 api_write_audit 先例）：同事务落库（含被拒操作 403/404）；不含请求体；
-- 只增不改不删（无 UPDATE/DELETE 代码路径）；requestId 与信封贯穿（E16 同源）。
-- 不进 TenantLineConfig.TENANT_TABLES：tenant_id 由写入方显式携带（对齐 C7 审计表同款豁免，E09）。
-- 存量库变更登记（§3.3）：备份 → 下列 CREATE TABLE/INDEX（幂等）→ 校验：新表零行。
-- 回滚（仅本地/测试）：DROP TABLE app_membership_audit;
CREATE TABLE IF NOT EXISTS app_membership_audit (
    id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id      uuid        NOT NULL,
    operator_id    uuid        NOT NULL,   -- 操作者 users.id（JWT sub）
    target_user_id uuid        NOT NULL,   -- 被操作的成员 users.id
    app_id         uuid        NOT NULL,
    action         varchar(16) NOT NULL,   -- upsert | remove
    old_role       text        NULL,       -- 变更前角色；新授权为 NULL
    new_role       text        NULL,       -- upsert 后角色；remove 为 NULL（diff 列，审计核心价值）
    request_id     varchar(64) NOT NULL,
    status_code    int         NOT NULL,   -- 2xx 成功；403/404 被拒操作也记
    created_at     timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_mem_audit_tenant_time ON app_membership_audit (tenant_id, created_at);
CREATE INDEX IF NOT EXISTS idx_mem_audit_target ON app_membership_audit (tenant_id, target_user_id, created_at);
