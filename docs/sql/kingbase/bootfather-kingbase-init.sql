-- ============================================================================
-- BootFather v1.2.0 — KingbaseES V8/V9 (人大金仓) Xinchuang Initialization Script (Consolidated V1..V14)
-- Mode: PostgreSQL-Compatible Mode (NO pgvector extension required)
-- Tables: 50 Clean-Room bf_* Enterprise & AI-Native Tables + Idempotent Seeds
-- RAG Vector Storage: Uses TEXT embedding_json (DatabaseVendor.KINGBASE JSON cosine branch)
-- Idempotency: Safe for repeated execution (IF NOT EXISTS + ON CONFLICT DO NOTHING)
-- ============================================================================


-- ----------------------------------------------------------------------------
-- Section 1: V1__init_framework_metadata.sql (KingbaseES)
-- ----------------------------------------------------------------------------

-- BootFather Stage 1 Framework Metadata Table (KingbaseES V8/V9)
CREATE TABLE IF NOT EXISTS bf_framework_metadata (
    id          BIGINT       NOT NULL PRIMARY KEY,
    tenant_id   BIGINT       NOT NULL DEFAULT 0,
    meta_key    VARCHAR(100) NOT NULL,
    meta_value  VARCHAR(500) NOT NULL,
    remark      VARCHAR(255)          DEFAULT '',
    created_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by  VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by  VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted     SMALLINT     NOT NULL DEFAULT 0,
    version     INT          NOT NULL DEFAULT 0
);
COMMENT ON TABLE bf_framework_metadata IS 'BootFather 平台运行元数据表';

CREATE UNIQUE INDEX IF NOT EXISTS uk_bf_framework_meta_key
    ON bf_framework_metadata (tenant_id, meta_key, deleted);

INSERT INTO bf_framework_metadata (id, tenant_id, meta_key, meta_value, remark)
VALUES (100001, 0, 'platform.spec.version', '1.0.0', 'BootFather OpenAPI 3.1 契约版本'),
       (100002, 0, 'platform.db.vendor', 'KINGBASE', '人大金仓 KingbaseES 信创国产数据库兼容模式')
ON CONFLICT (id) DO NOTHING;


-- ----------------------------------------------------------------------------
-- Section 2: V2__init_iam_system.sql (KingbaseES)
-- ----------------------------------------------------------------------------

-- BootFather Stage 2 Clean-Room IAM & Security Audit Schema (KingbaseES V8/V9)

CREATE TABLE IF NOT EXISTS bf_iam_department (
    id          BIGINT       NOT NULL PRIMARY KEY,
    tenant_id   BIGINT       NOT NULL DEFAULT 0,
    parent_id   BIGINT       NOT NULL DEFAULT 0,
    ancestors   VARCHAR(512) NOT NULL DEFAULT '0',
    dept_code   VARCHAR(64)  NOT NULL,
    dept_name   VARCHAR(128) NOT NULL,
    leader_name VARCHAR(64)           DEFAULT '',
    sort_order  INT          NOT NULL DEFAULT 0,
    status      VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    created_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by  VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by  VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted     SMALLINT     NOT NULL DEFAULT 0,
    version     INT          NOT NULL DEFAULT 0
);
COMMENT ON TABLE bf_iam_department IS 'BootFather 部门组织架构表';

CREATE INDEX IF NOT EXISTS idx_bf_iam_dept_parent ON bf_iam_department (tenant_id, parent_id);
CREATE INDEX IF NOT EXISTS idx_bf_iam_dept_code ON bf_iam_department (tenant_id, dept_code);

CREATE TABLE IF NOT EXISTS bf_iam_role (
    id          BIGINT       NOT NULL PRIMARY KEY,
    tenant_id   BIGINT       NOT NULL DEFAULT 0,
    role_code   VARCHAR(64)  NOT NULL,
    role_name   VARCHAR(128) NOT NULL,
    data_scope  VARCHAR(32)  NOT NULL DEFAULT 'SELF_ONLY',
    status      VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    description VARCHAR(255)          DEFAULT '',
    created_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by  VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by  VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted     SMALLINT     NOT NULL DEFAULT 0,
    version     INT          NOT NULL DEFAULT 0
);
COMMENT ON TABLE bf_iam_role IS 'BootFather 角色与数据权限表';

CREATE INDEX IF NOT EXISTS idx_bf_iam_role_code ON bf_iam_role (tenant_id, role_code);

CREATE TABLE IF NOT EXISTS bf_iam_permission (
    id             BIGINT       NOT NULL PRIMARY KEY,
    tenant_id      BIGINT       NOT NULL DEFAULT 0,
    parent_id      BIGINT       NOT NULL DEFAULT 0,
    perm_code      VARCHAR(128) NOT NULL,
    perm_name      VARCHAR(128) NOT NULL,
    perm_type      VARCHAR(32)  NOT NULL DEFAULT 'MENU',
    route_path     VARCHAR(255)          DEFAULT NULL,
    component_path VARCHAR(255)          DEFAULT NULL,
    icon           VARCHAR(64)           DEFAULT NULL,
    sort_order     INT          NOT NULL DEFAULT 0,
    visible        SMALLINT     NOT NULL DEFAULT 1,
    status         VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    created_at     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by     VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by     VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted        SMALLINT     NOT NULL DEFAULT 0,
    version        INT          NOT NULL DEFAULT 0
);
COMMENT ON TABLE bf_iam_permission IS 'BootFather 菜单与细粒度权限资源表';

CREATE INDEX IF NOT EXISTS idx_bf_iam_perm_parent ON bf_iam_permission (tenant_id, parent_id);
CREATE INDEX IF NOT EXISTS idx_bf_iam_perm_code ON bf_iam_permission (tenant_id, perm_code);

CREATE TABLE IF NOT EXISTS bf_iam_user (
    id              BIGINT       NOT NULL PRIMARY KEY,
    tenant_id       BIGINT       NOT NULL DEFAULT 0,
    username        VARCHAR(64)  NOT NULL,
    password_hash   VARCHAR(255) NOT NULL,
    display_name    VARCHAR(128) NOT NULL,
    email           VARCHAR(128)          DEFAULT NULL,
    phone_encrypted VARCHAR(255)          DEFAULT NULL,
    department_id   BIGINT                DEFAULT NULL,
    status          VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    created_at      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by      VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by      VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted         SMALLINT     NOT NULL DEFAULT 0,
    version         INT          NOT NULL DEFAULT 0
);
COMMENT ON TABLE bf_iam_user IS 'BootFather 平台用户账号表';

CREATE INDEX IF NOT EXISTS idx_bf_iam_user_username ON bf_iam_user (tenant_id, username);
CREATE INDEX IF NOT EXISTS idx_bf_iam_user_dept ON bf_iam_user (tenant_id, department_id);

CREATE TABLE IF NOT EXISTS bf_iam_user_role (
    id        BIGINT NOT NULL PRIMARY KEY,
    tenant_id BIGINT NOT NULL DEFAULT 0,
    user_id   BIGINT NOT NULL,
    role_id   BIGINT NOT NULL
);
COMMENT ON TABLE bf_iam_user_role IS 'BootFather 用户与角色关联表';

CREATE UNIQUE INDEX IF NOT EXISTS uk_bf_iam_user_role ON bf_iam_user_role (user_id, role_id);
CREATE INDEX IF NOT EXISTS idx_bf_iam_user_role_role ON bf_iam_user_role (role_id);

CREATE TABLE IF NOT EXISTS bf_iam_role_permission (
    id            BIGINT NOT NULL PRIMARY KEY,
    tenant_id     BIGINT NOT NULL DEFAULT 0,
    role_id       BIGINT NOT NULL,
    permission_id BIGINT NOT NULL
);
COMMENT ON TABLE bf_iam_role_permission IS 'BootFather 角色与权限关联表';

CREATE UNIQUE INDEX IF NOT EXISTS uk_bf_iam_role_perm ON bf_iam_role_permission (role_id, permission_id);
CREATE INDEX IF NOT EXISTS idx_bf_iam_role_perm_perm ON bf_iam_role_permission (permission_id);

CREATE TABLE IF NOT EXISTS bf_iam_audit_log (
    id            BIGINT       NOT NULL PRIMARY KEY,
    tenant_id     BIGINT       NOT NULL DEFAULT 0,
    operator_id   BIGINT                DEFAULT NULL,
    operator_name VARCHAR(64)           DEFAULT '',
    module        VARCHAR(64)  NOT NULL,
    action        VARCHAR(64)  NOT NULL,
    http_method   VARCHAR(16)  NOT NULL,
    request_path  VARCHAR(255) NOT NULL,
    client_ip     VARCHAR(64)           DEFAULT '',
    success       SMALLINT     NOT NULL DEFAULT 1,
    detail        VARCHAR(512)          DEFAULT '',
    created_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
COMMENT ON TABLE bf_iam_audit_log IS 'BootFather 等保不可篡改操作审计表';

CREATE INDEX IF NOT EXISTS idx_bf_iam_audit_created ON bf_iam_audit_log (tenant_id, created_at);

CREATE TABLE IF NOT EXISTS bf_iam_login_record (
    id          BIGINT       NOT NULL PRIMARY KEY,
    tenant_id   BIGINT       NOT NULL DEFAULT 0,
    username    VARCHAR(64)  NOT NULL,
    device_type VARCHAR(32)  NOT NULL DEFAULT 'WEB',
    client_ip   VARCHAR(64)           DEFAULT '',
    user_agent  VARCHAR(255)          DEFAULT '',
    success     SMALLINT     NOT NULL DEFAULT 1,
    message     VARCHAR(255)          DEFAULT '',
    created_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
COMMENT ON TABLE bf_iam_login_record IS 'BootFather 登录审计记录表';

CREATE INDEX IF NOT EXISTS idx_bf_iam_login_created ON bf_iam_login_record (tenant_id, created_at);
CREATE INDEX IF NOT EXISTS idx_bf_iam_login_user ON bf_iam_login_record (tenant_id, username);

-- Seed Departments
INSERT INTO bf_iam_department (id, tenant_id, parent_id, ancestors, dept_code, dept_name, leader_name, sort_order, status)
VALUES (100, 0, 0, '0', 'HQ', 'BootFather 总部', 'System Admin', 1, 'ACTIVE'),
       (101, 0, 100, '0,100', 'ENG', '研发工程中心', 'Engineering Lead', 2, 'ACTIVE'),
       (102, 0, 100, '0,100', 'FIN', '财务合规中心', 'Finance Lead', 3, 'ACTIVE')
ON CONFLICT DO NOTHING;

-- Seed Roles
INSERT INTO bf_iam_role (id, tenant_id, role_code, role_name, data_scope, status, description)
VALUES (200, 0, 'SUPER_ADMIN', '超级管理员', 'ALL', 'ACTIVE', '拥有全平台治理权限与全量行级数据范围'),
       (201, 0, 'DEPT_MANAGER', '部门主管', 'DEPT_AND_CHILDREN', 'ACTIVE', '可查看本部门及下级子部门数据与安全审计'),
       (202, 0, 'STAFF_MEMBER', '普通成员', 'SELF_ONLY', 'ACTIVE', '仅限查看本人基础档案数据')
ON CONFLICT DO NOTHING;

-- Seed Permissions / Menus
INSERT INTO bf_iam_permission (id, tenant_id, parent_id, perm_code, perm_name, perm_type, route_path, component_path, icon, sort_order, visible, status)
VALUES (300, 0, 0, 'iam:system', '系统管理', 'DIRECTORY', '/system', NULL, 'Settings', 10, 1, 'ACTIVE'),
       (301, 0, 300, 'iam:user:read', '用户管理', 'MENU', '/system/users', 'system/UsersView', 'Users', 1, 1, 'ACTIVE'),
       (302, 0, 300, 'iam:role:read', '角色管理', 'MENU', '/system/roles', 'system/RolesView', 'Shield', 2, 1, 'ACTIVE'),
       (303, 0, 300, 'iam:menu:read', '菜单权限', 'MENU', '/system/menus', 'system/MenusView', 'Menu', 3, 1, 'ACTIVE'),
       (304, 0, 300, 'iam:dept:read', '部门组织', 'MENU', '/system/departments', 'system/DepartmentsView', 'Building2', 4, 1, 'ACTIVE'),
       (305, 0, 300, 'iam:audit:read', '安全审计', 'MENU', '/system/audits', 'system/AuditsView', 'FileClock', 5, 1, 'ACTIVE'),
       (311, 0, 301, 'iam:user:write', '用户维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE'),
       (312, 0, 302, 'iam:role:write', '角色维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE'),
       (313, 0, 303, 'iam:menu:write', '菜单维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE'),
       (314, 0, 304, 'iam:dept:write', '部门维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE'),
       (315, 0, 305, 'iam:session:view', '查看会话', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE'),
       (316, 0, 305, 'iam:session:kick', '踢出下线', 'BUTTON', NULL, NULL, NULL, 2, 0, 'ACTIVE')
ON CONFLICT DO NOTHING;

-- Seed Role-Permission Bindings (SUPER_ADMIN automatically inherits all active permissions)
INSERT INTO bf_iam_role_permission (id, tenant_id, role_id, permission_id)
VALUES (501, 0, 201, 300),
       (502, 0, 201, 301),
       (503, 0, 201, 304),
       (504, 0, 201, 305),
       (505, 0, 202, 300),
       (506, 0, 202, 301)
ON CONFLICT DO NOTHING;

-- Seed Users (bootstrap placeholders replaced with per-instance salted SM3 hashes on startup)
INSERT INTO bf_iam_user (id, tenant_id, username, password_hash, display_name, email, phone_encrypted, department_id, status)
VALUES (400, 0, 'admin', '__BOOTSTRAP_ADMIN__', '平台超级管理员', 'admin@bootfather.com', NULL, 100, 'ACTIVE'),
       (401, 0, 'eng_lead', '__BOOTSTRAP_LEAD__', '研发工程主管', 'eng_lead@bootfather.com', NULL, 101, 'ACTIVE'),
       (402, 0, 'fin_staff', '__BOOTSTRAP_STAFF__', '财务合规专员', 'fin_staff@bootfather.com', NULL, 102, 'ACTIVE')
ON CONFLICT DO NOTHING;

-- Seed User-Role Bindings
INSERT INTO bf_iam_user_role (id, tenant_id, user_id, role_id)
VALUES (601, 0, 400, 200),
       (602, 0, 401, 201),
       (603, 0, 402, 202)
ON CONFLICT DO NOTHING;


-- ----------------------------------------------------------------------------
-- Section 3: V3__init_tenant_infra.sql (KingbaseES)
-- ----------------------------------------------------------------------------

-- BootFather Stage 3 Clean-Room Multi-Tenant & Foundation Infra Schema (KingbaseES V8/V9)

CREATE TABLE IF NOT EXISTS bf_tenant_account (
    id            BIGINT       NOT NULL PRIMARY KEY,
    tenant_code   VARCHAR(64)  NOT NULL,
    tenant_name   VARCHAR(128) NOT NULL,
    contact_name  VARCHAR(64)           DEFAULT '',
    contact_phone VARCHAR(32)           DEFAULT '',
    status        VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    package_tier  VARCHAR(32)  NOT NULL DEFAULT 'STANDARD',
    max_users     INT          NOT NULL DEFAULT 50,
    expire_at     TIMESTAMP             DEFAULT NULL,
    created_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by    VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by    VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted       SMALLINT     NOT NULL DEFAULT 0,
    version       INT          NOT NULL DEFAULT 0
);
COMMENT ON TABLE bf_tenant_account IS 'BootFather 多租户主档表';

CREATE INDEX IF NOT EXISTS idx_bf_tenant_code ON bf_tenant_account (tenant_code);
CREATE INDEX IF NOT EXISTS idx_bf_tenant_status ON bf_tenant_account (status);

CREATE TABLE IF NOT EXISTS bf_infra_dict_type (
    id         BIGINT       NOT NULL PRIMARY KEY,
    tenant_id  BIGINT       NOT NULL DEFAULT 0,
    dict_code  VARCHAR(64)  NOT NULL,
    dict_name  VARCHAR(128) NOT NULL,
    status     VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    remark     VARCHAR(255)          DEFAULT '',
    created_at TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted    SMALLINT     NOT NULL DEFAULT 0,
    version    INT          NOT NULL DEFAULT 0
);
COMMENT ON TABLE bf_infra_dict_type IS 'BootFather 数据字典类型表';

CREATE INDEX IF NOT EXISTS idx_bf_infra_dict_type_code ON bf_infra_dict_type (tenant_id, dict_code);

CREATE TABLE IF NOT EXISTS bf_infra_dict_item (
    id         BIGINT       NOT NULL PRIMARY KEY,
    tenant_id  BIGINT       NOT NULL DEFAULT 0,
    dict_code  VARCHAR(64)  NOT NULL,
    item_label VARCHAR(128) NOT NULL,
    item_value VARCHAR(128) NOT NULL,
    css_tag    VARCHAR(32)           DEFAULT 'info',
    sort_order INT          NOT NULL DEFAULT 0,
    status     VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    remark     VARCHAR(255)          DEFAULT '',
    created_at TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted    SMALLINT     NOT NULL DEFAULT 0,
    version    INT          NOT NULL DEFAULT 0
);
COMMENT ON TABLE bf_infra_dict_item IS 'BootFather 数据字典明细项表';

CREATE INDEX IF NOT EXISTS idx_bf_infra_dict_item_code ON bf_infra_dict_item (tenant_id, dict_code, sort_order);

CREATE TABLE IF NOT EXISTS bf_infra_param (
    id          BIGINT        NOT NULL PRIMARY KEY,
    tenant_id   BIGINT        NOT NULL DEFAULT 0,
    param_key   VARCHAR(128)  NOT NULL,
    param_name  VARCHAR(128)  NOT NULL,
    param_value VARCHAR(1024) NOT NULL DEFAULT '',
    category    VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM',
    built_in    SMALLINT      NOT NULL DEFAULT 0,
    remark      VARCHAR(255)           DEFAULT '',
    created_at  TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by  VARCHAR(64)   NOT NULL DEFAULT 'system',
    updated_at  TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by  VARCHAR(64)   NOT NULL DEFAULT 'system',
    deleted     SMALLINT      NOT NULL DEFAULT 0,
    version     INT           NOT NULL DEFAULT 0
);
COMMENT ON TABLE bf_infra_param IS 'BootFather 系统动态参数配置表';

CREATE INDEX IF NOT EXISTS idx_bf_infra_param_key ON bf_infra_param (tenant_id, param_key);
CREATE INDEX IF NOT EXISTS idx_bf_infra_param_cat ON bf_infra_param (tenant_id, category);

CREATE TABLE IF NOT EXISTS bf_infra_file_record (
    id               BIGINT       NOT NULL PRIMARY KEY,
    tenant_id        BIGINT       NOT NULL DEFAULT 0,
    original_name    VARCHAR(255) NOT NULL,
    object_key       VARCHAR(512) NOT NULL,
    storage_provider VARCHAR(80)  NOT NULL DEFAULT 'local',
    content_type     VARCHAR(128)          DEFAULT 'application/octet-stream',
    file_size        BIGINT       NOT NULL DEFAULT 0,
    sha256           VARCHAR(64)           DEFAULT '',
    created_at       TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by       VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at       TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by       VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted          SMALLINT     NOT NULL DEFAULT 0,
    version          INT          NOT NULL DEFAULT 0
);
COMMENT ON TABLE bf_infra_file_record IS 'BootFather 对象存储文件元数据表';

CREATE INDEX IF NOT EXISTS idx_bf_infra_file_created ON bf_infra_file_record (tenant_id, created_at);

CREATE TABLE IF NOT EXISTS bf_infra_notice (
    id             BIGINT       NOT NULL PRIMARY KEY,
    tenant_id      BIGINT       NOT NULL DEFAULT 0,
    title          VARCHAR(255) NOT NULL,
    content        TEXT         NOT NULL,
    notice_type    VARCHAR(32)  NOT NULL DEFAULT 'ANNOUNCEMENT',
    publish_status VARCHAR(32)  NOT NULL DEFAULT 'DRAFT',
    published_at   TIMESTAMP             DEFAULT NULL,
    created_at     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by     VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by     VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted        SMALLINT     NOT NULL DEFAULT 0,
    version        INT          NOT NULL DEFAULT 0
);
COMMENT ON TABLE bf_infra_notice IS 'BootFather 平台通知公告表';

CREATE INDEX IF NOT EXISTS idx_bf_infra_notice_status ON bf_infra_notice (tenant_id, publish_status, created_at);

CREATE TABLE IF NOT EXISTS bf_infra_job_definition (
    id              BIGINT       NOT NULL PRIMARY KEY,
    tenant_id       BIGINT       NOT NULL DEFAULT 0,
    job_code        VARCHAR(64)  NOT NULL,
    job_name        VARCHAR(128) NOT NULL,
    handler_code    VARCHAR(128) NOT NULL,
    cron_expression VARCHAR(64)  NOT NULL,
    job_params      VARCHAR(512)          DEFAULT '',
    status          VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    created_at      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by      VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by      VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted         SMALLINT     NOT NULL DEFAULT 0,
    version         INT          NOT NULL DEFAULT 0
);
COMMENT ON TABLE bf_infra_job_definition IS 'BootFather 分布式定时任务定义表';

CREATE INDEX IF NOT EXISTS idx_bf_infra_job_code ON bf_infra_job_definition (tenant_id, job_code);

CREATE TABLE IF NOT EXISTS bf_infra_job_execution (
    id             BIGINT        NOT NULL PRIMARY KEY,
    tenant_id      BIGINT        NOT NULL DEFAULT 0,
    job_id         BIGINT        NOT NULL,
    job_code       VARCHAR(64)   NOT NULL,
    status         VARCHAR(32)   NOT NULL DEFAULT 'SUCCESS',
    duration_ms    BIGINT        NOT NULL DEFAULT 0,
    output_message VARCHAR(1024)          DEFAULT '',
    executed_at    TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP
);
COMMENT ON TABLE bf_infra_job_execution IS 'BootFather 定时任务执行历史记录表';

CREATE INDEX IF NOT EXISTS idx_bf_infra_job_exec ON bf_infra_job_execution (tenant_id, job_id, executed_at);

-- Seed Tenants (0=Platform Default, 1001=ACME, 1002=GLOBEX)
INSERT INTO bf_tenant_account (id, tenant_code, tenant_name, contact_name, contact_phone, status, package_tier, max_users, expire_at)
VALUES (0, 'PLATFORM', '平台默认租户', 'System Admin', '13800000000', 'ACTIVE', 'ENTERPRISE', 9999, NULL),
       (1001, 'ACME', '星火科技租户', '张明', '13800131001', 'ACTIVE', 'PRO', 200, '2028-12-31 23:59:59'),
       (1002, 'GLOBEX', '远景制造租户', '李华', '13800131002', 'ACTIVE', 'STANDARD', 100, '2028-12-31 23:59:59')
ON CONFLICT DO NOTHING;

-- Seed Dict Types & Items
INSERT INTO bf_infra_dict_type (id, tenant_id, dict_code, dict_name, status, remark)
VALUES (700, 0, 'common_status', '通用启停状态', 'ACTIVE', '平台标准启用与停用状态字典'),
       (701, 0, 'notice_type', '通知公告类型', 'ACTIVE', '平台通知、维护与告警分类')
ON CONFLICT DO NOTHING;

INSERT INTO bf_infra_dict_item (id, tenant_id, dict_code, item_label, item_value, css_tag, sort_order, status, remark)
VALUES (710, 0, 'common_status', '启用', 'ACTIVE', 'success', 1, 'ACTIVE', '正常运行态'),
       (711, 0, 'common_status', '停用', 'DISABLED', 'danger', 2, 'ACTIVE', '已停用状态'),
       (712, 0, 'notice_type', '系统公告', 'ANNOUNCEMENT', 'primary', 1, 'ACTIVE', '版本发布与日常通知'),
       (713, 0, 'notice_type', '维护通知', 'MAINTENANCE', 'warning', 2, 'ACTIVE', '计划停机或升级窗口'),
       (714, 0, 'notice_type', '安全告警', 'ALERT', 'danger', 3, 'ACTIVE', '等保安全与紧急提醒')
ON CONFLICT DO NOTHING;

-- Seed Initial Parameters
INSERT INTO bf_infra_param (id, tenant_id, param_key, param_name, param_value, category, built_in, remark)
VALUES (720, 0, 'site.welcome', '平台欢迎语', '欢迎使用 BootFather AI 应用开发底座', 'PLATFORM', 1, '控制台默认欢迎文案'),
       (721, 0, 'ai.default.temperature', '默认模型温度系数', '0.7', 'AI', 1, 'AI 对话默认采样温度')
ON CONFLICT DO NOTHING;

-- Seed Published Notice
INSERT INTO bf_infra_notice (id, tenant_id, title, content, notice_type, publish_status, published_at)
VALUES (730, 0, 'BootFather v0.3.0 多租户与基础研发设施上线',
        '平台已正式启用可开关多租户隔离、数据字典、系统参数（支持 FastExcel 导入导出）、对象存储抽象缝隙与集群安全定时任务。',
        'ANNOUNCEMENT', 'PUBLISHED', CURRENT_TIMESTAMP)
ON CONFLICT DO NOTHING;

-- Seed Built-in Scheduled Job
INSERT INTO bf_infra_job_definition (id, tenant_id, job_code, job_name, handler_code, cron_expression, job_params, status)
VALUES (740, 0, 'system.health.digest', '平台健康巡检摘要', 'system.health.digest', '0 0/30 * * * ?', '{"includeMemory":true}', 'ACTIVE')
ON CONFLICT DO NOTHING;

-- Seed Permissions & Sidebar Menus (330..346, sort_order=20 after iam:system=10)
INSERT INTO bf_iam_permission (id, tenant_id, parent_id, perm_code, perm_name, perm_type, route_path, component_path, icon, sort_order, visible, status)
VALUES (330, 0, 0, 'infra:root', '平台治理与设施', 'DIRECTORY', '/infra', NULL, 'Sliders', 20, 1, 'ACTIVE'),
       (331, 0, 330, 'tenant:manage:read', '租户管理', 'MENU', '/tenants', 'infra/TenantsView', 'Building', 1, 1, 'ACTIVE'),
       (332, 0, 330, 'infra:dict:read', '数据字典', 'MENU', '/infra/dicts', 'infra/DictsView', 'BookOpen', 2, 1, 'ACTIVE'),
       (333, 0, 330, 'infra:param:read', '系统参数', 'MENU', '/infra/params', 'infra/ParamsView', 'SlidersHorizontal', 3, 1, 'ACTIVE'),
       (334, 0, 330, 'infra:file:read', '文件存储', 'MENU', '/infra/files', 'infra/FilesView', 'FolderOpen', 4, 1, 'ACTIVE'),
       (335, 0, 330, 'infra:notice:read', '通知公告', 'MENU', '/infra/notices', 'infra/NoticesView', 'Bell', 5, 1, 'ACTIVE'),
       (336, 0, 330, 'infra:job:read', '定时任务', 'MENU', '/infra/jobs', 'infra/JobsView', 'Clock', 6, 1, 'ACTIVE'),
       (341, 0, 331, 'tenant:manage:write', '租户维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE'),
       (342, 0, 332, 'infra:dict:write', '字典维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE'),
       (343, 0, 333, 'infra:param:write', '参数维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE'),
       (344, 0, 334, 'infra:file:write', '文件维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE'),
       (345, 0, 335, 'infra:notice:write', '公告维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE'),
       (346, 0, 336, 'infra:job:write', '任务维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE')
ON CONFLICT DO NOTHING;


-- ----------------------------------------------------------------------------
-- Section 4: V4__init_ai_gateway.sql (KingbaseES)
-- ----------------------------------------------------------------------------

-- BootFather Stage 4 Clean-Room AI Gateway, Guardrails & Event Audit Schema (KingbaseES V8/V9)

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
    enabled           SMALLINT     NOT NULL DEFAULT 1,
    timeout_seconds   INT          NOT NULL DEFAULT 60,
    remark            VARCHAR(255)          DEFAULT '',
    created_at        TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by        VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at        TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by        VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted           SMALLINT     NOT NULL DEFAULT 0,
    version           INT          NOT NULL DEFAULT 0
);
COMMENT ON TABLE bf_ai_provider IS 'BootFather AI 大模型提供方与路由配置表';

CREATE INDEX IF NOT EXISTS idx_bf_ai_provider_code ON bf_ai_provider (tenant_id, provider_code);
CREATE INDEX IF NOT EXISTS idx_bf_ai_provider_route ON bf_ai_provider (tenant_id, enabled, priority);

CREATE TABLE IF NOT EXISTS bf_ai_conversation (
    id            BIGINT       NOT NULL PRIMARY KEY,
    tenant_id     BIGINT       NOT NULL DEFAULT 0,
    user_id       BIGINT       NOT NULL,
    department_id BIGINT       NOT NULL DEFAULT 0,
    title         VARCHAR(255) NOT NULL DEFAULT '新建对话',
    provider_code VARCHAR(64)           DEFAULT '',
    model_name    VARCHAR(128)          DEFAULT '',
    message_count INT          NOT NULL DEFAULT 0,
    created_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by    VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by    VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted       SMALLINT     NOT NULL DEFAULT 0,
    version       INT          NOT NULL DEFAULT 0
);
COMMENT ON TABLE bf_ai_conversation IS 'BootFather AI 多轮对话会话表';

CREATE INDEX IF NOT EXISTS idx_bf_ai_conv_user ON bf_ai_conversation (tenant_id, user_id, updated_at);

CREATE TABLE IF NOT EXISTS bf_ai_message (
    id                 BIGINT       NOT NULL PRIMARY KEY,
    tenant_id          BIGINT       NOT NULL DEFAULT 0,
    conversation_id    BIGINT       NOT NULL,
    role               VARCHAR(32)  NOT NULL,
    content            TEXT         NOT NULL,
    provider_code      VARCHAR(64)           DEFAULT '',
    model_name         VARCHAR(128)          DEFAULT '',
    prompt_tokens      INT          NOT NULL DEFAULT 0,
    completion_tokens  INT          NOT NULL DEFAULT 0,
    pii_redacted_count INT          NOT NULL DEFAULT 0,
    created_at         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
COMMENT ON TABLE bf_ai_message IS 'BootFather AI 对话消息明细表（仅追加）';

CREATE INDEX IF NOT EXISTS idx_bf_ai_msg_conv ON bf_ai_message (tenant_id, conversation_id, created_at);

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
    sanitized_input    TEXT          NOT NULL,
    model_output       TEXT          NOT NULL,
    guard_summary      VARCHAR(512)           DEFAULT '',
    pii_redacted_count INT           NOT NULL DEFAULT 0,
    prompt_tokens      INT           NOT NULL DEFAULT 0,
    completion_tokens  INT           NOT NULL DEFAULT 0,
    total_tokens       INT           NOT NULL DEFAULT 0,
    latency_ms         BIGINT        NOT NULL DEFAULT 0,
    status             VARCHAR(32)   NOT NULL DEFAULT 'SUCCESS',
    error_message      VARCHAR(1024)          DEFAULT '',
    fallback_used      SMALLINT      NOT NULL DEFAULT 0,
    created_at         TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP
);
COMMENT ON TABLE bf_ai_event_log IS 'BootFather 不可篡改 AI 事件流审计表（Model-Visible <=> Logged）';

CREATE INDEX IF NOT EXISTS idx_bf_ai_event_created ON bf_ai_event_log (tenant_id, created_at);
CREATE INDEX IF NOT EXISTS idx_bf_ai_event_user ON bf_ai_event_log (tenant_id, user_id, created_at);
CREATE INDEX IF NOT EXISTS idx_bf_ai_event_status ON bf_ai_event_log (tenant_id, status);

CREATE TABLE IF NOT EXISTS bf_ai_quota_policy (
    id                  BIGINT       NOT NULL PRIMARY KEY,
    tenant_id           BIGINT       NOT NULL DEFAULT 0,
    department_id       BIGINT       NOT NULL DEFAULT 0,
    daily_token_limit   BIGINT       NOT NULL DEFAULT 500000,
    monthly_token_limit BIGINT       NOT NULL DEFAULT 10000000,
    enabled             SMALLINT     NOT NULL DEFAULT 1,
    remark              VARCHAR(255)          DEFAULT '',
    created_at          TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by          VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at          TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by          VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted             SMALLINT     NOT NULL DEFAULT 0,
    version             INT          NOT NULL DEFAULT 0
);
COMMENT ON TABLE bf_ai_quota_policy IS 'BootFather 部门与租户 AI Token 配额策略表';

CREATE INDEX IF NOT EXISTS idx_bf_ai_quota_dept ON bf_ai_quota_policy (tenant_id, department_id);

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
    created_at        TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
COMMENT ON TABLE bf_ai_usage_ledger IS 'BootFather AI Token 用量核算账本表';

CREATE INDEX IF NOT EXISTS idx_bf_ai_usage_date_dept ON bf_ai_usage_ledger (tenant_id, usage_date, department_id);
CREATE INDEX IF NOT EXISTS idx_bf_ai_usage_model ON bf_ai_usage_ledger (tenant_id, provider_code, model_name);

-- Seed Model Providers (offline-mock enabled by default for zero-key out-of-the-box experience)
INSERT INTO bf_ai_provider (id, tenant_id, provider_code, provider_name, provider_type, base_url, api_key_encrypted, default_model, priority, enabled, timeout_seconds, remark)
VALUES (800, 0, 'offline-mock', '离线安全演示模型（零外呼）', 'OFFLINE_MOCK', 'local://offline-mock', '', 'bootfather-offline-v1', 100, 1, 30, '内置零外呼确定性演示模型，无 API Key 即可验证护栏、SSE 与事件审计'),
       (801, 0, 'deepseek-chat', 'DeepSeek 官方模型', 'DEEPSEEK', 'https://api.deepseek.com', '', 'deepseek-chat', 10, 0, 60, 'DeepSeek-V3/R1 官方接口，填入密钥后启用'),
       (802, 0, 'dashscope-qwen', '阿里云百炼通义千问', 'DASHSCOPE', 'https://dashscope.aliyuncs.com', '', 'qwen-plus', 20, 0, 60, 'Spring AI Alibaba DashScope 原生适配，填入密钥后启用'),
       (803, 0, 'volcengine-doubao', '火山方舟豆包大模型', 'VOLCENGINE', 'https://ark.cn-beijing.volces.com/api/v3', '', 'doubao-1-5-pro-32k', 30, 0, 60, 'OpenAI 兼容协议直连火山方舟 Ark 接入点'),
       (804, 0, 'ollama-local', 'Ollama 本地私有化模型', 'OLLAMA', 'http://127.0.0.1:11434', '', 'qwen2.5:7b', 40, 0, 120, '局域网私有部署 Ollama，无需公网出站')
ON CONFLICT DO NOTHING;

-- Seed Default Tenant Global Quota Policy
INSERT INTO bf_ai_quota_policy (id, tenant_id, department_id, daily_token_limit, monthly_token_limit, enabled, remark)
VALUES (810, 0, 0, 500000, 10000000, 1, '默认租户全局 AI Token 日/月配额策略')
ON CONFLICT DO NOTHING;

-- Seed AI Governance Permissions & Sidebar Menus (360..366)
INSERT INTO bf_iam_permission (id, tenant_id, parent_id, perm_code, perm_name, perm_type, route_path, component_path, icon, sort_order, visible, status)
VALUES (360, 0, 0, 'ai:root', 'AI 治理中台', 'DIRECTORY', '/ai', NULL, 'Bot', 30, 1, 'ACTIVE'),
       (361, 0, 360, 'ai:chat:use', 'AI 对话工作台', 'MENU', '/ai/chat', 'ai/AiChatView', 'MessageSquare', 1, 1, 'ACTIVE'),
       (362, 0, 360, 'ai:provider:read', '模型网关与路由', 'MENU', '/ai/models', 'ai/AiModelsView', 'Cpu', 2, 1, 'ACTIVE'),
       (363, 0, 360, 'ai:audit:read', 'AI 审计与配额', 'MENU', '/ai/governance', 'ai/AiGovernanceView', 'ShieldAlert', 3, 1, 'ACTIVE'),
       (364, 0, 362, 'ai:provider:write', '模型配置维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE'),
       (365, 0, 363, 'ai:quota:read', '配额策略查看', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE'),
       (366, 0, 363, 'ai:quota:write', '配额策略维护', 'BUTTON', NULL, NULL, NULL, 2, 0, 'ACTIVE')
ON CONFLICT DO NOTHING;

-- Grant AI Chat Workspace access to DEPT_MANAGER (201) and STAFF_MEMBER (202)
INSERT INTO bf_iam_role_permission (id, tenant_id, role_id, permission_id)
VALUES (520, 0, 201, 360),
       (521, 0, 201, 361),
       (522, 0, 202, 360),
       (523, 0, 202, 361)
ON CONFLICT DO NOTHING;


-- ----------------------------------------------------------------------------
-- Section 5: V5__init_ai_rag.sql (KingbaseES)
-- ----------------------------------------------------------------------------

-- BootFather Stage 5 Clean-Room Permission-Aware AI RAG Schema (KingbaseES V8/V9)
CREATE TABLE IF NOT EXISTS bf_rag_knowledge_base (
    id                   BIGINT       NOT NULL PRIMARY KEY,
    tenant_id            BIGINT       NOT NULL DEFAULT 0,
    kb_code              VARCHAR(64)  NOT NULL,
    kb_name              VARCHAR(128) NOT NULL,
    description          VARCHAR(512)          DEFAULT '',
    department_id        BIGINT       NOT NULL DEFAULT 0,
    visibility_scope     VARCHAR(32)  NOT NULL DEFAULT 'DEPARTMENT',
    allowed_roles        VARCHAR(512)          DEFAULT '',
    owner_user_id        BIGINT       NOT NULL DEFAULT 0,
    embedding_provider   VARCHAR(64)  NOT NULL DEFAULT 'deterministic-hash-256',
    embedding_dimensions INT          NOT NULL DEFAULT 256,
    chunk_size           INT          NOT NULL DEFAULT 500,
    chunk_overlap        INT          NOT NULL DEFAULT 80,
    document_count       INT          NOT NULL DEFAULT 0,
    chunk_count          INT          NOT NULL DEFAULT 0,
    status               VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    created_at           TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by           VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at           TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by           VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted              SMALLINT     NOT NULL DEFAULT 0,
    version              INT          NOT NULL DEFAULT 0
);
COMMENT ON TABLE bf_rag_knowledge_base IS 'BootFather 权限感知 RAG 知识库定义表';

CREATE INDEX IF NOT EXISTS idx_bf_rag_kb_code ON bf_rag_knowledge_base (tenant_id, kb_code);
CREATE INDEX IF NOT EXISTS idx_bf_rag_kb_scope ON bf_rag_knowledge_base (tenant_id, visibility_scope, department_id);

CREATE TABLE IF NOT EXISTS bf_rag_document (
    id                BIGINT       NOT NULL PRIMARY KEY,
    tenant_id         BIGINT       NOT NULL DEFAULT 0,
    kb_id             BIGINT       NOT NULL,
    title             VARCHAR(255) NOT NULL,
    source_type       VARCHAR(32)  NOT NULL DEFAULT 'TEXT',
    original_filename VARCHAR(255)          DEFAULT '',
    content_type      VARCHAR(128)          DEFAULT 'text/plain',
    file_size         BIGINT       NOT NULL DEFAULT 0,
    content_sha256    VARCHAR(64)           DEFAULT '',
    department_id     BIGINT       NOT NULL DEFAULT 0,
    visibility_scope  VARCHAR(32)  NOT NULL DEFAULT 'DEPARTMENT',
    allowed_roles     VARCHAR(512)          DEFAULT '',
    owner_user_id     BIGINT       NOT NULL DEFAULT 0,
    chunk_count       INT          NOT NULL DEFAULT 0,
    char_count        INT          NOT NULL DEFAULT 0,
    index_status      VARCHAR(32)  NOT NULL DEFAULT 'INDEXED',
    error_message     VARCHAR(512)          DEFAULT '',
    created_at        TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by        VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at        TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by        VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted           SMALLINT     NOT NULL DEFAULT 0,
    version           INT          NOT NULL DEFAULT 0
);
COMMENT ON TABLE bf_rag_document IS 'BootFather 权限感知 RAG 知识库文档表';

CREATE INDEX IF NOT EXISTS idx_bf_rag_doc_kb ON bf_rag_document (tenant_id, kb_id, deleted);
CREATE INDEX IF NOT EXISTS idx_bf_rag_doc_scope ON bf_rag_document (tenant_id, visibility_scope, department_id);

CREATE TABLE IF NOT EXISTS bf_rag_chunk (
    id               BIGINT       NOT NULL PRIMARY KEY,
    tenant_id        BIGINT       NOT NULL DEFAULT 0,
    kb_id            BIGINT       NOT NULL,
    document_id      BIGINT       NOT NULL,
    document_title   VARCHAR(255) NOT NULL DEFAULT '',
    chunk_index      INT          NOT NULL DEFAULT 0,
    content          TEXT         NOT NULL,
    token_count      INT          NOT NULL DEFAULT 0,
    department_id    BIGINT       NOT NULL DEFAULT 0,
    visibility_scope VARCHAR(32)  NOT NULL DEFAULT 'DEPARTMENT',
    allowed_roles    VARCHAR(512)          DEFAULT '',
    owner_user_id    BIGINT       NOT NULL DEFAULT 0,
    embedding_json   TEXT         NOT NULL,
    deleted          SMALLINT     NOT NULL DEFAULT 0,
    created_at       TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
COMMENT ON TABLE bf_rag_chunk IS 'BootFather 权限感知 RAG 向量切片表（KingbaseES 兼容模式）';

CREATE INDEX IF NOT EXISTS idx_bf_rag_chunk_kb_scope
    ON bf_rag_chunk (tenant_id, deleted, kb_id, visibility_scope, department_id);
CREATE INDEX IF NOT EXISTS idx_bf_rag_chunk_doc
    ON bf_rag_chunk (tenant_id, document_id);
-- Seed Permission-Aware Knowledge Bases (7001..7003)
INSERT INTO bf_rag_knowledge_base (
    id, tenant_id, kb_code, kb_name, description, department_id, visibility_scope, allowed_roles,
    owner_user_id, embedding_provider, embedding_dimensions, chunk_size, chunk_overlap, document_count, chunk_count, status
) VALUES
    (7001, 0, 'eng-tech-kb', '研发架构知识库', '研发工程中心内部架构规范、设计决策与核心密钥管理文档（仅研发部门及超管可见）', 101, 'DEPARTMENT', '', 400, 'deterministic-hash-256', 256, 500, 80, 0, 0, 'ACTIVE'),
    (7002, 0, 'fin-compliance-kb', '财务合规知识库', '财务合规中心薪酬制度、审计内控与报销红线文档（仅财务部门及超管可见）', 102, 'DEPARTMENT', '', 400, 'deterministic-hash-256', 256, 500, 80, 0, 0, 'ACTIVE'),
    (7003, 0, 'company-handbook-kb', '全员通用手册库', '公司全员入职指南、安全基线与公开制度文档（租户内全员可见）', 100, 'PUBLIC', '', 400, 'deterministic-hash-256', 256, 500, 80, 0, 0, 'ACTIVE')
ON CONFLICT DO NOTHING;

-- Seed RAG Permissions & Sidebar Menu (370..371 under ai:root=360)
INSERT INTO bf_iam_permission (
    id, tenant_id, parent_id, perm_code, perm_name, perm_type, route_path, component_path, icon, sort_order, visible, status
) VALUES
    (370, 0, 360, 'ai:rag:read', '权限知识库', 'MENU', '/ai/rag', 'ai/AiRagView', 'BookMarked', 4, 1, 'ACTIVE'),
    (371, 0, 370, 'ai:rag:write', '知识库维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE')
ON CONFLICT DO NOTHING;

-- Grant ai:rag:read (370) to DEPT_MANAGER (201) and STAFF_MEMBER (202)
INSERT INTO bf_iam_role_permission (id, tenant_id, role_id, permission_id)
VALUES (524, 0, 201, 370),
       (525, 0, 202, 370)
ON CONFLICT DO NOTHING;


-- ----------------------------------------------------------------------------
-- Section 6: V6__init_ai_mcp_agent.sql (KingbaseES)
-- ----------------------------------------------------------------------------

-- BootFather Stage 6 Clean-Room Controlled Bidirectional MCP & Agent Workflow Checkpoint Schema (KingbaseES V8/V9)

CREATE TABLE IF NOT EXISTS bf_ai_mcp_server (
    id                    BIGINT       NOT NULL PRIMARY KEY,
    tenant_id             BIGINT       NOT NULL DEFAULT 0,
    server_code           VARCHAR(64)  NOT NULL,
    server_name           VARCHAR(128) NOT NULL,
    endpoint_url          VARCHAR(512) NOT NULL,
    transport_type        VARCHAR(32)  NOT NULL DEFAULT 'HTTP_JSONRPC',
    auth_header_encrypted VARCHAR(512)          DEFAULT '',
    enabled               SMALLINT     NOT NULL DEFAULT 1,
    timeout_seconds       INT          NOT NULL DEFAULT 30,
    max_steps             INT          NOT NULL DEFAULT 5,
    remark                VARCHAR(255)          DEFAULT '',
    created_at            TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by            VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at            TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by            VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted               SMALLINT     NOT NULL DEFAULT 0,
    version               INT          NOT NULL DEFAULT 0
);
COMMENT ON TABLE bf_ai_mcp_server IS 'BootFather 外部 MCP Server 连接注册表';

CREATE INDEX IF NOT EXISTS idx_bf_ai_mcp_server_code ON bf_ai_mcp_server (tenant_id, server_code);
CREATE INDEX IF NOT EXISTS idx_bf_ai_mcp_server_enabled ON bf_ai_mcp_server (tenant_id, enabled);

CREATE TABLE IF NOT EXISTS bf_ai_workflow_def (
    id                    BIGINT       NOT NULL PRIMARY KEY,
    tenant_id             BIGINT       NOT NULL DEFAULT 0,
    workflow_code         VARCHAR(64)  NOT NULL,
    workflow_name         VARCHAR(128) NOT NULL,
    description           VARCHAR(512)          DEFAULT '',
    nodes_json            TEXT         NOT NULL,
    max_steps             INT          NOT NULL DEFAULT 10,
    default_provider_code VARCHAR(64)           DEFAULT '',
    status                VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    created_at            TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by            VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at            TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by            VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted               SMALLINT     NOT NULL DEFAULT 0,
    version               INT          NOT NULL DEFAULT 0
);
COMMENT ON TABLE bf_ai_workflow_def IS 'BootFather Agent 状态图工作流定义表';

CREATE INDEX IF NOT EXISTS idx_bf_ai_wf_def_code ON bf_ai_workflow_def (tenant_id, workflow_code);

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
    input_prompt            TEXT         NOT NULL,
    output_summary          TEXT         NOT NULL,
    final_state_json        TEXT         NOT NULL,
    provider_code           VARCHAR(64)           DEFAULT '',
    model_name              VARCHAR(128)          DEFAULT '',
    triggered_by_user_id    BIGINT       NOT NULL DEFAULT 0,
    triggered_by_username   VARCHAR(64)           DEFAULT '',
    department_id           BIGINT       NOT NULL DEFAULT 0,
    started_at              TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    completed_at            TIMESTAMP             DEFAULT NULL,
    created_at              TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by              VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at              TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by              VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted                 SMALLINT     NOT NULL DEFAULT 0,
    version                 INT          NOT NULL DEFAULT 0
);
COMMENT ON TABLE bf_ai_workflow_run IS 'BootFather Agent 工作流运行实例表';

CREATE INDEX IF NOT EXISTS idx_bf_ai_wf_run_id ON bf_ai_workflow_run (tenant_id, run_id);
CREATE INDEX IF NOT EXISTS idx_bf_ai_wf_run_wf ON bf_ai_workflow_run (tenant_id, workflow_id, started_at);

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
    state_json        TEXT          NOT NULL,
    note              VARCHAR(1024)          DEFAULT '',
    created_at        TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP
);
COMMENT ON TABLE bf_ai_workflow_checkpoint IS 'BootFather Agent 工作流持久化 Checkpoint 快照表（仅追加）';

CREATE INDEX IF NOT EXISTS idx_bf_ai_wf_cp_run_step ON bf_ai_workflow_checkpoint (tenant_id, run_id, step_index);

-- Seed Demo Workflow 8001: enterprise-incident-triage
INSERT INTO bf_ai_workflow_def (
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
) ON CONFLICT DO NOTHING;

-- Seed MCP & Agent Workflow Permissions & Sidebar Menus (372..375 under ai:root=360)
INSERT INTO bf_iam_permission (
    id, tenant_id, parent_id, perm_code, perm_name, perm_type, route_path, component_path, icon, sort_order, visible, status
) VALUES
    (372, 0, 360, 'ai:mcp:use', 'MCP 工具中心', 'MENU', '/ai/mcp', 'ai/AiMcpView', 'Wrench', 5, 1, 'ACTIVE'),
    (373, 0, 372, 'ai:mcp:manage', 'MCP 服务管理', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE'),
    (374, 0, 360, 'ai:workflow:read', 'Agent 工作流', 'MENU', '/ai/workflows', 'ai/AiWorkflowsView', 'GitBranch', 6, 1, 'ACTIVE'),
    (375, 0, 374, 'ai:workflow:write', '工作流编排', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE')
ON CONFLICT DO NOTHING;

-- Grant ai:mcp:use (372) & ai:workflow:read (374) to DEPT_MANAGER (201) and STAFF_MEMBER (202)
INSERT INTO bf_iam_role_permission (id, tenant_id, role_id, permission_id)
VALUES (526, 0, 201, 372),
       (527, 0, 201, 374),
       (528, 0, 202, 372),
       (529, 0, 202, 374)
ON CONFLICT DO NOTHING;


-- ----------------------------------------------------------------------------
-- Section 7: V7__init_lowcode_codegen.sql (KingbaseES)
-- ----------------------------------------------------------------------------

-- BootFather Stage 7 Clean-Room Low-Code Dynamic Form Engine & Full-Stack Codegen Schema (KingbaseES V8/V9)

CREATE TABLE IF NOT EXISTS bf_lc_form_schema (
    id               BIGINT       NOT NULL PRIMARY KEY,
    tenant_id        BIGINT       NOT NULL DEFAULT 0,
    form_code        VARCHAR(64)  NOT NULL,
    form_name        VARCHAR(128) NOT NULL,
    description      VARCHAR(512)          DEFAULT '',
    schema_json      TEXT         NOT NULL,
    status           VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    submission_count INT          NOT NULL DEFAULT 0,
    created_at       TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by       VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at       TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by       VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted          SMALLINT     NOT NULL DEFAULT 0,
    version          INT          NOT NULL DEFAULT 0
);
COMMENT ON TABLE bf_lc_form_schema IS 'BootFather 轻量化 JSON Schema 动态表单定义表';

CREATE INDEX IF NOT EXISTS idx_bf_lc_form_code ON bf_lc_form_schema (tenant_id, form_code);
CREATE INDEX IF NOT EXISTS idx_bf_lc_form_status ON bf_lc_form_schema (tenant_id, status);

CREATE TABLE IF NOT EXISTS bf_lc_form_submission (
    id             BIGINT       NOT NULL PRIMARY KEY,
    tenant_id      BIGINT       NOT NULL DEFAULT 0,
    form_id        BIGINT       NOT NULL,
    form_code      VARCHAR(64)  NOT NULL,
    data_json      TEXT         NOT NULL,
    submitter_id   BIGINT       NOT NULL DEFAULT 0,
    submitter_name VARCHAR(64)  NOT NULL DEFAULT '',
    created_at     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by     VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by     VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted        SMALLINT     NOT NULL DEFAULT 0,
    version        INT          NOT NULL DEFAULT 0
);
COMMENT ON TABLE bf_lc_form_submission IS 'BootFather 动态表单业务填报记录表';

CREATE INDEX IF NOT EXISTS idx_bf_lc_sub_form ON bf_lc_form_submission (tenant_id, form_id, created_at);
CREATE INDEX IF NOT EXISTS idx_bf_lc_sub_user ON bf_lc_form_submission (tenant_id, submitter_id);

CREATE TABLE IF NOT EXISTS bf_codegen_blueprint (
    id                BIGINT       NOT NULL PRIMARY KEY,
    tenant_id         BIGINT       NOT NULL DEFAULT 0,
    blueprint_code    VARCHAR(64)  NOT NULL,
    module_name       VARCHAR(64)  NOT NULL,
    package_name      VARCHAR(128) NOT NULL,
    entity_name       VARCHAR(64)  NOT NULL,
    table_name        VARCHAR(64)  NOT NULL,
    business_title    VARCHAR(128) NOT NULL,
    permission_prefix VARCHAR(64)  NOT NULL,
    author            VARCHAR(64)  NOT NULL DEFAULT 'BootFather Codegen',
    columns_json      TEXT         NOT NULL,
    status            VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    created_at        TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by        VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at        TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by        VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted           SMALLINT     NOT NULL DEFAULT 0,
    version           INT          NOT NULL DEFAULT 0
);
COMMENT ON TABLE bf_codegen_blueprint IS 'BootFather 全栈代码生成蓝图定义表';

CREATE INDEX IF NOT EXISTS idx_bf_codegen_bp_code ON bf_codegen_blueprint (tenant_id, blueprint_code);
CREATE INDEX IF NOT EXISTS idx_bf_codegen_bp_table ON bf_codegen_blueprint (tenant_id, table_name);

-- Seed Dynamic Form 9001: asset-requisition
INSERT INTO bf_lc_form_schema (
    id, tenant_id, form_code, form_name, description, schema_json, status, submission_count
) VALUES (
    9001,
    0,
    'asset-requisition',
    '企业资产领用申请表',
    '标准企业 IT 办公资产与固定资产领用申请单，支持领用数量范围校验、手机号/邮箱校验及加急标识',
    '{"formCode":"asset-requisition","formName":"企业资产领用申请表","description":"标准企业 IT 办公资产与固定资产领用申请单","fields":[{"fieldKey":"applicantName","label":"领用人姓名","fieldType":"TEXT","required":true,"placeholder":"请输入领用人真实姓名","defaultValue":null,"options":null,"minLength":2,"maxLength":64,"min":null,"max":null},{"fieldKey":"assetName","label":"资产名称","fieldType":"TEXT","required":true,"placeholder":"例如 MacBook Pro 16","defaultValue":null,"options":null,"minLength":2,"maxLength":128,"min":null,"max":null},{"fieldKey":"assetCode","label":"资产编号","fieldType":"TEXT","required":true,"placeholder":"例如 BF-IT-2026-001","defaultValue":null,"options":null,"minLength":2,"maxLength":64,"min":null,"max":null},{"fieldKey":"quantity","label":"领用数量","fieldType":"NUMBER","required":true,"placeholder":"请输入领用数量","defaultValue":1,"options":null,"minLength":null,"maxLength":null,"min":1,"max":50},{"fieldKey":"department","label":"领用部门","fieldType":"SELECT","required":true,"placeholder":"请选择领用部门","defaultValue":"研发工程中心","options":["研发工程中心","财务合规中心","产品运营中心","综合行政部"],"minLength":null,"maxLength":null,"min":null,"max":null},{"fieldKey":"contactPhone","label":"联系电话","fieldType":"PHONE","required":true,"placeholder":"请输入 11 位手机号","defaultValue":null,"options":null,"minLength":null,"maxLength":20,"min":null,"max":null},{"fieldKey":"contactEmail","label":"联系邮箱","fieldType":"EMAIL","required":true,"placeholder":"name@bootfather.com","defaultValue":null,"options":null,"minLength":null,"maxLength":128,"min":null,"max":null},{"fieldKey":"requisitionDate","label":"领用日期","fieldType":"DATE","required":true,"placeholder":"YYYY-MM-DD","defaultValue":null,"options":null,"minLength":null,"maxLength":null,"min":null,"max":null},{"fieldKey":"urgent","label":"是否加急","fieldType":"SWITCH","required":false,"placeholder":"是否加急","defaultValue":false,"options":null,"minLength":null,"maxLength":null,"min":null,"max":null},{"fieldKey":"remark","label":"领用事由与备注","fieldType":"TEXTAREA","required":false,"placeholder":"可填写项目用途与预计归还周期","defaultValue":null,"options":null,"minLength":null,"maxLength":500,"min":null,"max":null}]}',
    'ACTIVE',
    0
) ON CONFLICT DO NOTHING;

-- Seed Codegen Blueprint 9101: asset-requisition
INSERT INTO bf_codegen_blueprint (
    id, tenant_id, blueprint_code, module_name, package_name, entity_name, table_name,
    business_title, permission_prefix, author, columns_json, status
) VALUES (
    9101,
    0,
    'asset-requisition',
    'asset',
    'com.bootfather.biz.asset',
    'AssetRequisition',
    'bf_biz_asset_requisition',
    '企业资产领用',
    'asset:requisition',
    'BootFather Codegen',
    '[{"columnName":"applicant_name","fieldName":"applicantName","javaType":"String","sqlTypeMysql":"VARCHAR(64)","sqlTypePg":"VARCHAR(64)","label":"领用人姓名","required":true,"searchable":true,"listVisible":true,"formComponent":"INPUT"},{"columnName":"asset_name","fieldName":"assetName","javaType":"String","sqlTypeMysql":"VARCHAR(128)","sqlTypePg":"VARCHAR(128)","label":"资产名称","required":true,"searchable":true,"listVisible":true,"formComponent":"INPUT"},{"columnName":"asset_code","fieldName":"assetCode","javaType":"String","sqlTypeMysql":"VARCHAR(64)","sqlTypePg":"VARCHAR(64)","label":"资产编号","required":true,"searchable":true,"listVisible":true,"formComponent":"INPUT"},{"columnName":"quantity","fieldName":"quantity","javaType":"Integer","sqlTypeMysql":"INT","sqlTypePg":"INTEGER","label":"领用数量","required":true,"searchable":false,"listVisible":true,"formComponent":"NUMBER"},{"columnName":"estimated_value","fieldName":"estimatedValue","javaType":"BigDecimal","sqlTypeMysql":"DECIMAL(14,2)","sqlTypePg":"NUMERIC(14,2)","label":"资产估值金额","required":false,"searchable":false,"listVisible":true,"formComponent":"NUMBER"},{"columnName":"requisition_date","fieldName":"requisitionDate","javaType":"LocalDate","sqlTypeMysql":"DATE","sqlTypePg":"DATE","label":"领用日期","required":true,"searchable":false,"listVisible":true,"formComponent":"DATE"},{"columnName":"urgent","fieldName":"urgent","javaType":"Boolean","sqlTypeMysql":"SMALLINT","sqlTypePg":"BOOLEAN","label":"是否加急","required":false,"searchable":false,"listVisible":true,"formComponent":"SWITCH"},{"columnName":"remark","fieldName":"remark","javaType":"String","sqlTypeMysql":"VARCHAR(512)","sqlTypePg":"VARCHAR(512)","label":"备注说明","required":false,"searchable":false,"listVisible":false,"formComponent":"TEXTAREA"}]',
    'ACTIVE'
) ON CONFLICT DO NOTHING;

-- Seed Low-Code & Codegen Permissions & Sidebar Menus (380..384)
INSERT INTO bf_iam_permission (
    id, tenant_id, parent_id, perm_code, perm_name, perm_type, route_path, component_path, icon, sort_order, visible, status
) VALUES
    (380, 0, 0, 'lowcode:root', '低代码与研发提效', 'DIRECTORY', '/lowcode', NULL, 'Code2', 40, 1, 'ACTIVE'),
    (381, 0, 380, 'lowcode:form:read', '动态表单引擎', 'MENU', '/lowcode/forms', 'lowcode/DynamicFormsView', 'FormInput', 1, 1, 'ACTIVE'),
    (382, 0, 381, 'lowcode:form:write', '动态表单维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE'),
    (383, 0, 380, 'codegen:manage:read', '代码生成器', 'MENU', '/lowcode/codegen', 'lowcode/CodegenView', 'FileCode2', 2, 1, 'ACTIVE'),
    (384, 0, 383, 'codegen:manage:write', '代码蓝图维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE')
ON CONFLICT DO NOTHING;

-- Grant lowcode:root (380) & lowcode:form:read (381) to DEPT_MANAGER (201) and STAFF_MEMBER (202)
INSERT INTO bf_iam_role_permission (id, tenant_id, role_id, permission_id)
VALUES (530, 0, 201, 380),
       (531, 0, 201, 381),
       (532, 0, 202, 380),
       (533, 0, 202, 381)
ON CONFLICT DO NOTHING;


-- ----------------------------------------------------------------------------
-- Section 8: V8__init_biz_plugins.sql (KingbaseES)
-- ----------------------------------------------------------------------------

-- BootFather Stage 8 Clean-Room Pluggable Business Modules Schema (KingbaseES V8/V9)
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
COMMENT ON TABLE bf_bridge_connector IS 'BootFather 外部 AI 编排平台连接器表（Dify / RAGFlow / 百炼）';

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
COMMENT ON TABLE bf_pay_order IS 'BootFather 统一聚合支付订单主表';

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
COMMENT ON TABLE bf_pay_webhook_event IS 'BootFather 支付渠道异步 Webhook 回调幂等事件账本表（仅追加）';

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
COMMENT ON TABLE bf_social_binding IS 'BootFather 第三方社交账号绑定与企业群机器人配置表';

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
COMMENT ON TABLE bf_chatbi_datasource_policy IS 'BootFather ChatBI 数据源表级与列级访问白名单策略表';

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
COMMENT ON TABLE bf_chatbi_query_log IS 'BootFather ChatBI 安全问数与 AST 拦截审计日志表（仅追加）';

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
COMMENT ON TABLE bf_wf_process_def IS 'BootFather 轻量级审批流程模板定义表';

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
COMMENT ON TABLE bf_wf_instance IS 'BootFather 审批流程运行实例表（含高危 AI MCP 工具 HITL 审批单）';

CREATE UNIQUE INDEX IF NOT EXISTS uk_bf_wf_instance_no ON bf_wf_instance (instance_no);
CREATE INDEX IF NOT EXISTS idx_bf_wf_inst_status ON bf_wf_instance (tenant_id, status, created_at);
CREATE INDEX IF NOT EXISTS idx_bf_wf_inst_biz ON bf_wf_instance (tenant_id, business_type, created_at);

CREATE TABLE IF NOT EXISTS bf_wf_task (
    id            BIGINT       NOT NULL PRIMARY KEY,
    tenant_id     BIGINT       NOT NULL DEFAULT 0,
    instance_id   BIGINT       NOT NULL,
    assignee_id   BIGINT       NOT NULL,
    assignee_name VARCHAR(64)  NOT NULL DEFAULT '',
    decision         VARCHAR(32)  NOT NULL DEFAULT 'PENDING',
    decision_comment VARCHAR(512)          DEFAULT '',
    acted_at         TIMESTAMP             DEFAULT NULL,
    created_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by    VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by    VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted       SMALLINT     NOT NULL DEFAULT 0,
    version       INT          NOT NULL DEFAULT 0
);
COMMENT ON TABLE bf_wf_task IS 'BootFather 审批待办与已办任务明细表';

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


-- ==============================================================================
-- V10: System Operations Monitor Menu & Permissions (410..411, 560)
-- ==============================================================================
INSERT INTO bf_iam_permission (
    id, tenant_id, parent_id, perm_code, perm_name, perm_type, route_path, component_path, icon, sort_order, visible, status
) VALUES
    (410, 0, 330, 'infra:monitor:read', '运维监控与在线会话', 'MENU', '/infra/monitor', 'infra/MonitorView', 'Activity', 7, 1, 'ACTIVE'),
    (411, 0, 410, 'infra:monitor:write', '运维缓存清理', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE')
ON CONFLICT DO NOTHING;

INSERT INTO bf_iam_role_permission (id, tenant_id, role_id, permission_id)
VALUES (560, 0, 201, 410)
ON CONFLICT DO NOTHING;


-- ==============================================================================
-- V11: IAM Position Management Table & Menu Seeds (420..421, 570)
-- ==============================================================================
CREATE TABLE IF NOT EXISTS bf_iam_position (
    id            BIGINT       NOT NULL PRIMARY KEY,
    tenant_id     BIGINT       NOT NULL DEFAULT 0,
    position_code VARCHAR(64)  NOT NULL,
    position_name VARCHAR(128) NOT NULL,
    grade_code    VARCHAR(32)           DEFAULT '',
    sort_order    INT          NOT NULL DEFAULT 0,
    status        VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    remark        VARCHAR(255)          DEFAULT '',
    created_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by    VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by    VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted       SMALLINT     NOT NULL DEFAULT 0,
    version       INT          NOT NULL DEFAULT 0
);
COMMENT ON TABLE bf_iam_position IS 'BootFather 企业组织岗位表';
CREATE INDEX IF NOT EXISTS idx_bf_iam_pos_code ON bf_iam_position (tenant_id, position_code);
CREATE INDEX IF NOT EXISTS idx_bf_iam_pos_status ON bf_iam_position (tenant_id, status);

INSERT INTO bf_iam_position (id, tenant_id, position_code, position_name, grade_code, sort_order, status, remark)
VALUES (150, 0, 'CTO', '首席技术官', 'M3', 1, 'ACTIVE', '负责平台整体技术战略与 AI 架构治理'),
       (151, 0, 'ARCH_LEAD', '平台架构师', 'P8', 2, 'ACTIVE', '负责核心底座设计、代码评审与安全基线'),
       (152, 0, 'RD_ENG', '高级研发工程师', 'P6', 3, 'ACTIVE', '负责业务模块与行业模板工程研发'),
       (153, 0, 'FIN_SPEC', '财务合规专员', 'P6', 4, 'ACTIVE', '负责对账审批、开票与权限合规审计')
ON CONFLICT DO NOTHING;

INSERT INTO bf_iam_permission (
    id, tenant_id, parent_id, perm_code, perm_name, perm_type, route_path, component_path, icon, sort_order, visible, status
) VALUES
    (420, 0, 300, 'iam:position:read', '岗位管理', 'MENU', '/system/positions', 'system/PositionsView', 'Briefcase', 5, 1, 'ACTIVE'),
    (421, 0, 420, 'iam:position:write', '岗位维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE')
ON CONFLICT DO NOTHING;

INSERT INTO bf_iam_role_permission (id, tenant_id, role_id, permission_id)
VALUES (570, 0, 201, 420)
ON CONFLICT DO NOTHING;


-- ==============================================================================
-- V12: BootFather Core v1.1.0 Enterprise Hardening (KingbaseES, Total 49 Tables)
-- ==============================================================================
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
    version             INTEGER      NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_bf_tenant_package_code_active ON bf_tenant_package (package_code) WHERE deleted = 0;
COMMENT ON TABLE bf_tenant_package IS 'SaaS 多租户功能菜单套餐表';

CREATE TABLE IF NOT EXISTS bf_iam_role_dept (
    id            BIGINT    NOT NULL PRIMARY KEY,
    tenant_id     BIGINT    NOT NULL DEFAULT 0,
    role_id       BIGINT    NOT NULL,
    department_id BIGINT    NOT NULL,
    created_at    TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_bf_iam_role_dept UNIQUE (tenant_id, role_id, department_id)
);
COMMENT ON TABLE bf_iam_role_dept IS '角色自定义数据权限部门映射表';
CREATE INDEX IF NOT EXISTS idx_bf_iam_role_dept_role ON bf_iam_role_dept (tenant_id, role_id);

CREATE TABLE IF NOT EXISTS bf_iam_user_position (
    id          BIGINT    NOT NULL PRIMARY KEY,
    tenant_id   BIGINT    NOT NULL DEFAULT 0,
    user_id     BIGINT    NOT NULL,
    position_id BIGINT    NOT NULL,
    created_at  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_bf_iam_user_pos UNIQUE (tenant_id, user_id, position_id)
);
COMMENT ON TABLE bf_iam_user_position IS '用户与岗位多对多关联表';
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
COMMENT ON TABLE bf_infra_user_message IS '个人站内信收件箱表';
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
    version           INTEGER      NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_bf_infra_storage_code_active ON bf_infra_storage_config (tenant_id, config_code) WHERE deleted = 0;
COMMENT ON TABLE bf_infra_storage_config IS '运行时动态对象存储配置表';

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
COMMENT ON TABLE bf_infra_sensitive_word IS '全局与 AI 输出合规敏感词词库表';
CREATE INDEX IF NOT EXISTS idx_bf_infra_sw_tenant ON bf_infra_sensitive_word (tenant_id, status, deleted);

-- Additive enterprise columns on existing tables (KingbaseES uses TEXT embedding_json, no pgvector ALTER needed)
ALTER TABLE bf_tenant_account ADD COLUMN IF NOT EXISTS package_id BIGINT DEFAULT NULL;
ALTER TABLE bf_iam_login_record ADD COLUMN IF NOT EXISTS browser VARCHAR(64) DEFAULT '';
ALTER TABLE bf_iam_login_record ADD COLUMN IF NOT EXISTS os_name VARCHAR(64) DEFAULT '';
ALTER TABLE bf_iam_audit_log ADD COLUMN IF NOT EXISTS duration_ms BIGINT NOT NULL DEFAULT 0;
ALTER TABLE bf_ai_provider ADD COLUMN IF NOT EXISTS input_price_per_1m NUMERIC(12, 4) NOT NULL DEFAULT 0.0000;
ALTER TABLE bf_ai_provider ADD COLUMN IF NOT EXISTS output_price_per_1m NUMERIC(12, 4) NOT NULL DEFAULT 0.0000;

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

UPDATE bf_ai_provider SET input_price_per_1m = 2.0000, output_price_per_1m = 8.0000 WHERE provider_type = 'DEEPSEEK' AND input_price_per_1m = 0 AND output_price_per_1m = 0;
UPDATE bf_ai_provider SET input_price_per_1m = 0.8000, output_price_per_1m = 2.0000 WHERE provider_type IN ('DASHSCOPE', 'VOLCENGINE') AND input_price_per_1m = 0 AND output_price_per_1m = 0;
UPDATE bf_ai_provider SET input_price_per_1m = 1.0000, output_price_per_1m = 1.0000 WHERE provider_type = 'ZHIPU' AND input_price_per_1m = 0 AND output_price_per_1m = 0;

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

-- ==============================================================================
-- V13: BootFather Core v1.2.0 Red-Team Perfection (KingbaseES, Total 50 Tables)
-- ==============================================================================
CREATE TABLE IF NOT EXISTS bf_infra_notify_log (
    id             BIGINT       NOT NULL PRIMARY KEY,
    tenant_id      BIGINT       NOT NULL DEFAULT 0,
    channel_type   VARCHAR(32)  NOT NULL,
    recipient      VARCHAR(255) NOT NULL,
    subject        VARCHAR(255)          DEFAULT '',
    content_digest VARCHAR(512)          DEFAULT '',
    send_status    VARCHAR(32)  NOT NULL DEFAULT 'SUCCESS',
    provider_code  VARCHAR(64)           DEFAULT '',
    error_message  VARCHAR(512)          DEFAULT '',
    created_at     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by     VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by     VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted        SMALLINT     NOT NULL DEFAULT 0,
    version        INTEGER      NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_bf_infra_nlog_tenant ON bf_infra_notify_log (tenant_id, channel_type, created_at);

ALTER TABLE bf_wf_process_def ADD COLUMN IF NOT EXISTS nodes_json TEXT;
ALTER TABLE bf_wf_task ADD COLUMN IF NOT EXISTS step_order INTEGER NOT NULL DEFAULT 1;
ALTER TABLE bf_wf_task ADD COLUMN IF NOT EXISTS step_name VARCHAR(128) DEFAULT '';
ALTER TABLE bf_lc_form_schema ADD COLUMN IF NOT EXISTS workflow_process_code VARCHAR(64) DEFAULT '';
ALTER TABLE bf_lc_form_submission ADD COLUMN IF NOT EXISTS workflow_instance_no VARCHAR(64) DEFAULT '';

INSERT INTO bf_infra_param (
    id, tenant_id, param_key, param_name, param_value, category, built_in, remark
) VALUES
    (722, 0, 'security.captcha.enabled', '登录图形验证码开关', 'false', 'SECURITY', 1,
     '运行时动态控制登录图形数学验证码（true=开启防暴力破解，false=关闭便于开发测试），修改后立即生效无需重启')
ON CONFLICT (id) DO NOTHING;

UPDATE bf_wf_process_def
SET nodes_json = '[{"stepOrder":1,"nodeName":"平台超管复核","approvalMode":"OR_SIGN","approverUserIds":[400]}]'
WHERE process_code = 'mcp-high-risk-approval' AND (nodes_json IS NULL OR nodes_json = '');

UPDATE bf_wf_process_def
SET nodes_json = '[{"stepOrder":1,"nodeName":"双人会签终审","approvalMode":"AND_SIGN","approverUserIds":[400,401]}]'
WHERE process_code = 'expense-countersign' AND (nodes_json IS NULL OR nodes_json = '');

INSERT INTO bf_wf_process_def (
    id, tenant_id, process_code, process_name, approval_mode, approver_user_ids_json, nodes_json, description, status
) VALUES (
    9703, 0, 'project-multistep-approval', '项目立项两级串行审批流', 'OR_SIGN', '[401]',
    '[{"stepOrder":1,"nodeName":"部门主管初审","approvalMode":"OR_SIGN","approverUserIds":[401]},{"stepOrder":2,"nodeName":"平台超管终审","approvalMode":"OR_SIGN","approverUserIds":[400]}]',
    '标准两级串行审批示例：先由研发主管初审通过，自动流转至平台超管终审完结', 'ACTIVE'
) ON CONFLICT (id) DO NOTHING;
