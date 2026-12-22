-- BootFather Stage 8 Clean-Room Pluggable Business Modules Schema (PostgreSQL 17)
-- Covers: AI Bridge, Payment Center, Social SSO & Enterprise Bots, Safe ChatBI, Approval Workflow & AI HITL

CREATE TABLE IF NOT EXISTS bf_bridge_connector (
    id                BIGINT       NOT NULL PRIMARY KEY,
    tenant_id         BIGINT       NOT NULL DEFAULT 0,
    connector_code    VARCHAR(64)  NOT NULL,
    connector_name    VARCHAR(128) NOT NULL,
    platform_type     VARCHAR(32)  NOT NULL,
    endpoint_url      VARCHAR(512) NOT NULL,
    api_key_encrypted VARCHAR(512)          DEFAULT '',
    app_id            VARCHAR(128)          DEFAULT '',
    enabled           SMALLINT     NOT NULL DEFAULT 1,
    timeout_seconds   INT          NOT NULL DEFAULT 30,
    remark            VARCHAR(512)          DEFAULT '',
    created_at        TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by        VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at        TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by        VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted           SMALLINT     NOT NULL DEFAULT 0,
    version           INT          NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_bf_bridge_conn_code ON bf_bridge_connector (tenant_id, connector_code);
CREATE INDEX IF NOT EXISTS idx_bf_bridge_conn_platform ON bf_bridge_connector (tenant_id, platform_type, enabled);

CREATE TABLE IF NOT EXISTS bf_pay_order (
    id               BIGINT       NOT NULL PRIMARY KEY,
    tenant_id        BIGINT       NOT NULL DEFAULT 0,
    order_no         VARCHAR(64)  NOT NULL,
    channel_code     VARCHAR(32)  NOT NULL,
    product_title    VARCHAR(255) NOT NULL,
    amount_cents     BIGINT       NOT NULL,
    currency         VARCHAR(16)  NOT NULL DEFAULT 'CNY',
    order_type       VARCHAR(32)  NOT NULL DEFAULT 'ONE_TIME',
    status           VARCHAR(32)  NOT NULL DEFAULT 'PENDING',
    channel_trade_no VARCHAR(128)          DEFAULT '',
    paid_at          TIMESTAMP             DEFAULT NULL,
    remark           VARCHAR(512)          DEFAULT '',
    created_at       TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by       VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at       TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by       VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted          SMALLINT     NOT NULL DEFAULT 0,
    version          INT          NOT NULL DEFAULT 0
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_bf_pay_order_no ON bf_pay_order (order_no);
CREATE INDEX IF NOT EXISTS idx_bf_pay_order_status ON bf_pay_order (tenant_id, status, created_at);
CREATE INDEX IF NOT EXISTS idx_bf_pay_order_channel ON bf_pay_order (tenant_id, channel_code);

CREATE TABLE IF NOT EXISTS bf_pay_webhook_event (
    id                 BIGINT       NOT NULL PRIMARY KEY,
    tenant_id          BIGINT       NOT NULL DEFAULT 0,
    event_id           VARCHAR(128) NOT NULL,
    channel_code       VARCHAR(32)  NOT NULL,
    order_no           VARCHAR(64)  NOT NULL,
    signature_verified SMALLINT     NOT NULL DEFAULT 0,
    payload_json       TEXT         NOT NULL,
    processed_at       TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_bf_pay_webhook_event_id ON bf_pay_webhook_event (event_id);
CREATE INDEX IF NOT EXISTS idx_bf_pay_webhook_order ON bf_pay_webhook_event (tenant_id, order_no);

CREATE TABLE IF NOT EXISTS bf_social_binding (
    id                BIGINT       NOT NULL PRIMARY KEY,
    tenant_id         BIGINT       NOT NULL DEFAULT 0,
    user_id           BIGINT       NOT NULL,
    provider_code     VARCHAR(32)  NOT NULL,
    open_id           VARCHAR(128) NOT NULL,
    union_id          VARCHAR(128)          DEFAULT '',
    external_nickname VARCHAR(128)          DEFAULT '',
    bot_webhook_url   VARCHAR(512)          DEFAULT '',
    status            VARCHAR(32)  NOT NULL DEFAULT 'BOUND',
    created_at        TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by        VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at        TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by        VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted           SMALLINT     NOT NULL DEFAULT 0,
    version           INT          NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_bf_social_user_provider ON bf_social_binding (tenant_id, user_id, provider_code);
CREATE INDEX IF NOT EXISTS idx_bf_social_open_id ON bf_social_binding (tenant_id, provider_code, open_id);

CREATE TABLE IF NOT EXISTS bf_chatbi_datasource_policy (
    id              BIGINT        NOT NULL PRIMARY KEY,
    tenant_id       BIGINT        NOT NULL DEFAULT 0,
    table_name      VARCHAR(64)   NOT NULL,
    table_alias     VARCHAR(128)  NOT NULL,
    allowed_roles   VARCHAR(512)  NOT NULL DEFAULT '*',
    allowed_columns VARCHAR(1024) NOT NULL DEFAULT '*',
    denied_columns  VARCHAR(512)  NOT NULL DEFAULT '',
    description     VARCHAR(512)           DEFAULT '',
    enabled         SMALLINT      NOT NULL DEFAULT 1,
    created_at      TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by      VARCHAR(64)   NOT NULL DEFAULT 'system',
    updated_at      TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by      VARCHAR(64)   NOT NULL DEFAULT 'system',
    deleted         SMALLINT      NOT NULL DEFAULT 0,
    version         INT           NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_bf_chatbi_policy_table ON bf_chatbi_datasource_policy (tenant_id, table_name);
CREATE INDEX IF NOT EXISTS idx_bf_chatbi_policy_enabled ON bf_chatbi_datasource_policy (tenant_id, enabled);

CREATE TABLE IF NOT EXISTS bf_chatbi_query_log (
    id            BIGINT        NOT NULL PRIMARY KEY,
    tenant_id     BIGINT        NOT NULL DEFAULT 0,
    user_id       BIGINT                 DEFAULT NULL,
    username      VARCHAR(64)   NOT NULL DEFAULT '',
    question      VARCHAR(512)  NOT NULL DEFAULT '',
    generated_sql TEXT          NOT NULL,
    status        VARCHAR(32)   NOT NULL DEFAULT 'SUCCESS',
    row_count     INT           NOT NULL DEFAULT 0,
    latency_ms    BIGINT        NOT NULL DEFAULT 0,
    error_message VARCHAR(1024)          DEFAULT '',
    created_at    TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_bf_chatbi_log_created ON bf_chatbi_query_log (tenant_id, created_at);
CREATE INDEX IF NOT EXISTS idx_bf_chatbi_log_user ON bf_chatbi_query_log (tenant_id, user_id, created_at);
CREATE INDEX IF NOT EXISTS idx_bf_chatbi_log_status ON bf_chatbi_query_log (tenant_id, status);

CREATE TABLE IF NOT EXISTS bf_wf_process_def (
    id                     BIGINT        NOT NULL PRIMARY KEY,
    tenant_id              BIGINT        NOT NULL DEFAULT 0,
    process_code           VARCHAR(64)   NOT NULL,
    process_name           VARCHAR(128)  NOT NULL,
    approval_mode          VARCHAR(32)   NOT NULL DEFAULT 'OR_SIGN',
    approver_user_ids_json VARCHAR(1024) NOT NULL DEFAULT '[400]',
    description            VARCHAR(512)           DEFAULT '',
    status                 VARCHAR(32)   NOT NULL DEFAULT 'ACTIVE',
    created_at             TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by             VARCHAR(64)   NOT NULL DEFAULT 'system',
    updated_at             TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by             VARCHAR(64)   NOT NULL DEFAULT 'system',
    deleted                SMALLINT      NOT NULL DEFAULT 0,
    version                INT           NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_bf_wf_def_code ON bf_wf_process_def (tenant_id, process_code);
CREATE INDEX IF NOT EXISTS idx_bf_wf_def_status ON bf_wf_process_def (tenant_id, status);

CREATE TABLE IF NOT EXISTS bf_wf_instance (
    id                    BIGINT       NOT NULL PRIMARY KEY,
    tenant_id             BIGINT       NOT NULL DEFAULT 0,
    instance_no           VARCHAR(64)  NOT NULL,
    process_code          VARCHAR(64)  NOT NULL,
    title                 VARCHAR(255) NOT NULL,
    applicant_id          BIGINT       NOT NULL DEFAULT 0,
    applicant_name        VARCHAR(64)  NOT NULL DEFAULT '',
    business_type         VARCHAR(64)  NOT NULL DEFAULT 'GENERAL',
    business_payload_json TEXT         NOT NULL,
    status                VARCHAR(32)  NOT NULL DEFAULT 'PENDING',
    current_step          INT          NOT NULL DEFAULT 1,
    completed_at          TIMESTAMP             DEFAULT NULL,
    created_at            TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by            VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at            TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by            VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted               SMALLINT     NOT NULL DEFAULT 0,
    version               INT          NOT NULL DEFAULT 0
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_bf_wf_instance_no ON bf_wf_instance (instance_no);
CREATE INDEX IF NOT EXISTS idx_bf_wf_inst_status ON bf_wf_instance (tenant_id, status, created_at);
CREATE INDEX IF NOT EXISTS idx_bf_wf_inst_biz ON bf_wf_instance (tenant_id, business_type, created_at);

CREATE TABLE IF NOT EXISTS bf_wf_task (
    id            BIGINT       NOT NULL PRIMARY KEY,
    tenant_id     BIGINT       NOT NULL DEFAULT 0,
    instance_id   BIGINT       NOT NULL,
    assignee_id   BIGINT       NOT NULL,
    assignee_name VARCHAR(64)  NOT NULL DEFAULT '',
    decision      VARCHAR(32)  NOT NULL DEFAULT 'PENDING',
    comment       VARCHAR(512)          DEFAULT '',
    acted_at      TIMESTAMP             DEFAULT NULL,
    created_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by    VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by    VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted       SMALLINT     NOT NULL DEFAULT 0,
    version       INT          NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_bf_wf_task_instance ON bf_wf_task (tenant_id, instance_id);
CREATE INDEX IF NOT EXISTS idx_bf_wf_task_assignee ON bf_wf_task (tenant_id, assignee_id, decision);

-- Seed 3 Offline-Ready Demo AI Bridge Connectors (mock://)
INSERT INTO bf_bridge_connector (
    id, tenant_id, connector_code, connector_name, platform_type, endpoint_url,
    api_key_encrypted, app_id, enabled, timeout_seconds, remark
) VALUES
    (9501, 0, 'dify-support-flow', 'Dify 客服编排演示流', 'DIFY_WORKFLOW', 'mock://dify.local/v1',
     '', 'dify-app-support-01', 1, 30, '离线确定性仿真 Dify Workflow 连接器，出站前强制 PII 脱敏并写本地 AI 审计流'),
    (9502, 0, 'ragflow-enterprise-kb', 'RAGFlow 企业知识检索演示', 'RAGFLOW_RETRIEVER', 'mock://ragflow.local/api/v1',
     '', 'dataset-enterprise-kb', 1, 30, '离线确定性仿真 RAGFlow 知识库检索连接器，可直接替换真实 RAGFlow 地址与密钥'),
    (9503, 0, 'bailian-ops-assistant', '阿里云百炼运维助手演示', 'BAILIAN_APP', 'mock://dashscope.aliyuncs.com/api/v1',
     '', 'bailian-ops-app-01', 1, 30, '离线确定性仿真阿里云百炼应用连接器，支持无缝切换生产 DashScope AppId')
ON CONFLICT DO NOTHING;

-- Seed 4 Safe Authorized ChatBI Datasource Policies (never exposes bf_iam_user or encrypted credentials)
INSERT INTO bf_chatbi_datasource_policy (
    id, tenant_id, table_name, table_alias, allowed_roles, allowed_columns, denied_columns, description, enabled
) VALUES
    (9601, 0, 'bf_ai_usage_ledger', 'AI Token 用量账本', 'SUPER_ADMIN,DEPT_MANAGER,STAFF_MEMBER',
     'id,tenant_id,user_id,department_id,provider_code,model_name,prompt_tokens,completion_tokens,total_tokens,usage_date,created_at',
     '', '按模型、提供方、部门与日期统计平台 AI Token 消耗与调用次数', 1),
    (9602, 0, 'bf_iam_department', '组织部门架构表', 'SUPER_ADMIN,DEPT_MANAGER,STAFF_MEMBER',
     'id,tenant_id,parent_id,dept_code,dept_name,leader_name,sort_order,status,deleted,created_at',
     '', '企业多级部门组织架构清单（已隔离用户口令与手机号表）', 1),
    (9603, 0, 'bf_infra_job_execution', '定时任务执行历史', 'SUPER_ADMIN,DEPT_MANAGER',
     'id,tenant_id,job_id,job_code,status,duration_ms,output_message,executed_at',
     '', '集群分布式定时任务执行状态与耗时统计', 1),
    (9604, 0, 'bf_rag_knowledge_base', '权限知识库目录', 'SUPER_ADMIN,DEPT_MANAGER,STAFF_MEMBER',
     'id,tenant_id,kb_code,kb_name,description,department_id,visibility_scope,embedding_provider,document_count,chunk_count,status,deleted,created_at',
     'owner_user_id,allowed_roles', '企业知识库文档量与向量切片规模统计（屏蔽敏感权限配置列）', 1)
ON CONFLICT DO NOTHING;

-- Seed 2 Approval Workflow Process Definitions (OR_SIGN for AI HITL & AND_SIGN for Countersign)
INSERT INTO bf_wf_process_def (
    id, tenant_id, process_code, process_name, approval_mode, approver_user_ids_json, description, status
) VALUES
    (9701, 0, 'mcp-high-risk-approval', '高危 AI MCP 工具人工审批流', 'OR_SIGN', '[400]',
     '当 AI Agent 或用户触发高危写操作 MCP 工具时自动派生的人工介入（HITL）审批单，平台超管或签放行', 'ACTIVE'),
    (9702, 0, 'expense-countersign', '大额费用与采购双人会签流', 'AND_SIGN', '[400, 401]',
     '标准双人会签审批流（平台超管与研发主管须全部审批通过方可完结），支持转办与退回', 'ACTIVE')
ON CONFLICT DO NOTHING;

-- Seed Stage 8 Pluggable Business Modules Permissions & Sidebar Menus (390..400)
INSERT INTO bf_iam_permission (
    id, tenant_id, parent_id, perm_code, perm_name, perm_type, route_path, component_path, icon, sort_order, visible, status
) VALUES
    (390, 0, 0, 'plugin:root', '业务扩展插件', 'DIRECTORY', '/plugins', NULL, 'Plug', 50, 1, 'ACTIVE'),
    (391, 0, 390, 'plugin:aibridge:read', 'AI 生态桥接', 'MENU', '/plugins/ai-bridge', 'plugins/AiBridgeView', 'Plug', 1, 1, 'ACTIVE'),
    (392, 0, 391, 'plugin:aibridge:write', 'AI 桥接维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE'),
    (393, 0, 390, 'plugin:chatbi:read', 'ChatBI 安全问数', 'MENU', '/plugins/chatbi', 'plugins/ChatBiView', 'BarChart3', 2, 1, 'ACTIVE'),
    (394, 0, 393, 'plugin:chatbi:write', 'ChatBI 策略维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE'),
    (395, 0, 390, 'plugin:pay:read', '统一支付中心', 'MENU', '/plugins/pay', 'plugins/PayCenterView', 'CreditCard', 3, 1, 'ACTIVE'),
    (396, 0, 395, 'plugin:pay:write', '支付订单维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE'),
    (397, 0, 390, 'plugin:social:read', '企微钉钉 SSO', 'MENU', '/plugins/social', 'plugins/SocialSsoView', 'Share2', 4, 1, 'ACTIVE'),
    (398, 0, 397, 'plugin:social:write', '社交绑定维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE'),
    (399, 0, 390, 'plugin:workflow:read', '轻量审批与 HITL', 'MENU', '/plugins/workflow', 'plugins/ApprovalWorkflowView', 'CheckSquare', 5, 1, 'ACTIVE'),
    (400, 0, 399, 'plugin:workflow:write', '审批流程维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE')
ON CONFLICT DO NOTHING;

-- Grant plugin:root (390), plugin:chatbi:read (393), plugin:workflow:read (399) to DEPT_MANAGER (201) & STAFF_MEMBER (202)
INSERT INTO bf_iam_role_permission (id, tenant_id, role_id, permission_id)
VALUES (540, 0, 201, 390),
       (541, 0, 201, 393),
       (542, 0, 201, 399),
       (543, 0, 202, 390),
       (544, 0, 202, 393),
       (545, 0, 202, 399)
ON CONFLICT DO NOTHING;
