-- BootFather Stage 4 Clean-Room AI Gateway, Guardrails & Event Audit Schema (MySQL 8.x)

CREATE TABLE IF NOT EXISTS bf_ai_provider (
    id                BIGINT       NOT NULL PRIMARY KEY,
    tenant_id         BIGINT       NOT NULL DEFAULT 0,
    provider_code     VARCHAR(64)  NOT NULL,
    provider_name     VARCHAR(128) NOT NULL,
    provider_type     VARCHAR(32)  NOT NULL,
    base_url          VARCHAR(512)          DEFAULT '',
    api_key_encrypted VARCHAR(512)          DEFAULT '',
    default_model     VARCHAR(128) NOT NULL,
    priority          INT          NOT NULL DEFAULT 50,
    enabled           TINYINT      NOT NULL DEFAULT 1,
    timeout_seconds   INT          NOT NULL DEFAULT 60,
    remark            VARCHAR(255)          DEFAULT '',
    created_at        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by        VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    updated_by        VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted           TINYINT      NOT NULL DEFAULT 0,
    version           INT          NOT NULL DEFAULT 0,
    KEY idx_bf_ai_provider_code (tenant_id, provider_code),
    KEY idx_bf_ai_provider_route (tenant_id, enabled, priority)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather AI 大模型提供方与路由配置表';

CREATE TABLE IF NOT EXISTS bf_ai_conversation (
    id            BIGINT       NOT NULL PRIMARY KEY,
    tenant_id     BIGINT       NOT NULL DEFAULT 0,
    user_id       BIGINT       NOT NULL,
    department_id BIGINT       NOT NULL DEFAULT 0,
    title         VARCHAR(255) NOT NULL DEFAULT '新建对话',
    provider_code VARCHAR(64)           DEFAULT '',
    model_name    VARCHAR(128)          DEFAULT '',
    message_count INT          NOT NULL DEFAULT 0,
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by    VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    updated_by    VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted       TINYINT      NOT NULL DEFAULT 0,
    version       INT          NOT NULL DEFAULT 0,
    KEY idx_bf_ai_conv_user (tenant_id, user_id, updated_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather AI 多轮对话会话表';

CREATE TABLE IF NOT EXISTS bf_ai_message (
    id                 BIGINT       NOT NULL PRIMARY KEY,
    tenant_id          BIGINT       NOT NULL DEFAULT 0,
    conversation_id    BIGINT       NOT NULL,
    role               VARCHAR(32)  NOT NULL,
    content            MEDIUMTEXT   NOT NULL,
    provider_code      VARCHAR(64)           DEFAULT '',
    model_name         VARCHAR(128)          DEFAULT '',
    prompt_tokens      INT          NOT NULL DEFAULT 0,
    completion_tokens  INT          NOT NULL DEFAULT 0,
    pii_redacted_count INT          NOT NULL DEFAULT 0,
    created_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_bf_ai_msg_conv (tenant_id, conversation_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather AI 对话消息明细表（仅追加）';

CREATE TABLE IF NOT EXISTS bf_ai_event_log (
    id                 BIGINT        NOT NULL PRIMARY KEY,
    tenant_id          BIGINT        NOT NULL DEFAULT 0,
    trace_id           VARCHAR(64)   NOT NULL DEFAULT '',
    conversation_id    BIGINT                 DEFAULT NULL,
    user_id            BIGINT                 DEFAULT NULL,
    username           VARCHAR(64)            DEFAULT '',
    department_id      BIGINT        NOT NULL DEFAULT 0,
    provider_code      VARCHAR(64)            DEFAULT '',
    model_name         VARCHAR(128)           DEFAULT '',
    sanitized_input    MEDIUMTEXT    NOT NULL,
    model_output       MEDIUMTEXT    NOT NULL,
    guard_summary      VARCHAR(512)           DEFAULT '',
    pii_redacted_count INT           NOT NULL DEFAULT 0,
    prompt_tokens      INT           NOT NULL DEFAULT 0,
    completion_tokens  INT           NOT NULL DEFAULT 0,
    total_tokens       INT           NOT NULL DEFAULT 0,
    latency_ms         BIGINT        NOT NULL DEFAULT 0,
    status             VARCHAR(32)   NOT NULL DEFAULT 'SUCCESS',
    error_message      VARCHAR(1024)          DEFAULT '',
    fallback_used      TINYINT       NOT NULL DEFAULT 0,
    created_at         DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_bf_ai_event_created (tenant_id, created_at),
    KEY idx_bf_ai_event_user (tenant_id, user_id, created_at),
    KEY idx_bf_ai_event_status (tenant_id, status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather 不可篡改 AI 事件流审计表（Model-Visible <=> Logged）';

CREATE TABLE IF NOT EXISTS bf_ai_quota_policy (
    id                  BIGINT       NOT NULL PRIMARY KEY,
    tenant_id           BIGINT       NOT NULL DEFAULT 0,
    department_id       BIGINT       NOT NULL DEFAULT 0,
    daily_token_limit   BIGINT       NOT NULL DEFAULT 500000,
    monthly_token_limit BIGINT       NOT NULL DEFAULT 10000000,
    enabled             TINYINT      NOT NULL DEFAULT 1,
    remark              VARCHAR(255)          DEFAULT '',
    created_at          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by          VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    updated_by          VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted             TINYINT      NOT NULL DEFAULT 0,
    version             INT          NOT NULL DEFAULT 0,
    KEY idx_bf_ai_quota_dept (tenant_id, department_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather 部门与租户 AI Token 配额策略表';

CREATE TABLE IF NOT EXISTS bf_ai_usage_ledger (
    id                BIGINT       NOT NULL PRIMARY KEY,
    tenant_id         BIGINT       NOT NULL DEFAULT 0,
    user_id           BIGINT       NOT NULL,
    department_id     BIGINT       NOT NULL DEFAULT 0,
    provider_code     VARCHAR(64)  NOT NULL,
    model_name        VARCHAR(128) NOT NULL,
    prompt_tokens     INT          NOT NULL DEFAULT 0,
    completion_tokens INT          NOT NULL DEFAULT 0,
    total_tokens      INT          NOT NULL DEFAULT 0,
    usage_date        DATE         NOT NULL,
    created_at        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_bf_ai_usage_date_dept (tenant_id, usage_date, department_id),
    KEY idx_bf_ai_usage_model (tenant_id, provider_code, model_name)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather AI Token 用量核算账本表';

-- Seed Model Providers (offline-mock enabled by default for zero-key out-of-the-box experience)
INSERT IGNORE INTO bf_ai_provider (id, tenant_id, provider_code, provider_name, provider_type, base_url, api_key_encrypted, default_model, priority, enabled, timeout_seconds, remark)
VALUES (800, 0, 'offline-mock', '离线安全演示模型（零外呼）', 'OFFLINE_MOCK', 'local://offline-mock', '', 'bootfather-offline-v1', 100, 1, 30, '内置零外呼确定性演示模型，无 API Key 即可验证护栏、SSE 与事件审计'),
       (801, 0, 'deepseek-chat', 'DeepSeek 官方模型', 'DEEPSEEK', 'https://api.deepseek.com', '', 'deepseek-chat', 10, 0, 60, 'DeepSeek-V3/R1 官方接口，填入密钥后启用'),
       (802, 0, 'dashscope-qwen', '阿里云百炼通义千问', 'DASHSCOPE', 'https://dashscope.aliyuncs.com', '', 'qwen-plus', 20, 0, 60, 'Spring AI Alibaba DashScope 原生适配，填入密钥后启用'),
       (803, 0, 'volcengine-doubao', '火山方舟豆包大模型', 'VOLCENGINE', 'https://ark.cn-beijing.volces.com/api/v3', '', 'doubao-1-5-pro-32k', 30, 0, 60, 'OpenAI 兼容协议直连火山方舟 Ark 接入点'),
       (804, 0, 'ollama-local', 'Ollama 本地私有化模型', 'OLLAMA', 'http://127.0.0.1:11434', '', 'qwen2.5:7b', 40, 0, 120, '局域网私有部署 Ollama，无需公网出站');

-- Seed Default Tenant Global Quota Policy
INSERT IGNORE INTO bf_ai_quota_policy (id, tenant_id, department_id, daily_token_limit, monthly_token_limit, enabled, remark)
VALUES (810, 0, 0, 500000, 10000000, 1, '默认租户全局 AI Token 日/月配额策略');

-- Seed AI Governance Permissions & Sidebar Menus (360..366)
INSERT IGNORE INTO bf_iam_permission (id, tenant_id, parent_id, perm_code, perm_name, perm_type, route_path, component_path, icon, sort_order, visible, status)
VALUES (360, 0, 0, 'ai:root', 'AI 治理中台', 'DIRECTORY', '/ai', NULL, 'Bot', 30, 1, 'ACTIVE'),
       (361, 0, 360, 'ai:chat:use', 'AI 对话工作台', 'MENU', '/ai/chat', 'ai/AiChatView', 'MessageSquare', 1, 1, 'ACTIVE'),
       (362, 0, 360, 'ai:provider:read', '模型网关与路由', 'MENU', '/ai/models', 'ai/AiModelsView', 'Cpu', 2, 1, 'ACTIVE'),
       (363, 0, 360, 'ai:audit:read', 'AI 审计与配额', 'MENU', '/ai/governance', 'ai/AiGovernanceView', 'ShieldAlert', 3, 1, 'ACTIVE'),
       (364, 0, 362, 'ai:provider:write', '模型配置维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE'),
       (365, 0, 363, 'ai:quota:read', '配额策略查看', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE'),
       (366, 0, 363, 'ai:quota:write', '配额策略维护', 'BUTTON', NULL, NULL, NULL, 2, 0, 'ACTIVE');

-- Grant AI Chat Workspace access to DEPT_MANAGER (201) and STAFF_MEMBER (202)
INSERT IGNORE INTO bf_iam_role_permission (id, tenant_id, role_id, permission_id)
VALUES (520, 0, 201, 360),
       (521, 0, 201, 361),
       (522, 0, 202, 360),
       (523, 0, 202, 361);
