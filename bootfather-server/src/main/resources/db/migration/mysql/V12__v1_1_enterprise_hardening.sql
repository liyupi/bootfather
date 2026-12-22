-- BootFather Core v1.1.0 Enterprise Hardening Migration (MySQL 8.x)
-- Adds 6 core enterprise tables (total 49 bf_* tables):
--   1. bf_tenant_package        (SaaS tenant menu/module package governance)
--   2. bf_iam_role_dept         (CUSTOM row-level DataScope role-to-department mapping)
--   3. bf_iam_user_position     (User-to-Position many-to-many org binding)
--   4. bf_infra_user_message    (Per-user in-app message inbox with read/unread state)
--   5. bf_infra_storage_config  (DB-managed runtime-switchable OSS/COS/MinIO/Local config)
--   6. bf_infra_sensitive_word  (DFA sensitive word dictionary for business & AI Post-Guard)

CREATE TABLE IF NOT EXISTS bf_tenant_package (
    id                  BIGINT       NOT NULL PRIMARY KEY,
    package_code        VARCHAR(64)  NOT NULL,
    package_name        VARCHAR(128) NOT NULL,
    permission_ids_json TEXT         NOT NULL,
    max_users_default   INT          NOT NULL DEFAULT 100,
    status              VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    remark              VARCHAR(512)          DEFAULT '',
    created_at          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by          VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    updated_by          VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted             TINYINT      NOT NULL DEFAULT 0,
    version             INT          NOT NULL DEFAULT 0,
    UNIQUE KEY uk_bf_tenant_package_code (package_code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'SaaS 多租户功能菜单套餐表';

CREATE TABLE IF NOT EXISTS bf_iam_role_dept (
    id            BIGINT      NOT NULL PRIMARY KEY,
    tenant_id     BIGINT      NOT NULL DEFAULT 0,
    role_id       BIGINT      NOT NULL,
    department_id BIGINT      NOT NULL,
    created_at    DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_bf_iam_role_dept (tenant_id, role_id, department_id),
    KEY idx_bf_iam_role_dept_role (tenant_id, role_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '角色自定义数据权限部门映射表';

CREATE TABLE IF NOT EXISTS bf_iam_user_position (
    id          BIGINT   NOT NULL PRIMARY KEY,
    tenant_id   BIGINT   NOT NULL DEFAULT 0,
    user_id     BIGINT   NOT NULL,
    position_id BIGINT   NOT NULL,
    created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_bf_iam_user_pos (tenant_id, user_id, position_id),
    KEY idx_bf_iam_user_pos_user (tenant_id, user_id),
    KEY idx_bf_iam_user_pos_pos (tenant_id, position_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '用户与岗位多对多关联表';

CREATE TABLE IF NOT EXISTS bf_infra_user_message (
    id             BIGINT       NOT NULL PRIMARY KEY,
    tenant_id      BIGINT       NOT NULL DEFAULT 0,
    user_id        BIGINT       NOT NULL,
    sender_name    VARCHAR(64)  NOT NULL DEFAULT 'system',
    category       VARCHAR(32)  NOT NULL DEFAULT 'SYSTEM',
    title          VARCHAR(255) NOT NULL,
    content        TEXT         NOT NULL,
    read_flag      TINYINT      NOT NULL DEFAULT 0,
    read_at        DATETIME              DEFAULT NULL,
    biz_type       VARCHAR(64)           DEFAULT '',
    biz_id         VARCHAR(64)           DEFAULT '',
    created_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by     VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    updated_by     VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted        TINYINT      NOT NULL DEFAULT 0,
    version        INT          NOT NULL DEFAULT 0,
    KEY idx_bf_infra_umsg_user_read (tenant_id, user_id, read_flag, deleted, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '个人站内信收件箱表';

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
    is_default        TINYINT      NOT NULL DEFAULT 0,
    status            VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    remark            VARCHAR(512)          DEFAULT '',
    created_at        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by        VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    updated_by        VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted           TINYINT      NOT NULL DEFAULT 0,
    version           INT          NOT NULL DEFAULT 0,
    UNIQUE KEY uk_bf_infra_storage_code (tenant_id, config_code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '运行时动态对象存储配置表';

CREATE TABLE IF NOT EXISTS bf_infra_sensitive_word (
    id          BIGINT       NOT NULL PRIMARY KEY,
    tenant_id   BIGINT       NOT NULL DEFAULT 0,
    word        VARCHAR(128) NOT NULL,
    category    VARCHAR(64)  NOT NULL DEFAULT 'COMPLIANCE',
    action_type VARCHAR(32)  NOT NULL DEFAULT 'REPLACE',
    replacement VARCHAR(64)  NOT NULL DEFAULT '***',
    status      VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    remark      VARCHAR(255)          DEFAULT '',
    created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by  VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    updated_by  VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted     TINYINT      NOT NULL DEFAULT 0,
    version     INT          NOT NULL DEFAULT 0,
    KEY idx_bf_infra_sw_tenant (tenant_id, status, deleted)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '全局与 AI 输出合规敏感词词库表';

-- Additive enterprise columns on existing tables
ALTER TABLE bf_tenant_account ADD COLUMN package_id BIGINT DEFAULT NULL;
ALTER TABLE bf_iam_login_record ADD COLUMN browser VARCHAR(64) DEFAULT '';
ALTER TABLE bf_iam_login_record ADD COLUMN os_name VARCHAR(64) DEFAULT '';
ALTER TABLE bf_iam_audit_log ADD COLUMN duration_ms BIGINT NOT NULL DEFAULT 0;
ALTER TABLE bf_ai_provider ADD COLUMN input_price_per_1m DECIMAL(12, 4) NOT NULL DEFAULT 0.0000;
ALTER TABLE bf_ai_provider ADD COLUMN output_price_per_1m DECIMAL(12, 4) NOT NULL DEFAULT 0.0000;

-- Seed default tenant packages (1020..1022)
INSERT IGNORE INTO bf_tenant_package (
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
     20, 'ACTIVE', '限 20 席位的基础体验套餐');

UPDATE bf_tenant_account SET package_id = 1020 WHERE id = 0 AND package_id IS NULL;
UPDATE bf_tenant_account SET package_id = 1021 WHERE id = 1001 AND package_id IS NULL;
UPDATE bf_tenant_account SET package_id = 1022 WHERE id = 1002 AND package_id IS NULL;

-- Seed initial user-position bindings (650..652)
INSERT IGNORE INTO bf_iam_user_position (id, tenant_id, user_id, position_id)
VALUES (650, 0, 400, 150),
       (651, 0, 401, 151),
       (652, 0, 402, 152);

-- Seed default storage config (750)
INSERT IGNORE INTO bf_infra_storage_config (
    id, tenant_id, config_code, config_name, provider_type, base_path, is_default, status, remark
) VALUES
    (750, 0, 'local-default', '本地磁盘默认存储', 'LOCAL', './data/uploads', 1, 'ACTIVE',
     '零依赖开箱默认本地存储，支持在控制台随时切换为 MinIO / 阿里云 OSS / 腾讯云 COS');

-- Seed initial sensitive words (760..762)
INSERT IGNORE INTO bf_infra_sensitive_word (
    id, tenant_id, word, category, action_type, replacement, status, remark
) VALUES
    (760, 0, '内部机密密钥', 'DATA_LEAK', 'REPLACE', '[合规屏蔽词]', 'ACTIVE', '防止 AI 输出或表单外泄内部机密'),
    (761, 0, '非法刷单', 'COMPLIANCE', 'BLOCK', '***', 'ACTIVE', '高危合规拦截词'),
    (762, 0, '代开发票', 'COMPLIANCE', 'REPLACE', '[已屏蔽]', 'ACTIVE', '风控敏感词');

-- Seed welcome per-user inbox message for admin (770)
INSERT IGNORE INTO bf_infra_user_message (
    id, tenant_id, user_id, sender_name, category, title, content, read_flag, biz_type, biz_id
) VALUES
    (770, 0, 400, 'BootFather 安全中心', 'SYSTEM',
     '欢迎升级至 BootFather Core v1.1.0 企业生产级底座',
     '已完成 ChatBI 租户 AST 隔离加固、租户套餐与自动初始化、CUSTOM 自定义数据权限、@Sensitive DTO 脱敏、站内信收件箱与集群 Redis Pub/Sub 同步能力升级。',
     0, 'SYSTEM_RELEASE', 'v1.1.0');

-- Seed default model pricing on existing providers (RMB per 1M tokens)
UPDATE bf_ai_provider SET input_price_per_1m = 2.0000, output_price_per_1m = 8.0000 WHERE provider_code = 'deepseek';
UPDATE bf_ai_provider SET input_price_per_1m = 0.8000, output_price_per_1m = 2.0000 WHERE provider_code = 'dashscope';
UPDATE bf_ai_provider SET input_price_per_1m = 0.8000, output_price_per_1m = 2.0000 WHERE provider_code = 'volcengine';
UPDATE bf_ai_provider SET input_price_per_1m = 1.0000, output_price_per_1m = 1.0000 WHERE provider_code = 'zhipu';

-- Seed new permissions (430..435) & Super-Admin / Manager grants (580..590)
INSERT IGNORE INTO bf_iam_permission (
    id, tenant_id, parent_id, perm_code, perm_name, perm_type, route_path, component_path, icon, sort_order, visible, status
) VALUES
    (430, 0, 330, 'infra:message:read', '个人站内信', 'BUTTON', NULL, NULL, NULL, 10, 0, 'ACTIVE'),
    (431, 0, 330, 'infra:message:write', '站内信发送', 'BUTTON', NULL, NULL, NULL, 11, 0, 'ACTIVE'),
    (432, 0, 330, 'infra:storage:read', '存储配置查看', 'BUTTON', NULL, NULL, NULL, 12, 0, 'ACTIVE'),
    (433, 0, 330, 'infra:storage:write', '存储配置维护', 'BUTTON', NULL, NULL, NULL, 13, 0, 'ACTIVE'),
    (434, 0, 330, 'infra:sensitive:read', '敏感词库查看', 'BUTTON', NULL, NULL, NULL, 14, 0, 'ACTIVE'),
    (435, 0, 330, 'infra:sensitive:write', '敏感词库维护', 'BUTTON', NULL, NULL, NULL, 15, 0, 'ACTIVE');

INSERT IGNORE INTO bf_iam_role_permission (id, tenant_id, role_id, permission_id)
VALUES (580, 0, 200, 430), (581, 0, 200, 431), (582, 0, 200, 432),
       (583, 0, 200, 433), (584, 0, 200, 434), (585, 0, 200, 435),
       (586, 0, 201, 430), (587, 0, 202, 430);
