-- BootFather Core v1.1.0 Enterprise Hardening Migration (PostgreSQL 17)
-- Adds 6 core enterprise tables (total 49 bf_* tables) + unlocks dynamic pgvector dimensions

CREATE TABLE IF NOT EXISTS bf_tenant_package (
    id                  BIGINT       NOT NULL PRIMARY KEY,
    package_code        VARCHAR(64)  NOT NULL,
    package_name        VARCHAR(128) NOT NULL,
    permission_ids_json TEXT         NOT NULL,
    max_users_default   INTEGER      NOT NULL DEFAULT 100,
    status              VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    remark              VARCHAR(512)          DEFAULT '',
    created_at          TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by          VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at          TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by          VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted             SMALLINT     NOT NULL DEFAULT 0,
    version             INTEGER      NOT NULL DEFAULT 0,
    CONSTRAINT uk_bf_tenant_package_code UNIQUE (package_code)
);

CREATE TABLE IF NOT EXISTS bf_iam_role_dept (
    id            BIGINT    NOT NULL PRIMARY KEY,
    tenant_id     BIGINT    NOT NULL DEFAULT 0,
    role_id       BIGINT    NOT NULL,
    department_id BIGINT    NOT NULL,
    created_at    TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_bf_iam_role_dept UNIQUE (tenant_id, role_id, department_id)
);
CREATE INDEX IF NOT EXISTS idx_bf_iam_role_dept_role ON bf_iam_role_dept (tenant_id, role_id);

CREATE TABLE IF NOT EXISTS bf_iam_user_position (
    id          BIGINT    NOT NULL PRIMARY KEY,
    tenant_id   BIGINT    NOT NULL DEFAULT 0,
    user_id     BIGINT    NOT NULL,
    position_id BIGINT    NOT NULL,
    created_at  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_bf_iam_user_pos UNIQUE (tenant_id, user_id, position_id)
);
CREATE INDEX IF NOT EXISTS idx_bf_iam_user_pos_user ON bf_iam_user_position (tenant_id, user_id);
CREATE INDEX IF NOT EXISTS idx_bf_iam_user_pos_pos ON bf_iam_user_position (tenant_id, position_id);

CREATE TABLE IF NOT EXISTS bf_infra_user_message (
    id             BIGINT       NOT NULL PRIMARY KEY,
    tenant_id      BIGINT       NOT NULL DEFAULT 0,
    user_id        BIGINT       NOT NULL,
    sender_name    VARCHAR(64)  NOT NULL DEFAULT 'system',
    category       VARCHAR(32)  NOT NULL DEFAULT 'SYSTEM',
    title          VARCHAR(255) NOT NULL,
    content        TEXT         NOT NULL,
    read_flag      SMALLINT     NOT NULL DEFAULT 0,
    read_at        TIMESTAMP             DEFAULT NULL,
    biz_type       VARCHAR(64)           DEFAULT '',
    biz_id         VARCHAR(64)           DEFAULT '',
    created_at     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by     VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by     VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted        SMALLINT     NOT NULL DEFAULT 0,
    version        INTEGER      NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_bf_infra_umsg_user_read
    ON bf_infra_user_message (tenant_id, user_id, read_flag, deleted, created_at);

CREATE TABLE IF NOT EXISTS bf_infra_storage_config (
    id                BIGINT       NOT NULL PRIMARY KEY,
    tenant_id         BIGINT       NOT NULL DEFAULT 0,
    config_code       VARCHAR(64)  NOT NULL,
    config_name       VARCHAR(128) NOT NULL,
    provider_type     VARCHAR(32)  NOT NULL DEFAULT 'LOCAL',
    endpoint          VARCHAR(255)          DEFAULT '',
    region            VARCHAR(64)           DEFAULT '',
    bucket_name       VARCHAR(128)          DEFAULT '',
    access_key        VARCHAR(255)          DEFAULT '',
    secret_key_enc    VARCHAR(512)          DEFAULT '',
    base_path         VARCHAR(255)          DEFAULT './data/uploads',
    public_domain     VARCHAR(255)          DEFAULT '',
    is_default        SMALLINT     NOT NULL DEFAULT 0,
    status            VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    remark            VARCHAR(512)          DEFAULT '',
    created_at        TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by        VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at        TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by        VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted           SMALLINT     NOT NULL DEFAULT 0,
    version           INTEGER      NOT NULL DEFAULT 0,
    CONSTRAINT uk_bf_infra_storage_code UNIQUE (tenant_id, config_code)
);

CREATE TABLE IF NOT EXISTS bf_infra_sensitive_word (
    id          BIGINT       NOT NULL PRIMARY KEY,
    tenant_id   BIGINT       NOT NULL DEFAULT 0,
    word        VARCHAR(128) NOT NULL,
    category    VARCHAR(64)  NOT NULL DEFAULT 'COMPLIANCE',
    action_type VARCHAR(32)  NOT NULL DEFAULT 'REPLACE',
    replacement VARCHAR(64)  NOT NULL DEFAULT '***',
    status      VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    remark      VARCHAR(255)          DEFAULT '',
    created_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by  VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by  VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted     SMALLINT     NOT NULL DEFAULT 0,
    version     INTEGER      NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_bf_infra_sw_tenant ON bf_infra_sensitive_word (tenant_id, status, deleted);

-- Additive enterprise columns on existing tables
ALTER TABLE bf_tenant_account ADD COLUMN IF NOT EXISTS package_id BIGINT DEFAULT NULL;
ALTER TABLE bf_iam_login_record ADD COLUMN IF NOT EXISTS browser VARCHAR(64) DEFAULT '';
ALTER TABLE bf_iam_login_record ADD COLUMN IF NOT EXISTS os_name VARCHAR(64) DEFAULT '';
ALTER TABLE bf_iam_audit_log ADD COLUMN IF NOT EXISTS duration_ms BIGINT NOT NULL DEFAULT 0;
ALTER TABLE bf_ai_provider ADD COLUMN IF NOT EXISTS input_price_per_1m NUMERIC(12, 4) NOT NULL DEFAULT 0.0000;
ALTER TABLE bf_ai_provider ADD COLUMN IF NOT EXISTS output_price_per_1m NUMERIC(12, 4) NOT NULL DEFAULT 0.0000;

-- Unlock pgvector fixed 256-dim lock so production 1024d (DashScope) / 1536d (OpenAI) embeddings work seamlessly
DROP INDEX IF EXISTS idx_bf_rag_chunk_embedding_hnsw;
ALTER TABLE bf_rag_chunk ALTER COLUMN embedding TYPE vector USING embedding::vector;

-- Seed default tenant packages (1020..1022)
INSERT INTO bf_tenant_package (
    id, package_code, package_name, permission_ids_json, max_users_default, status, remark
) VALUES
    (1020, 'ENTERPRISE_ALL', '企业尊享全功能套餐',
     '[300,301,302,303,304,305,311,312,313,314,315,316,330,331,332,333,334,335,336,341,342,343,344,345,346,360,361,362,363,364,365,366,370,371,372,373,374,375,380,381,382,383,384,390,391,392,393,394,395,396,397,398,399,400,410,411,420,421,430,431,432,433,434,435]',
     500, 'ACTIVE', '包含全部 IAM、基础设施、AI 网关/RAG/MCP、低代码与五大业务插件'),
    (1021, 'STANDARD_AI', '标准企业 AI 办公套餐',
     '[300,301,302,303,304,305,311,312,313,314,315,316,330,332,333,334,335,336,342,343,344,345,346,360,361,362,363,364,365,366,370,371,372,374,390,393,399,400,410,420,421,430,431,432,433,434,435]',
     100, 'ACTIVE', '面向成长型企业的标准权限、站内信、AI 对话、知识库与审批套餐'),
    (1022, 'TRIAL_STARTER', '轻量试用套餐',
     '[300,301,304,305,330,332,333,335,360,361,370,420,430]',
     20, 'ACTIVE', '限 20 席位的基础体验套餐')
ON CONFLICT (id) DO NOTHING;

UPDATE bf_tenant_account SET package_id = 1020 WHERE id = 0 AND package_id IS NULL;
UPDATE bf_tenant_account SET package_id = 1021 WHERE id = 1001 AND package_id IS NULL;
UPDATE bf_tenant_account SET package_id = 1022 WHERE id = 1002 AND package_id IS NULL;

-- Seed initial user-position bindings (650..652)
INSERT INTO bf_iam_user_position (id, tenant_id, user_id, position_id)
VALUES (650, 0, 400, 150),
       (651, 0, 401, 151),
       (652, 0, 402, 152)
ON CONFLICT (id) DO NOTHING;

-- Seed default storage config (750)
INSERT INTO bf_infra_storage_config (
    id, tenant_id, config_code, config_name, provider_type, base_path, is_default, status, remark
) VALUES
    (750, 0, 'local-default', '本地磁盘默认存储', 'LOCAL', './data/uploads', 1, 'ACTIVE',
     '零依赖开箱默认本地存储，支持在控制台随时切换为 MinIO / 阿里云 OSS / 腾讯云 COS')
ON CONFLICT (id) DO NOTHING;

-- Seed initial sensitive words (760..762)
INSERT INTO bf_infra_sensitive_word (
    id, tenant_id, word, category, action_type, replacement, status, remark
) VALUES
    (760, 0, '内部机密密钥', 'DATA_LEAK', 'REPLACE', '[合规屏蔽词]', 'ACTIVE', '防止 AI 输出或表单外泄内部机密'),
    (761, 0, '非法刷单', 'COMPLIANCE', 'BLOCK', '***', 'ACTIVE', '高危合规拦截词'),
    (762, 0, '代开发票', 'COMPLIANCE', 'REPLACE', '[已屏蔽]', 'ACTIVE', '风控敏感词')
ON CONFLICT (id) DO NOTHING;

-- Seed welcome per-user inbox message for admin (770)
INSERT INTO bf_infra_user_message (
    id, tenant_id, user_id, sender_name, category, title, content, read_flag, biz_type, biz_id
) VALUES
    (770, 0, 400, 'BootFather 安全中心', 'SYSTEM',
     '欢迎升级至 BootFather Core v1.1.0 企业生产级底座',
     '已完成 ChatBI 租户 AST 隔离加固、租户套餐与自动初始化、CUSTOM 自定义数据权限、@Sensitive DTO 脱敏、站内信收件箱与集群 Redis Pub/Sub 同步能力升级。',
     0, 'SYSTEM_RELEASE', 'v1.1.0')
ON CONFLICT (id) DO NOTHING;

UPDATE bf_ai_provider SET input_price_per_1m = 2.0000, output_price_per_1m = 8.0000 WHERE provider_code = 'deepseek';
UPDATE bf_ai_provider SET input_price_per_1m = 0.8000, output_price_per_1m = 2.0000 WHERE provider_code = 'dashscope';
UPDATE bf_ai_provider SET input_price_per_1m = 0.8000, output_price_per_1m = 2.0000 WHERE provider_code = 'volcengine';
UPDATE bf_ai_provider SET input_price_per_1m = 1.0000, output_price_per_1m = 1.0000 WHERE provider_code = 'zhipu';

-- Seed new permissions (430..435) & Super-Admin / Manager grants (580..587)
INSERT INTO bf_iam_permission (
    id, tenant_id, parent_id, perm_code, perm_name, perm_type, route_path, component_path, icon, sort_order, visible, status
) VALUES
    (430, 0, 330, 'infra:message:read', '个人站内信', 'BUTTON', NULL, NULL, NULL, 10, 0, 'ACTIVE'),
    (431, 0, 330, 'infra:message:write', '站内信发送', 'BUTTON', NULL, NULL, NULL, 11, 0, 'ACTIVE'),
    (432, 0, 330, 'infra:storage:read', '存储配置查看', 'BUTTON', NULL, NULL, NULL, 12, 0, 'ACTIVE'),
    (433, 0, 330, 'infra:storage:write', '存储配置维护', 'BUTTON', NULL, NULL, NULL, 13, 0, 'ACTIVE'),
    (434, 0, 330, 'infra:sensitive:read', '敏感词库查看', 'BUTTON', NULL, NULL, NULL, 14, 0, 'ACTIVE'),
    (435, 0, 330, 'infra:sensitive:write', '敏感词库维护', 'BUTTON', NULL, NULL, NULL, 15, 0, 'ACTIVE')
ON CONFLICT (id) DO NOTHING;

INSERT INTO bf_iam_role_permission (id, tenant_id, role_id, permission_id)
VALUES (580, 0, 200, 430), (581, 0, 200, 431), (582, 0, 200, 432),
       (583, 0, 200, 433), (584, 0, 200, 434), (585, 0, 200, 435),
       (586, 0, 201, 430), (587, 0, 202, 430)
ON CONFLICT (id) DO NOTHING;
