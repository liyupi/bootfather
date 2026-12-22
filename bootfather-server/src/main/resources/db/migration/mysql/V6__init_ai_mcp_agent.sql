-- BootFather Stage 6 Clean-Room Controlled Bidirectional MCP & Agent Workflow Checkpoint Schema (MySQL 8.x)

CREATE TABLE IF NOT EXISTS bf_ai_mcp_server (
    id                    BIGINT       NOT NULL PRIMARY KEY,
    tenant_id             BIGINT       NOT NULL DEFAULT 0,
    server_code           VARCHAR(64)  NOT NULL,
    server_name           VARCHAR(128) NOT NULL,
    endpoint_url          VARCHAR(512) NOT NULL,
    transport_type        VARCHAR(32)  NOT NULL DEFAULT 'HTTP_JSONRPC',
    auth_header_encrypted VARCHAR(512)          DEFAULT '',
    enabled               TINYINT      NOT NULL DEFAULT 1,
    timeout_seconds       INT          NOT NULL DEFAULT 30,
    max_steps             INT          NOT NULL DEFAULT 5,
    remark                VARCHAR(255)          DEFAULT '',
    created_at            DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by            VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at            DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    updated_by            VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted               TINYINT      NOT NULL DEFAULT 0,
    version               INT          NOT NULL DEFAULT 0,
    KEY idx_bf_ai_mcp_server_code (tenant_id, server_code),
    KEY idx_bf_ai_mcp_server_enabled (tenant_id, enabled)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather 外部 MCP Server 连接注册表';

CREATE TABLE IF NOT EXISTS bf_ai_workflow_def (
    id                    BIGINT       NOT NULL PRIMARY KEY,
    tenant_id             BIGINT       NOT NULL DEFAULT 0,
    workflow_code         VARCHAR(64)  NOT NULL,
    workflow_name         VARCHAR(128) NOT NULL,
    description           VARCHAR(512)          DEFAULT '',
    nodes_json            MEDIUMTEXT   NOT NULL,
    max_steps             INT          NOT NULL DEFAULT 10,
    default_provider_code VARCHAR(64)           DEFAULT '',
    status                VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    created_at            DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by            VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at            DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    updated_by            VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted               TINYINT      NOT NULL DEFAULT 0,
    version               INT          NOT NULL DEFAULT 0,
    KEY idx_bf_ai_wf_def_code (tenant_id, workflow_code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather Agent 状态图工作流定义表';

CREATE TABLE IF NOT EXISTS bf_ai_workflow_run (
    id                      BIGINT       NOT NULL PRIMARY KEY,
    tenant_id               BIGINT       NOT NULL DEFAULT 0,
    run_id                  VARCHAR(64)  NOT NULL,
    workflow_id             BIGINT       NOT NULL,
    workflow_code           VARCHAR(64)  NOT NULL,
    workflow_name           VARCHAR(128) NOT NULL DEFAULT '',
    engine_name             VARCHAR(64)  NOT NULL DEFAULT 'SPRING_AI_ALIBABA_GRAPH',
    status                  VARCHAR(32)  NOT NULL DEFAULT 'RUNNING',
    current_node_id         VARCHAR(64)           DEFAULT '',
    steps_executed          INT          NOT NULL DEFAULT 0,
    input_prompt            MEDIUMTEXT   NOT NULL,
    output_summary          MEDIUMTEXT   NOT NULL,
    final_state_json        MEDIUMTEXT   NOT NULL,
    provider_code           VARCHAR(64)           DEFAULT '',
    model_name              VARCHAR(128)          DEFAULT '',
    triggered_by_user_id    BIGINT       NOT NULL DEFAULT 0,
    triggered_by_username   VARCHAR(64)           DEFAULT '',
    department_id           BIGINT       NOT NULL DEFAULT 0,
    started_at              DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    completed_at            DATETIME              DEFAULT NULL,
    created_at              DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by              VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at              DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    updated_by              VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted                 TINYINT      NOT NULL DEFAULT 0,
    version                 INT          NOT NULL DEFAULT 0,
    KEY idx_bf_ai_wf_run_id (tenant_id, run_id),
    KEY idx_bf_ai_wf_run_wf (tenant_id, workflow_id, started_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather Agent 工作流运行实例表';

CREATE TABLE IF NOT EXISTS bf_ai_workflow_checkpoint (
    id                BIGINT        NOT NULL PRIMARY KEY,
    tenant_id         BIGINT        NOT NULL DEFAULT 0,
    run_id            VARCHAR(64)   NOT NULL,
    workflow_id       BIGINT        NOT NULL,
    step_index        INT           NOT NULL DEFAULT 0,
    node_id           VARCHAR(64)   NOT NULL,
    node_name         VARCHAR(128)  NOT NULL DEFAULT '',
    node_type         VARCHAR(32)   NOT NULL DEFAULT '',
    checkpoint_status VARCHAR(32)   NOT NULL DEFAULT 'COMPLETED',
    state_json        MEDIUMTEXT    NOT NULL,
    note              VARCHAR(1024)          DEFAULT '',
    created_at        DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_bf_ai_wf_cp_run_step (tenant_id, run_id, step_index)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather Agent 工作流持久化 Checkpoint 快照表（仅追加）';

-- Seed Demo Workflow 8001: enterprise-incident-triage
INSERT IGNORE INTO bf_ai_workflow_def (
    id, tenant_id, workflow_code, workflow_name, description, nodes_json, max_steps, default_provider_code, status
) VALUES (
    8001,
    0,
    'enterprise-incident-triage',
    '企业级事件研判与审批工作流',
    '标准四段式企业安全/业务事件处置图：护栏脱敏检查 -> 权限知识库检索增强 -> 人工合规审批 Checkpoint 暂停 -> 大模型综合研判报告',
    '[{"nodeId":"guard_check","nodeName":"安全护栏与脱敏检查","nodeType":"GUARD_CHECK","config":{},"interruptBefore":false},{"nodeId":"rag_enrich","nodeName":"权限知识库上下文增强","nodeType":"RAG_ENRICH","config":{"topK":3},"interruptBefore":false},{"nodeId":"human_review_gate","nodeName":"人工合规审批闸门","nodeType":"HUMAN_APPROVAL","config":{"approverRole":"SUPER_ADMIN"},"interruptBefore":true},{"nodeId":"final_report","nodeName":"大模型综合研判报告","nodeType":"LLM_SYNTHESIZE","config":{"systemPrompt":"你是企业级安全事件研判专家，请结合护栏检查结果、授权知识库上下文与人工审批意见输出结构化处置方案。"},"interruptBefore":false}]',
    10,
    '',
    'ACTIVE'
);

-- Seed MCP & Agent Workflow Permissions & Sidebar Menus (372..375 under ai:root=360)
INSERT IGNORE INTO bf_iam_permission (
    id, tenant_id, parent_id, perm_code, perm_name, perm_type, route_path, component_path, icon, sort_order, visible, status
) VALUES
    (372, 0, 360, 'ai:mcp:use', 'MCP 工具中心', 'MENU', '/ai/mcp', 'ai/AiMcpView', 'Wrench', 5, 1, 'ACTIVE'),
    (373, 0, 372, 'ai:mcp:manage', 'MCP 服务管理', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE'),
    (374, 0, 360, 'ai:workflow:read', 'Agent 工作流', 'MENU', '/ai/workflows', 'ai/AiWorkflowsView', 'GitBranch', 6, 1, 'ACTIVE'),
    (375, 0, 374, 'ai:workflow:write', '工作流编排', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE');

-- Grant ai:mcp:use (372) & ai:workflow:read (374) to DEPT_MANAGER (201) and STAFF_MEMBER (202)
INSERT IGNORE INTO bf_iam_role_permission (id, tenant_id, role_id, permission_id)
VALUES (526, 0, 201, 372),
       (527, 0, 201, 374),
       (528, 0, 202, 372),
       (529, 0, 202, 374);
