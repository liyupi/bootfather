-- ============================================================================
-- BootFather v1.2.0 — Dameng DM8 (达梦数据库) Xinchuang Initialization Script (Consolidated V1..V14)
-- Tables: 50 Clean-Room bf_* Enterprise & AI-Native Tables + MERGE INTO Idempotent Seeds
-- Data Types: BIGINT, INT, SMALLINT, VARCHAR2(...), CLOB, TIMESTAMP, DATE
-- Identifiers: Unquoted lowercase-safe / DM8-safe identifiers
-- Recommended DM8 Instance Params: LENGTH_IN_CHAR=1, CASE_SENSITIVE=0 (zero dm.ini reserved-word workarounds required)
-- RAG Vector Storage: Uses CLOB embedding_json (DatabaseVendor.DM8 JSON cosine branch)
-- Idempotency: Safe for repeated execution (CREATE TABLE/INDEX IF NOT EXISTS + MERGE INTO)
-- ============================================================================


-- ----------------------------------------------------------------------------
-- Section 1: V1__init_framework_metadata.sql (Dameng DM8)
-- ----------------------------------------------------------------------------

-- BootFather Stage 1 Framework Metadata Table (Dameng DM8)
CREATE TABLE IF NOT EXISTS bf_framework_metadata (
    id          BIGINT       NOT NULL PRIMARY KEY,
    tenant_id   BIGINT       DEFAULT 0 NOT NULL,
    meta_key    VARCHAR2(100) NOT NULL,
    meta_value  VARCHAR2(500) NOT NULL,
    remark      VARCHAR2(255)          DEFAULT '',
    created_at  TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by  VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at  TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by  VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted     SMALLINT     DEFAULT 0 NOT NULL,
    version     INT          DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_framework_metadata IS 'BootFather 平台运行元数据表';

CREATE UNIQUE INDEX IF NOT EXISTS uk_bf_framework_meta_key
    ON bf_framework_metadata (tenant_id, meta_key, deleted);

MERGE INTO bf_framework_metadata t
USING (
    SELECT 100001 AS id, 0 AS tenant_id, 'platform.spec.version' AS meta_key, '1.0.0' AS meta_value, 'BootFather OpenAPI 3.1 契约版本' AS remark FROM DUAL
    UNION ALL
    SELECT 100002, 0, 'platform.db.vendor', 'DM8', '达梦 DM8 信创国产数据库兼容模式' FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, meta_key, meta_value, remark)
    VALUES (s.id, s.tenant_id, s.meta_key, s.meta_value, s.remark);


-- ----------------------------------------------------------------------------
-- Section 2: V2__init_iam_system.sql (Dameng DM8)
-- ----------------------------------------------------------------------------

-- BootFather Stage 2 Clean-Room IAM & Security Audit Schema (Dameng DM8)

CREATE TABLE IF NOT EXISTS bf_iam_department (
    id          BIGINT       NOT NULL PRIMARY KEY,
    tenant_id   BIGINT       DEFAULT 0 NOT NULL,
    parent_id   BIGINT       DEFAULT 0 NOT NULL,
    ancestors   VARCHAR2(512) DEFAULT '0' NOT NULL,
    dept_code   VARCHAR2(64)  NOT NULL,
    dept_name   VARCHAR2(128) NOT NULL,
    leader_name VARCHAR2(64)           DEFAULT '',
    sort_order  INT          DEFAULT 0 NOT NULL,
    status      VARCHAR2(32)  DEFAULT 'ACTIVE' NOT NULL,
    created_at  TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by  VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at  TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by  VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted     SMALLINT     DEFAULT 0 NOT NULL,
    version     INT          DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_iam_department IS 'BootFather 部门组织架构表';

CREATE INDEX IF NOT EXISTS idx_bf_iam_dept_parent ON bf_iam_department (tenant_id, parent_id);
CREATE INDEX IF NOT EXISTS idx_bf_iam_dept_code ON bf_iam_department (tenant_id, dept_code);

CREATE TABLE IF NOT EXISTS bf_iam_role (
    id          BIGINT       NOT NULL PRIMARY KEY,
    tenant_id   BIGINT       DEFAULT 0 NOT NULL,
    role_code   VARCHAR2(64)  NOT NULL,
    role_name   VARCHAR2(128) NOT NULL,
    data_scope  VARCHAR2(32)  DEFAULT 'SELF_ONLY' NOT NULL,
    status      VARCHAR2(32)  DEFAULT 'ACTIVE' NOT NULL,
    description VARCHAR2(255)          DEFAULT '',
    created_at  TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by  VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at  TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by  VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted     SMALLINT     DEFAULT 0 NOT NULL,
    version     INT          DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_iam_role IS 'BootFather 角色与数据权限表';

CREATE INDEX IF NOT EXISTS idx_bf_iam_role_code ON bf_iam_role (tenant_id, role_code);

CREATE TABLE IF NOT EXISTS bf_iam_permission (
    id             BIGINT       NOT NULL PRIMARY KEY,
    tenant_id      BIGINT       DEFAULT 0 NOT NULL,
    parent_id      BIGINT       DEFAULT 0 NOT NULL,
    perm_code      VARCHAR2(128) NOT NULL,
    perm_name      VARCHAR2(128) NOT NULL,
    perm_type      VARCHAR2(32)  DEFAULT 'MENU' NOT NULL,
    route_path     VARCHAR2(255)          DEFAULT NULL,
    component_path VARCHAR2(255)          DEFAULT NULL,
    icon           VARCHAR2(64)           DEFAULT NULL,
    sort_order     INT          DEFAULT 0 NOT NULL,
    visible        SMALLINT     DEFAULT 1 NOT NULL,
    status         VARCHAR2(32)  DEFAULT 'ACTIVE' NOT NULL,
    created_at     TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by     VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at     TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by     VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted        SMALLINT     DEFAULT 0 NOT NULL,
    version        INT          DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_iam_permission IS 'BootFather 菜单与细粒度权限资源表';

CREATE INDEX IF NOT EXISTS idx_bf_iam_perm_parent ON bf_iam_permission (tenant_id, parent_id);
CREATE INDEX IF NOT EXISTS idx_bf_iam_perm_code ON bf_iam_permission (tenant_id, perm_code);

CREATE TABLE IF NOT EXISTS bf_iam_user (
    id              BIGINT       NOT NULL PRIMARY KEY,
    tenant_id       BIGINT       DEFAULT 0 NOT NULL,
    username        VARCHAR2(64)  NOT NULL,
    password_hash   VARCHAR2(255) NOT NULL,
    display_name    VARCHAR2(128) NOT NULL,
    email           VARCHAR2(128)          DEFAULT NULL,
    phone_encrypted VARCHAR2(255)          DEFAULT NULL,
    department_id   BIGINT                DEFAULT NULL,
    status          VARCHAR2(32)  DEFAULT 'ACTIVE' NOT NULL,
    created_at      TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by      VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at      TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by      VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted         SMALLINT     DEFAULT 0 NOT NULL,
    version         INT          DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_iam_user IS 'BootFather 平台用户账号表';

CREATE INDEX IF NOT EXISTS idx_bf_iam_user_username ON bf_iam_user (tenant_id, username);
CREATE INDEX IF NOT EXISTS idx_bf_iam_user_dept ON bf_iam_user (tenant_id, department_id);

CREATE TABLE IF NOT EXISTS bf_iam_user_role (
    id        BIGINT NOT NULL PRIMARY KEY,
    tenant_id BIGINT DEFAULT 0 NOT NULL,
    user_id   BIGINT NOT NULL,
    role_id   BIGINT NOT NULL
);
COMMENT ON TABLE bf_iam_user_role IS 'BootFather 用户与角色关联表';

CREATE UNIQUE INDEX IF NOT EXISTS uk_bf_iam_user_role ON bf_iam_user_role (user_id, role_id);
CREATE INDEX IF NOT EXISTS idx_bf_iam_user_role_role ON bf_iam_user_role (role_id);

CREATE TABLE IF NOT EXISTS bf_iam_role_permission (
    id            BIGINT NOT NULL PRIMARY KEY,
    tenant_id     BIGINT DEFAULT 0 NOT NULL,
    role_id       BIGINT NOT NULL,
    permission_id BIGINT NOT NULL
);
COMMENT ON TABLE bf_iam_role_permission IS 'BootFather 角色与权限关联表';

CREATE UNIQUE INDEX IF NOT EXISTS uk_bf_iam_role_perm ON bf_iam_role_permission (role_id, permission_id);
CREATE INDEX IF NOT EXISTS idx_bf_iam_role_perm_perm ON bf_iam_role_permission (permission_id);

CREATE TABLE IF NOT EXISTS bf_iam_audit_log (
    id            BIGINT       NOT NULL PRIMARY KEY,
    tenant_id     BIGINT       DEFAULT 0 NOT NULL,
    operator_id   BIGINT                DEFAULT NULL,
    operator_name VARCHAR2(64)           DEFAULT '',
    module        VARCHAR2(64)  NOT NULL,
    action        VARCHAR2(64)  NOT NULL,
    http_method   VARCHAR2(16)  NOT NULL,
    request_path  VARCHAR2(255) NOT NULL,
    client_ip     VARCHAR2(64)           DEFAULT '',
    success       SMALLINT     DEFAULT 1 NOT NULL,
    detail        VARCHAR2(512)          DEFAULT '',
    duration_ms   BIGINT       DEFAULT 0 NOT NULL,
    created_at    TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL
);
COMMENT ON TABLE bf_iam_audit_log IS 'BootFather 等保不可篡改操作审计表';

CREATE INDEX IF NOT EXISTS idx_bf_iam_audit_created ON bf_iam_audit_log (tenant_id, created_at);

CREATE TABLE IF NOT EXISTS bf_iam_login_record (
    id          BIGINT       NOT NULL PRIMARY KEY,
    tenant_id   BIGINT       DEFAULT 0 NOT NULL,
    username    VARCHAR2(64)  NOT NULL,
    device_type VARCHAR2(32)  DEFAULT 'WEB' NOT NULL,
    client_ip   VARCHAR2(64)           DEFAULT '',
    user_agent  VARCHAR2(255)          DEFAULT '',
    browser     VARCHAR2(64)           DEFAULT '',
    os_name     VARCHAR2(64)           DEFAULT '',
    success     SMALLINT     DEFAULT 1 NOT NULL,
    message     VARCHAR2(255)          DEFAULT '',
    created_at  TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL
);
COMMENT ON TABLE bf_iam_login_record IS 'BootFather 登录审计记录表';

CREATE INDEX IF NOT EXISTS idx_bf_iam_login_created ON bf_iam_login_record (tenant_id, created_at);
CREATE INDEX IF NOT EXISTS idx_bf_iam_login_user ON bf_iam_login_record (tenant_id, username);

-- Seed Departments
MERGE INTO bf_iam_department t
USING (
    SELECT 100 AS id, 0 AS tenant_id, 0 AS parent_id, '0' AS ancestors, 'HQ' AS dept_code, 'BootFather 总部' AS dept_name, 'System Admin' AS leader_name, 1 AS sort_order, 'ACTIVE' AS status FROM DUAL
    UNION ALL
    SELECT 101, 0, 100, '0,100', 'ENG', '研发工程中心', 'Engineering Lead', 2, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 102, 0, 100, '0,100', 'FIN', '财务合规中心', 'Finance Lead', 3, 'ACTIVE' FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, parent_id, ancestors, dept_code, dept_name, leader_name, sort_order, status)
    VALUES (s.id, s.tenant_id, s.parent_id, s.ancestors, s.dept_code, s.dept_name, s.leader_name, s.sort_order, s.status);

-- Seed Roles
MERGE INTO bf_iam_role t
USING (
    SELECT 200 AS id, 0 AS tenant_id, 'SUPER_ADMIN' AS role_code, '超级管理员' AS role_name, 'ALL' AS data_scope, 'ACTIVE' AS status, '拥有全平台治理权限与全量行级数据范围' AS description FROM DUAL
    UNION ALL
    SELECT 201, 0, 'DEPT_MANAGER', '部门主管', 'DEPT_AND_CHILDREN', 'ACTIVE', '可查看本部门及下级子部门数据与安全审计' FROM DUAL
    UNION ALL
    SELECT 202, 0, 'STAFF_MEMBER', '普通成员', 'SELF_ONLY', 'ACTIVE', '仅限查看本人基础档案数据' FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, role_code, role_name, data_scope, status, description)
    VALUES (s.id, s.tenant_id, s.role_code, s.role_name, s.data_scope, s.status, s.description);

-- Seed Permissions / Menus
MERGE INTO bf_iam_permission t
USING (
    SELECT 300 AS id, 0 AS tenant_id, 0 AS parent_id, 'iam:system' AS perm_code, '系统管理' AS perm_name, 'DIRECTORY' AS perm_type, '/system' AS route_path, CAST(NULL AS VARCHAR2(255)) AS component_path, 'Settings' AS icon, 10 AS sort_order, 1 AS visible, 'ACTIVE' AS status FROM DUAL
    UNION ALL
    SELECT 301, 0, 300, 'iam:user:read', '用户管理', 'MENU', '/system/users', 'system/UsersView', 'Users', 1, 1, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 302, 0, 300, 'iam:role:read', '角色管理', 'MENU', '/system/roles', 'system/RolesView', 'Shield', 2, 1, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 303, 0, 300, 'iam:menu:read', '菜单权限', 'MENU', '/system/menus', 'system/MenusView', 'Menu', 3, 1, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 304, 0, 300, 'iam:dept:read', '部门组织', 'MENU', '/system/departments', 'system/DepartmentsView', 'Building2', 4, 1, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 305, 0, 300, 'iam:audit:read', '安全审计', 'MENU', '/system/audits', 'system/AuditsView', 'FileClock', 5, 1, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 311, 0, 301, 'iam:user:write', '用户维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 312, 0, 302, 'iam:role:write', '角色维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 313, 0, 303, 'iam:menu:write', '菜单维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 314, 0, 304, 'iam:dept:write', '部门维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 315, 0, 305, 'iam:session:view', '查看会话', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 316, 0, 305, 'iam:session:kick', '踢出下线', 'BUTTON', NULL, NULL, NULL, 2, 0, 'ACTIVE' FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, parent_id, perm_code, perm_name, perm_type, route_path, component_path, icon, sort_order, visible, status)
    VALUES (s.id, s.tenant_id, s.parent_id, s.perm_code, s.perm_name, s.perm_type, s.route_path, s.component_path, s.icon, s.sort_order, s.visible, s.status);

-- Seed Role-Permission Bindings (SUPER_ADMIN automatically inherits all active permissions)
MERGE INTO bf_iam_role_permission t
USING (
    SELECT 501 AS id, 0 AS tenant_id, 201 AS role_id, 300 AS permission_id FROM DUAL
    UNION ALL
    SELECT 502, 0, 201, 301 FROM DUAL
    UNION ALL
    SELECT 503, 0, 201, 304 FROM DUAL
    UNION ALL
    SELECT 504, 0, 201, 305 FROM DUAL
    UNION ALL
    SELECT 505, 0, 202, 300 FROM DUAL
    UNION ALL
    SELECT 506, 0, 202, 301 FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, role_id, permission_id)
    VALUES (s.id, s.tenant_id, s.role_id, s.permission_id);

-- Seed Users (bootstrap placeholders replaced with per-instance salted SM3 hashes on startup)
MERGE INTO bf_iam_user t
USING (
    SELECT 400 AS id, 0 AS tenant_id, 'admin' AS username, '__BOOTSTRAP_ADMIN__' AS password_hash, '平台超级管理员' AS display_name, 'admin@bootfather.com' AS email, CAST(NULL AS VARCHAR2(255)) AS phone_encrypted, 100 AS department_id, 'ACTIVE' AS status FROM DUAL
    UNION ALL
    SELECT 401, 0, 'eng_lead', '__BOOTSTRAP_LEAD__', '研发工程主管', 'eng_lead@bootfather.com', NULL, 101, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 402, 0, 'fin_staff', '__BOOTSTRAP_STAFF__', '财务合规专员', 'fin_staff@bootfather.com', NULL, 102, 'ACTIVE' FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, username, password_hash, display_name, email, phone_encrypted, department_id, status)
    VALUES (s.id, s.tenant_id, s.username, s.password_hash, s.display_name, s.email, s.phone_encrypted, s.department_id, s.status);

-- Seed User-Role Bindings
MERGE INTO bf_iam_user_role t
USING (
    SELECT 601 AS id, 0 AS tenant_id, 400 AS user_id, 200 AS role_id FROM DUAL
    UNION ALL
    SELECT 602, 0, 401, 201 FROM DUAL
    UNION ALL
    SELECT 603, 0, 402, 202 FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, user_id, role_id)
    VALUES (s.id, s.tenant_id, s.user_id, s.role_id);


-- ----------------------------------------------------------------------------
-- Section 3: V3__init_tenant_infra.sql (Dameng DM8)
-- ----------------------------------------------------------------------------

-- BootFather Stage 3 Clean-Room Multi-Tenant & Foundation Infra Schema (Dameng DM8)

CREATE TABLE IF NOT EXISTS bf_tenant_account (
    id            BIGINT       NOT NULL PRIMARY KEY,
    tenant_code   VARCHAR2(64)  NOT NULL,
    tenant_name   VARCHAR2(128) NOT NULL,
    contact_name  VARCHAR2(64)           DEFAULT '',
    contact_phone VARCHAR2(32)           DEFAULT '',
    status        VARCHAR2(32)  DEFAULT 'ACTIVE' NOT NULL,
    package_tier  VARCHAR2(32)  DEFAULT 'STANDARD' NOT NULL,
    package_id    BIGINT                DEFAULT NULL,
    max_users     INT          DEFAULT 50 NOT NULL,
    expire_at     TIMESTAMP             DEFAULT NULL,
    created_at    TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by    VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at    TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by    VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted       SMALLINT     DEFAULT 0 NOT NULL,
    version       INT          DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_tenant_account IS 'BootFather 多租户主档表';

CREATE INDEX IF NOT EXISTS idx_bf_tenant_code ON bf_tenant_account (tenant_code);
CREATE INDEX IF NOT EXISTS idx_bf_tenant_status ON bf_tenant_account (status);

CREATE TABLE IF NOT EXISTS bf_infra_dict_type (
    id         BIGINT       NOT NULL PRIMARY KEY,
    tenant_id  BIGINT       DEFAULT 0 NOT NULL,
    dict_code  VARCHAR2(64)  NOT NULL,
    dict_name  VARCHAR2(128) NOT NULL,
    status     VARCHAR2(32)  DEFAULT 'ACTIVE' NOT NULL,
    remark     VARCHAR2(255)          DEFAULT '',
    created_at TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted    SMALLINT     DEFAULT 0 NOT NULL,
    version    INT          DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_infra_dict_type IS 'BootFather 数据字典类型表';

CREATE INDEX IF NOT EXISTS idx_bf_infra_dict_type_code ON bf_infra_dict_type (tenant_id, dict_code);

CREATE TABLE IF NOT EXISTS bf_infra_dict_item (
    id         BIGINT       NOT NULL PRIMARY KEY,
    tenant_id  BIGINT       DEFAULT 0 NOT NULL,
    dict_code  VARCHAR2(64)  NOT NULL,
    item_label VARCHAR2(128) NOT NULL,
    item_value VARCHAR2(128) NOT NULL,
    css_tag    VARCHAR2(32)           DEFAULT 'info',
    sort_order INT          DEFAULT 0 NOT NULL,
    status     VARCHAR2(32)  DEFAULT 'ACTIVE' NOT NULL,
    remark     VARCHAR2(255)          DEFAULT '',
    created_at TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted    SMALLINT     DEFAULT 0 NOT NULL,
    version    INT          DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_infra_dict_item IS 'BootFather 数据字典明细项表';

CREATE INDEX IF NOT EXISTS idx_bf_infra_dict_item_code ON bf_infra_dict_item (tenant_id, dict_code, sort_order);

CREATE TABLE IF NOT EXISTS bf_infra_param (
    id          BIGINT        NOT NULL PRIMARY KEY,
    tenant_id   BIGINT        DEFAULT 0 NOT NULL,
    param_key   VARCHAR2(128)  NOT NULL,
    param_name  VARCHAR2(128)  NOT NULL,
    param_value VARCHAR2(1024) DEFAULT '' NOT NULL,
    category    VARCHAR2(64)   DEFAULT 'SYSTEM' NOT NULL,
    built_in    SMALLINT      DEFAULT 0 NOT NULL,
    remark      VARCHAR2(255)           DEFAULT '',
    created_at  TIMESTAMP     DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by  VARCHAR2(64)   DEFAULT 'system' NOT NULL,
    updated_at  TIMESTAMP     DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by  VARCHAR2(64)   DEFAULT 'system' NOT NULL,
    deleted     SMALLINT      DEFAULT 0 NOT NULL,
    version     INT           DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_infra_param IS 'BootFather 系统动态参数配置表';

CREATE INDEX IF NOT EXISTS idx_bf_infra_param_key ON bf_infra_param (tenant_id, param_key);
CREATE INDEX IF NOT EXISTS idx_bf_infra_param_cat ON bf_infra_param (tenant_id, category);

CREATE TABLE IF NOT EXISTS bf_infra_file_record (
    id               BIGINT       NOT NULL PRIMARY KEY,
    tenant_id        BIGINT       DEFAULT 0 NOT NULL,
    original_name    VARCHAR2(255) NOT NULL,
    object_key       VARCHAR2(512) NOT NULL,
    storage_provider VARCHAR2(80)  DEFAULT 'local' NOT NULL,
    content_type     VARCHAR2(128)          DEFAULT 'application/octet-stream',
    file_size        BIGINT       DEFAULT 0 NOT NULL,
    sha256           VARCHAR2(64)           DEFAULT '',
    created_at       TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by       VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at       TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by       VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted          SMALLINT     DEFAULT 0 NOT NULL,
    version          INT          DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_infra_file_record IS 'BootFather 对象存储文件元数据表';

CREATE INDEX IF NOT EXISTS idx_bf_infra_file_created ON bf_infra_file_record (tenant_id, created_at);

CREATE TABLE IF NOT EXISTS bf_infra_notice (
    id             BIGINT       NOT NULL PRIMARY KEY,
    tenant_id      BIGINT       DEFAULT 0 NOT NULL,
    title          VARCHAR2(255) NOT NULL,
    content        CLOB         NOT NULL,
    notice_type    VARCHAR2(32)  DEFAULT 'ANNOUNCEMENT' NOT NULL,
    publish_status VARCHAR2(32)  DEFAULT 'DRAFT' NOT NULL,
    published_at   TIMESTAMP             DEFAULT NULL,
    created_at     TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by     VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at     TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by     VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted        SMALLINT     DEFAULT 0 NOT NULL,
    version        INT          DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_infra_notice IS 'BootFather 平台通知公告表';

CREATE INDEX IF NOT EXISTS idx_bf_infra_notice_status ON bf_infra_notice (tenant_id, publish_status, created_at);

CREATE TABLE IF NOT EXISTS bf_infra_job_definition (
    id              BIGINT       NOT NULL PRIMARY KEY,
    tenant_id       BIGINT       DEFAULT 0 NOT NULL,
    job_code        VARCHAR2(64)  NOT NULL,
    job_name        VARCHAR2(128) NOT NULL,
    handler_code    VARCHAR2(128) NOT NULL,
    cron_expression VARCHAR2(64)  NOT NULL,
    job_params      VARCHAR2(512)          DEFAULT '',
    status          VARCHAR2(32)  DEFAULT 'ACTIVE' NOT NULL,
    created_at      TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by      VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at      TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by      VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted         SMALLINT     DEFAULT 0 NOT NULL,
    version         INT          DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_infra_job_definition IS 'BootFather 分布式定时任务定义表';

CREATE INDEX IF NOT EXISTS idx_bf_infra_job_code ON bf_infra_job_definition (tenant_id, job_code);

CREATE TABLE IF NOT EXISTS bf_infra_job_execution (
    id             BIGINT        NOT NULL PRIMARY KEY,
    tenant_id      BIGINT        DEFAULT 0 NOT NULL,
    job_id         BIGINT        NOT NULL,
    job_code       VARCHAR2(64)   NOT NULL,
    status         VARCHAR2(32)   DEFAULT 'SUCCESS' NOT NULL,
    duration_ms    BIGINT        DEFAULT 0 NOT NULL,
    output_message VARCHAR2(1024)          DEFAULT '',
    executed_at    TIMESTAMP     DEFAULT CURRENT_TIMESTAMP NOT NULL
);
COMMENT ON TABLE bf_infra_job_execution IS 'BootFather 定时任务执行历史记录表';

CREATE INDEX IF NOT EXISTS idx_bf_infra_job_exec ON bf_infra_job_execution (tenant_id, job_id, executed_at);

-- Seed Tenants (0=Platform Default, 1001=ACME, 1002=GLOBEX)
MERGE INTO bf_tenant_account t
USING (
    SELECT 0 AS id, 'PLATFORM' AS tenant_code, '平台默认租户' AS tenant_name, 'System Admin' AS contact_name, '13800000000' AS contact_phone, 'ACTIVE' AS status, 'ENTERPRISE' AS package_tier, 9999 AS max_users, CAST(NULL AS TIMESTAMP) AS expire_at FROM DUAL
    UNION ALL
    SELECT 1001, 'ACME', '星火科技租户', '张明', '13800131001', 'ACTIVE', 'PRO', 200, TIMESTAMP '2028-12-31 23:59:59' FROM DUAL
    UNION ALL
    SELECT 1002, 'GLOBEX', '远景制造租户', '李华', '13800131002', 'ACTIVE', 'STANDARD', 100, TIMESTAMP '2028-12-31 23:59:59' FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_code, tenant_name, contact_name, contact_phone, status, package_tier, max_users, expire_at)
    VALUES (s.id, s.tenant_code, s.tenant_name, s.contact_name, s.contact_phone, s.status, s.package_tier, s.max_users, s.expire_at);

-- Seed Dict Types & Items
MERGE INTO bf_infra_dict_type t
USING (
    SELECT 700 AS id, 0 AS tenant_id, 'common_status' AS dict_code, '通用启停状态' AS dict_name, 'ACTIVE' AS status, '平台标准启用与停用状态字典' AS remark FROM DUAL
    UNION ALL
    SELECT 701, 0, 'notice_type', '通知公告类型', 'ACTIVE', '平台通知、维护与告警分类' FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, dict_code, dict_name, status, remark)
    VALUES (s.id, s.tenant_id, s.dict_code, s.dict_name, s.status, s.remark);

MERGE INTO bf_infra_dict_item t
USING (
    SELECT 710 AS id, 0 AS tenant_id, 'common_status' AS dict_code, '启用' AS item_label, 'ACTIVE' AS item_value, 'success' AS css_tag, 1 AS sort_order, 'ACTIVE' AS status, '正常运行态' AS remark FROM DUAL
    UNION ALL
    SELECT 711, 0, 'common_status', '停用', 'DISABLED', 'danger', 2, 'ACTIVE', '已停用状态' FROM DUAL
    UNION ALL
    SELECT 712, 0, 'notice_type', '系统公告', 'ANNOUNCEMENT', 'primary', 1, 'ACTIVE', '版本发布与日常通知' FROM DUAL
    UNION ALL
    SELECT 713, 0, 'notice_type', '维护通知', 'MAINTENANCE', 'warning', 2, 'ACTIVE', '计划停机或升级窗口' FROM DUAL
    UNION ALL
    SELECT 714, 0, 'notice_type', '安全告警', 'ALERT', 'danger', 3, 'ACTIVE', '等保安全与紧急提醒' FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, dict_code, item_label, item_value, css_tag, sort_order, status, remark)
    VALUES (s.id, s.tenant_id, s.dict_code, s.item_label, s.item_value, s.css_tag, s.sort_order, s.status, s.remark);

-- Seed Initial Parameters
MERGE INTO bf_infra_param t
USING (
    SELECT 720 AS id, 0 AS tenant_id, 'site.welcome' AS param_key, '平台欢迎语' AS param_name, '欢迎使用 BootFather AI 应用开发底座' AS param_value, 'PLATFORM' AS category, 1 AS built_in, '控制台默认欢迎文案' AS remark FROM DUAL
    UNION ALL
    SELECT 721, 0, 'ai.default.temperature', '默认模型温度系数', '0.7', 'AI', 1, 'AI 对话默认采样温度' FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, param_key, param_name, param_value, category, built_in, remark)
    VALUES (s.id, s.tenant_id, s.param_key, s.param_name, s.param_value, s.category, s.built_in, s.remark);

-- Seed Published Notice
MERGE INTO bf_infra_notice t
USING (
    SELECT 730 AS id, 0 AS tenant_id, 'BootFather v0.3.0 多租户与基础研发设施上线' AS title, '平台已正式启用可开关多租户隔离、数据字典、系统参数（支持 FastExcel 导入导出）、对象存储抽象缝隙与集群安全定时任务。' AS content, 'ANNOUNCEMENT' AS notice_type, 'PUBLISHED' AS publish_status, CURRENT_TIMESTAMP AS published_at FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, title, content, notice_type, publish_status, published_at)
    VALUES (s.id, s.tenant_id, s.title, s.content, s.notice_type, s.publish_status, s.published_at);

-- Seed Built-in Scheduled Job
MERGE INTO bf_infra_job_definition t
USING (
    SELECT 740 AS id, 0 AS tenant_id, 'system.health.digest' AS job_code, '平台健康巡检摘要' AS job_name, 'system.health.digest' AS handler_code, '0 0/30 * * * ?' AS cron_expression, '{"includeMemory":true}' AS job_params, 'ACTIVE' AS status FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, job_code, job_name, handler_code, cron_expression, job_params, status)
    VALUES (s.id, s.tenant_id, s.job_code, s.job_name, s.handler_code, s.cron_expression, s.job_params, s.status);

-- Seed Permissions & Sidebar Menus (330..346, sort_order=20 after iam:system=10)
MERGE INTO bf_iam_permission t
USING (
    SELECT 330 AS id, 0 AS tenant_id, 0 AS parent_id, 'infra:root' AS perm_code, '平台治理与设施' AS perm_name, 'DIRECTORY' AS perm_type, '/infra' AS route_path, CAST(NULL AS VARCHAR2(255)) AS component_path, 'Sliders' AS icon, 20 AS sort_order, 1 AS visible, 'ACTIVE' AS status FROM DUAL
    UNION ALL
    SELECT 331, 0, 330, 'tenant:manage:read', '租户管理', 'MENU', '/tenants', 'infra/TenantsView', 'Building', 1, 1, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 332, 0, 330, 'infra:dict:read', '数据字典', 'MENU', '/infra/dicts', 'infra/DictsView', 'BookOpen', 2, 1, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 333, 0, 330, 'infra:param:read', '系统参数', 'MENU', '/infra/params', 'infra/ParamsView', 'SlidersHorizontal', 3, 1, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 334, 0, 330, 'infra:file:read', '文件存储', 'MENU', '/infra/files', 'infra/FilesView', 'FolderOpen', 4, 1, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 335, 0, 330, 'infra:notice:read', '通知公告', 'MENU', '/infra/notices', 'infra/NoticesView', 'Bell', 5, 1, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 336, 0, 330, 'infra:job:read', '定时任务', 'MENU', '/infra/jobs', 'infra/JobsView', 'Clock', 6, 1, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 341, 0, 331, 'tenant:manage:write', '租户维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 342, 0, 332, 'infra:dict:write', '字典维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 343, 0, 333, 'infra:param:write', '参数维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 344, 0, 334, 'infra:file:write', '文件维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 345, 0, 335, 'infra:notice:write', '公告维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 346, 0, 336, 'infra:job:write', '任务维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE' FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, parent_id, perm_code, perm_name, perm_type, route_path, component_path, icon, sort_order, visible, status)
    VALUES (s.id, s.tenant_id, s.parent_id, s.perm_code, s.perm_name, s.perm_type, s.route_path, s.component_path, s.icon, s.sort_order, s.visible, s.status);


-- ----------------------------------------------------------------------------
-- Section 4: V4__init_ai_gateway.sql (Dameng DM8)
-- ----------------------------------------------------------------------------

-- BootFather Stage 4 Clean-Room AI Gateway, Guardrails & Event Audit Schema (Dameng DM8)

CREATE TABLE IF NOT EXISTS bf_ai_provider (
    id                BIGINT       NOT NULL PRIMARY KEY,
    tenant_id         BIGINT       DEFAULT 0 NOT NULL,
    provider_code     VARCHAR2(64)  NOT NULL,
    provider_name     VARCHAR2(128) NOT NULL,
    provider_type     VARCHAR2(32)  NOT NULL,
    base_url          VARCHAR2(512)          DEFAULT '',
    api_key_encrypted VARCHAR2(512)          DEFAULT '',
    default_model     VARCHAR2(128) NOT NULL,
    priority          INT          DEFAULT 50 NOT NULL,
    enabled           SMALLINT     DEFAULT 1 NOT NULL,
    timeout_seconds     INT            DEFAULT 60 NOT NULL,
    input_price_per_1m  DECIMAL(12, 4) DEFAULT 0.0000 NOT NULL,
    output_price_per_1m DECIMAL(12, 4) DEFAULT 0.0000 NOT NULL,
    remark              VARCHAR2(255)           DEFAULT '',
    created_at        TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by        VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at        TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by        VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted           SMALLINT     DEFAULT 0 NOT NULL,
    version           INT          DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_ai_provider IS 'BootFather AI 大模型提供方与路由配置表';

CREATE INDEX IF NOT EXISTS idx_bf_ai_provider_code ON bf_ai_provider (tenant_id, provider_code);
CREATE INDEX IF NOT EXISTS idx_bf_ai_provider_route ON bf_ai_provider (tenant_id, enabled, priority);

CREATE TABLE IF NOT EXISTS bf_ai_conversation (
    id            BIGINT       NOT NULL PRIMARY KEY,
    tenant_id     BIGINT       DEFAULT 0 NOT NULL,
    user_id       BIGINT       NOT NULL,
    department_id BIGINT       DEFAULT 0 NOT NULL,
    title         VARCHAR2(255) DEFAULT '新建对话' NOT NULL,
    provider_code VARCHAR2(64)           DEFAULT '',
    model_name    VARCHAR2(128)          DEFAULT '',
    message_count INT          DEFAULT 0 NOT NULL,
    created_at    TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by    VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at    TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by    VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted       SMALLINT     DEFAULT 0 NOT NULL,
    version       INT          DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_ai_conversation IS 'BootFather AI 多轮对话会话表';

CREATE INDEX IF NOT EXISTS idx_bf_ai_conv_user ON bf_ai_conversation (tenant_id, user_id, updated_at);

CREATE TABLE IF NOT EXISTS bf_ai_message (
    id                 BIGINT       NOT NULL PRIMARY KEY,
    tenant_id          BIGINT       DEFAULT 0 NOT NULL,
    conversation_id    BIGINT       NOT NULL,
    role               VARCHAR2(32)  NOT NULL,
    content            CLOB         NOT NULL,
    provider_code      VARCHAR2(64)           DEFAULT '',
    model_name         VARCHAR2(128)          DEFAULT '',
    prompt_tokens      INT          DEFAULT 0 NOT NULL,
    completion_tokens  INT          DEFAULT 0 NOT NULL,
    pii_redacted_count INT          DEFAULT 0 NOT NULL,
    created_at         TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL
);
COMMENT ON TABLE bf_ai_message IS 'BootFather AI 对话消息明细表（仅追加）';

CREATE INDEX IF NOT EXISTS idx_bf_ai_msg_conv ON bf_ai_message (tenant_id, conversation_id, created_at);

CREATE TABLE IF NOT EXISTS bf_ai_event_log (
    id                 BIGINT        NOT NULL PRIMARY KEY,
    tenant_id          BIGINT        DEFAULT 0 NOT NULL,
    trace_id           VARCHAR2(64)   DEFAULT '' NOT NULL,
    conversation_id    BIGINT                 DEFAULT NULL,
    user_id            BIGINT                 DEFAULT NULL,
    username           VARCHAR2(64)            DEFAULT '',
    department_id      BIGINT        DEFAULT 0 NOT NULL,
    provider_code      VARCHAR2(64)            DEFAULT '',
    model_name         VARCHAR2(128)           DEFAULT '',
    sanitized_input    CLOB          NOT NULL,
    model_output       CLOB          NOT NULL,
    guard_summary      VARCHAR2(512)           DEFAULT '',
    pii_redacted_count INT           DEFAULT 0 NOT NULL,
    prompt_tokens      INT           DEFAULT 0 NOT NULL,
    completion_tokens  INT           DEFAULT 0 NOT NULL,
    total_tokens       INT           DEFAULT 0 NOT NULL,
    latency_ms         BIGINT        DEFAULT 0 NOT NULL,
    status             VARCHAR2(32)   DEFAULT 'SUCCESS' NOT NULL,
    error_message      VARCHAR2(1024)          DEFAULT '',
    fallback_used      SMALLINT      DEFAULT 0 NOT NULL,
    created_at         TIMESTAMP     DEFAULT CURRENT_TIMESTAMP NOT NULL
);
COMMENT ON TABLE bf_ai_event_log IS 'BootFather 不可篡改 AI 事件流审计表（Model-Visible <=> Logged）';

CREATE INDEX IF NOT EXISTS idx_bf_ai_event_created ON bf_ai_event_log (tenant_id, created_at);
CREATE INDEX IF NOT EXISTS idx_bf_ai_event_user ON bf_ai_event_log (tenant_id, user_id, created_at);
CREATE INDEX IF NOT EXISTS idx_bf_ai_event_status ON bf_ai_event_log (tenant_id, status);

CREATE TABLE IF NOT EXISTS bf_ai_quota_policy (
    id                  BIGINT       NOT NULL PRIMARY KEY,
    tenant_id           BIGINT       DEFAULT 0 NOT NULL,
    department_id       BIGINT       DEFAULT 0 NOT NULL,
    daily_token_limit   BIGINT       DEFAULT 500000 NOT NULL,
    monthly_token_limit BIGINT       DEFAULT 10000000 NOT NULL,
    enabled             SMALLINT     DEFAULT 1 NOT NULL,
    remark              VARCHAR2(255)          DEFAULT '',
    created_at          TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by          VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at          TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by          VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted             SMALLINT     DEFAULT 0 NOT NULL,
    version             INT          DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_ai_quota_policy IS 'BootFather 部门与租户 AI Token 配额策略表';

CREATE INDEX IF NOT EXISTS idx_bf_ai_quota_dept ON bf_ai_quota_policy (tenant_id, department_id);

CREATE TABLE IF NOT EXISTS bf_ai_usage_ledger (
    id                BIGINT       NOT NULL PRIMARY KEY,
    tenant_id         BIGINT       DEFAULT 0 NOT NULL,
    user_id           BIGINT       NOT NULL,
    department_id     BIGINT       DEFAULT 0 NOT NULL,
    provider_code     VARCHAR2(64)  NOT NULL,
    model_name        VARCHAR2(128) NOT NULL,
    prompt_tokens     INT          DEFAULT 0 NOT NULL,
    completion_tokens INT          DEFAULT 0 NOT NULL,
    total_tokens      INT          DEFAULT 0 NOT NULL,
    usage_date        DATE         NOT NULL,
    created_at        TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL
);
COMMENT ON TABLE bf_ai_usage_ledger IS 'BootFather AI Token 用量核算账本表';

CREATE INDEX IF NOT EXISTS idx_bf_ai_usage_date_dept ON bf_ai_usage_ledger (tenant_id, usage_date, department_id);
CREATE INDEX IF NOT EXISTS idx_bf_ai_usage_model ON bf_ai_usage_ledger (tenant_id, provider_code, model_name);

-- Seed Model Providers (offline-mock enabled by default for zero-key out-of-the-box experience)
MERGE INTO bf_ai_provider t
USING (
    SELECT 800 AS id, 0 AS tenant_id, 'offline-mock' AS provider_code, '离线安全演示模型（零外呼）' AS provider_name, 'OFFLINE_MOCK' AS provider_type, 'local://offline-mock' AS base_url, '' AS api_key_encrypted, 'bootfather-offline-v1' AS default_model, 100 AS priority, 1 AS enabled, 30 AS timeout_seconds, '内置零外呼确定性演示模型，无 API Key 即可验证护栏、SSE 与事件审计' AS remark FROM DUAL
    UNION ALL
    SELECT 801, 0, 'deepseek-chat', 'DeepSeek 官方模型', 'DEEPSEEK', 'https://api.deepseek.com', '', 'deepseek-chat', 10, 0, 60, 'DeepSeek-V3/R1 官方接口，填入密钥后启用' FROM DUAL
    UNION ALL
    SELECT 802, 0, 'dashscope-qwen', '阿里云百炼通义千问', 'DASHSCOPE', 'https://dashscope.aliyuncs.com', '', 'qwen-plus', 20, 0, 60, 'Spring AI Alibaba DashScope 原生适配，填入密钥后启用' FROM DUAL
    UNION ALL
    SELECT 803, 0, 'volcengine-doubao', '火山方舟豆包大模型', 'VOLCENGINE', 'https://ark.cn-beijing.volces.com/api/v3', '', 'doubao-1-5-pro-32k', 30, 0, 60, 'OpenAI 兼容协议直连火山方舟 Ark 接入点' FROM DUAL
    UNION ALL
    SELECT 804, 0, 'ollama-local', 'Ollama 本地私有化模型', 'OLLAMA', 'http://127.0.0.1:11434', '', 'qwen2.5:7b', 40, 0, 120, '局域网私有部署 Ollama，无需公网出站' FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, provider_code, provider_name, provider_type, base_url, api_key_encrypted, default_model, priority, enabled, timeout_seconds, remark)
    VALUES (s.id, s.tenant_id, s.provider_code, s.provider_name, s.provider_type, s.base_url, s.api_key_encrypted, s.default_model, s.priority, s.enabled, s.timeout_seconds, s.remark);

-- Seed Default Tenant Global Quota Policy
MERGE INTO bf_ai_quota_policy t
USING (
    SELECT 810 AS id, 0 AS tenant_id, 0 AS department_id, 500000 AS daily_token_limit, 10000000 AS monthly_token_limit, 1 AS enabled, '默认租户全局 AI Token 日/月配额策略' AS remark FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, department_id, daily_token_limit, monthly_token_limit, enabled, remark)
    VALUES (s.id, s.tenant_id, s.department_id, s.daily_token_limit, s.monthly_token_limit, s.enabled, s.remark);

-- Seed AI Governance Permissions & Sidebar Menus (360..366)
MERGE INTO bf_iam_permission t
USING (
    SELECT 360 AS id, 0 AS tenant_id, 0 AS parent_id, 'ai:root' AS perm_code, 'AI 治理中台' AS perm_name, 'DIRECTORY' AS perm_type, '/ai' AS route_path, CAST(NULL AS VARCHAR2(255)) AS component_path, 'Bot' AS icon, 30 AS sort_order, 1 AS visible, 'ACTIVE' AS status FROM DUAL
    UNION ALL
    SELECT 361, 0, 360, 'ai:chat:use', 'AI 对话工作台', 'MENU', '/ai/chat', 'ai/AiChatView', 'MessageSquare', 1, 1, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 362, 0, 360, 'ai:provider:read', '模型网关与路由', 'MENU', '/ai/models', 'ai/AiModelsView', 'Cpu', 2, 1, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 363, 0, 360, 'ai:audit:read', 'AI 审计与配额', 'MENU', '/ai/governance', 'ai/AiGovernanceView', 'ShieldAlert', 3, 1, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 364, 0, 362, 'ai:provider:write', '模型配置维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 365, 0, 363, 'ai:quota:read', '配额策略查看', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 366, 0, 363, 'ai:quota:write', '配额策略维护', 'BUTTON', NULL, NULL, NULL, 2, 0, 'ACTIVE' FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, parent_id, perm_code, perm_name, perm_type, route_path, component_path, icon, sort_order, visible, status)
    VALUES (s.id, s.tenant_id, s.parent_id, s.perm_code, s.perm_name, s.perm_type, s.route_path, s.component_path, s.icon, s.sort_order, s.visible, s.status);

-- Grant AI Chat Workspace access to DEPT_MANAGER (201) and STAFF_MEMBER (202)
MERGE INTO bf_iam_role_permission t
USING (
    SELECT 520 AS id, 0 AS tenant_id, 201 AS role_id, 360 AS permission_id FROM DUAL
    UNION ALL
    SELECT 521, 0, 201, 361 FROM DUAL
    UNION ALL
    SELECT 522, 0, 202, 360 FROM DUAL
    UNION ALL
    SELECT 523, 0, 202, 361 FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, role_id, permission_id)
    VALUES (s.id, s.tenant_id, s.role_id, s.permission_id);


-- ----------------------------------------------------------------------------
-- Section 5: V5__init_ai_rag.sql (Dameng DM8)
-- ----------------------------------------------------------------------------

-- BootFather Stage 5 Clean-Room Permission-Aware AI RAG Schema (Dameng DM8)
CREATE TABLE IF NOT EXISTS bf_rag_knowledge_base (
    id                   BIGINT       NOT NULL PRIMARY KEY,
    tenant_id            BIGINT       DEFAULT 0 NOT NULL,
    kb_code              VARCHAR2(64)  NOT NULL,
    kb_name              VARCHAR2(128) NOT NULL,
    description          VARCHAR2(512)          DEFAULT '',
    department_id        BIGINT       DEFAULT 0 NOT NULL,
    visibility_scope     VARCHAR2(32)  DEFAULT 'DEPARTMENT' NOT NULL,
    allowed_roles        VARCHAR2(512)          DEFAULT '',
    owner_user_id        BIGINT       DEFAULT 0 NOT NULL,
    embedding_provider   VARCHAR2(64)  DEFAULT 'deterministic-hash-256' NOT NULL,
    embedding_dimensions INT          DEFAULT 256 NOT NULL,
    chunk_size           INT          DEFAULT 500 NOT NULL,
    chunk_overlap        INT          DEFAULT 80 NOT NULL,
    document_count       INT          DEFAULT 0 NOT NULL,
    chunk_count          INT          DEFAULT 0 NOT NULL,
    status               VARCHAR2(32)  DEFAULT 'ACTIVE' NOT NULL,
    created_at           TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by           VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at           TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by           VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted              SMALLINT     DEFAULT 0 NOT NULL,
    version              INT          DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_rag_knowledge_base IS 'BootFather 权限感知 RAG 知识库定义表';

CREATE INDEX IF NOT EXISTS idx_bf_rag_kb_code ON bf_rag_knowledge_base (tenant_id, kb_code);
CREATE INDEX IF NOT EXISTS idx_bf_rag_kb_scope ON bf_rag_knowledge_base (tenant_id, visibility_scope, department_id);

CREATE TABLE IF NOT EXISTS bf_rag_document (
    id                BIGINT       NOT NULL PRIMARY KEY,
    tenant_id         BIGINT       DEFAULT 0 NOT NULL,
    kb_id             BIGINT       NOT NULL,
    title             VARCHAR2(255) NOT NULL,
    source_type       VARCHAR2(32)  DEFAULT 'TEXT' NOT NULL,
    original_filename VARCHAR2(255)          DEFAULT '',
    content_type      VARCHAR2(128)          DEFAULT 'text/plain',
    file_size         BIGINT       DEFAULT 0 NOT NULL,
    content_sha256    VARCHAR2(64)           DEFAULT '',
    department_id     BIGINT       DEFAULT 0 NOT NULL,
    visibility_scope  VARCHAR2(32)  DEFAULT 'DEPARTMENT' NOT NULL,
    allowed_roles     VARCHAR2(512)          DEFAULT '',
    owner_user_id     BIGINT       DEFAULT 0 NOT NULL,
    chunk_count       INT          DEFAULT 0 NOT NULL,
    char_count        INT          DEFAULT 0 NOT NULL,
    index_status      VARCHAR2(32)  DEFAULT 'INDEXED' NOT NULL,
    error_message     VARCHAR2(512)          DEFAULT '',
    created_at        TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by        VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at        TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by        VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted           SMALLINT     DEFAULT 0 NOT NULL,
    version           INT          DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_rag_document IS 'BootFather 权限感知 RAG 知识库文档表';

CREATE INDEX IF NOT EXISTS idx_bf_rag_doc_kb ON bf_rag_document (tenant_id, kb_id, deleted);
CREATE INDEX IF NOT EXISTS idx_bf_rag_doc_scope ON bf_rag_document (tenant_id, visibility_scope, department_id);

CREATE TABLE IF NOT EXISTS bf_rag_chunk (
    id               BIGINT       NOT NULL PRIMARY KEY,
    tenant_id        BIGINT       DEFAULT 0 NOT NULL,
    kb_id            BIGINT       NOT NULL,
    document_id      BIGINT       NOT NULL,
    document_title   VARCHAR2(255) DEFAULT '' NOT NULL,
    chunk_index      INT          DEFAULT 0 NOT NULL,
    content          CLOB         NOT NULL,
    token_count      INT          DEFAULT 0 NOT NULL,
    department_id    BIGINT       DEFAULT 0 NOT NULL,
    visibility_scope VARCHAR2(32)  DEFAULT 'DEPARTMENT' NOT NULL,
    allowed_roles    VARCHAR2(512)          DEFAULT '',
    owner_user_id    BIGINT       DEFAULT 0 NOT NULL,
    embedding_json   CLOB         NOT NULL,
    deleted          SMALLINT     DEFAULT 0 NOT NULL,
    created_at       TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL
);
COMMENT ON TABLE bf_rag_chunk IS 'BootFather 权限感知 RAG 向量切片表（达梦 DM8 兼容模式）';

CREATE INDEX IF NOT EXISTS idx_bf_rag_chunk_kb_scope
    ON bf_rag_chunk (tenant_id, deleted, kb_id, visibility_scope, department_id);
CREATE INDEX IF NOT EXISTS idx_bf_rag_chunk_doc
    ON bf_rag_chunk (tenant_id, document_id);
-- Seed Permission-Aware Knowledge Bases (7001..7003)
MERGE INTO bf_rag_knowledge_base t
USING (
    SELECT 7001 AS id, 0 AS tenant_id, 'eng-tech-kb' AS kb_code, '研发架构知识库' AS kb_name, '研发工程中心内部架构规范、设计决策与核心密钥管理文档（仅研发部门及超管可见）' AS description, 101 AS department_id, 'DEPARTMENT' AS visibility_scope, '' AS allowed_roles, 400 AS owner_user_id, 'deterministic-hash-256' AS embedding_provider, 256 AS embedding_dimensions, 500 AS chunk_size, 80 AS chunk_overlap, 0 AS document_count, 0 AS chunk_count, 'ACTIVE' AS status FROM DUAL
    UNION ALL
    SELECT 7002, 0, 'fin-compliance-kb', '财务合规知识库', '财务合规中心薪酬制度、审计内控与报销红线文档（仅财务部门及超管可见）', 102, 'DEPARTMENT', '', 400, 'deterministic-hash-256', 256, 500, 80, 0, 0, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 7003, 0, 'company-handbook-kb', '全员通用手册库', '公司全员入职指南、安全基线与公开制度文档（租户内全员可见）', 100, 'PUBLIC', '', 400, 'deterministic-hash-256', 256, 500, 80, 0, 0, 'ACTIVE' FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, kb_code, kb_name, description, department_id, visibility_scope, allowed_roles, owner_user_id, embedding_provider, embedding_dimensions, chunk_size, chunk_overlap, document_count, chunk_count, status)
    VALUES (s.id, s.tenant_id, s.kb_code, s.kb_name, s.description, s.department_id, s.visibility_scope, s.allowed_roles, s.owner_user_id, s.embedding_provider, s.embedding_dimensions, s.chunk_size, s.chunk_overlap, s.document_count, s.chunk_count, s.status);

-- Seed RAG Permissions & Sidebar Menu (370..371 under ai:root=360)
MERGE INTO bf_iam_permission t
USING (
    SELECT 370 AS id, 0 AS tenant_id, 360 AS parent_id, 'ai:rag:read' AS perm_code, '权限知识库' AS perm_name, 'MENU' AS perm_type, '/ai/rag' AS route_path, 'ai/AiRagView' AS component_path, 'BookMarked' AS icon, 4 AS sort_order, 1 AS visible, 'ACTIVE' AS status FROM DUAL
    UNION ALL
    SELECT 371, 0, 370, 'ai:rag:write', '知识库维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE' FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, parent_id, perm_code, perm_name, perm_type, route_path, component_path, icon, sort_order, visible, status)
    VALUES (s.id, s.tenant_id, s.parent_id, s.perm_code, s.perm_name, s.perm_type, s.route_path, s.component_path, s.icon, s.sort_order, s.visible, s.status);

-- Grant ai:rag:read (370) to DEPT_MANAGER (201) and STAFF_MEMBER (202)
MERGE INTO bf_iam_role_permission t
USING (
    SELECT 524 AS id, 0 AS tenant_id, 201 AS role_id, 370 AS permission_id FROM DUAL
    UNION ALL
    SELECT 525, 0, 202, 370 FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, role_id, permission_id)
    VALUES (s.id, s.tenant_id, s.role_id, s.permission_id);


-- ----------------------------------------------------------------------------
-- Section 6: V6__init_ai_mcp_agent.sql (Dameng DM8)
-- ----------------------------------------------------------------------------

-- BootFather Stage 6 Clean-Room Controlled Bidirectional MCP & Agent Workflow Checkpoint Schema (Dameng DM8)

CREATE TABLE IF NOT EXISTS bf_ai_mcp_server (
    id                    BIGINT       NOT NULL PRIMARY KEY,
    tenant_id             BIGINT       DEFAULT 0 NOT NULL,
    server_code           VARCHAR2(64)  NOT NULL,
    server_name           VARCHAR2(128) NOT NULL,
    endpoint_url          VARCHAR2(512) NOT NULL,
    transport_type        VARCHAR2(32)  DEFAULT 'HTTP_JSONRPC' NOT NULL,
    auth_header_encrypted VARCHAR2(512)          DEFAULT '',
    enabled               SMALLINT     DEFAULT 1 NOT NULL,
    timeout_seconds       INT          DEFAULT 30 NOT NULL,
    max_steps             INT          DEFAULT 5 NOT NULL,
    remark                VARCHAR2(255)          DEFAULT '',
    created_at            TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by            VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at            TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by            VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted               SMALLINT     DEFAULT 0 NOT NULL,
    version               INT          DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_ai_mcp_server IS 'BootFather 外部 MCP Server 连接注册表';

CREATE INDEX IF NOT EXISTS idx_bf_ai_mcp_server_code ON bf_ai_mcp_server (tenant_id, server_code);
CREATE INDEX IF NOT EXISTS idx_bf_ai_mcp_server_enabled ON bf_ai_mcp_server (tenant_id, enabled);

CREATE TABLE IF NOT EXISTS bf_ai_workflow_def (
    id                    BIGINT       NOT NULL PRIMARY KEY,
    tenant_id             BIGINT       DEFAULT 0 NOT NULL,
    workflow_code         VARCHAR2(64)  NOT NULL,
    workflow_name         VARCHAR2(128) NOT NULL,
    description           VARCHAR2(512)          DEFAULT '',
    nodes_json            CLOB         NOT NULL,
    max_steps             INT          DEFAULT 10 NOT NULL,
    default_provider_code VARCHAR2(64)           DEFAULT '',
    status                VARCHAR2(32)  DEFAULT 'ACTIVE' NOT NULL,
    created_at            TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by            VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at            TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by            VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted               SMALLINT     DEFAULT 0 NOT NULL,
    version               INT          DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_ai_workflow_def IS 'BootFather Agent 状态图工作流定义表';

CREATE INDEX IF NOT EXISTS idx_bf_ai_wf_def_code ON bf_ai_workflow_def (tenant_id, workflow_code);

CREATE TABLE IF NOT EXISTS bf_ai_workflow_run (
    id                      BIGINT       NOT NULL PRIMARY KEY,
    tenant_id               BIGINT       DEFAULT 0 NOT NULL,
    run_id                  VARCHAR2(64)  NOT NULL,
    workflow_id             BIGINT       NOT NULL,
    workflow_code           VARCHAR2(64)  NOT NULL,
    workflow_name           VARCHAR2(128) DEFAULT '' NOT NULL,
    engine_name             VARCHAR2(64)  DEFAULT 'SPRING_AI_ALIBABA_GRAPH' NOT NULL,
    status                  VARCHAR2(32)  DEFAULT 'RUNNING' NOT NULL,
    current_node_id         VARCHAR2(64)           DEFAULT '',
    steps_executed          INT          DEFAULT 0 NOT NULL,
    input_prompt            CLOB         NOT NULL,
    output_summary          CLOB         NOT NULL,
    final_state_json        CLOB         NOT NULL,
    provider_code           VARCHAR2(64)           DEFAULT '',
    model_name              VARCHAR2(128)          DEFAULT '',
    triggered_by_user_id    BIGINT       DEFAULT 0 NOT NULL,
    triggered_by_username   VARCHAR2(64)           DEFAULT '',
    department_id           BIGINT       DEFAULT 0 NOT NULL,
    started_at              TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    completed_at            TIMESTAMP             DEFAULT NULL,
    created_at              TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by              VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at              TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by              VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted                 SMALLINT     DEFAULT 0 NOT NULL,
    version                 INT          DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_ai_workflow_run IS 'BootFather Agent 工作流运行实例表';

CREATE INDEX IF NOT EXISTS idx_bf_ai_wf_run_id ON bf_ai_workflow_run (tenant_id, run_id);
CREATE INDEX IF NOT EXISTS idx_bf_ai_wf_run_wf ON bf_ai_workflow_run (tenant_id, workflow_id, started_at);

CREATE TABLE IF NOT EXISTS bf_ai_workflow_checkpoint (
    id                BIGINT        NOT NULL PRIMARY KEY,
    tenant_id         BIGINT        DEFAULT 0 NOT NULL,
    run_id            VARCHAR2(64)   NOT NULL,
    workflow_id       BIGINT        NOT NULL,
    step_index        INT           DEFAULT 0 NOT NULL,
    node_id           VARCHAR2(64)   NOT NULL,
    node_name         VARCHAR2(128)  DEFAULT '' NOT NULL,
    node_type         VARCHAR2(32)   DEFAULT '' NOT NULL,
    checkpoint_status VARCHAR2(32)   DEFAULT 'COMPLETED' NOT NULL,
    state_json        CLOB          NOT NULL,
    note              VARCHAR2(1024)          DEFAULT '',
    created_at        TIMESTAMP     DEFAULT CURRENT_TIMESTAMP NOT NULL
);
COMMENT ON TABLE bf_ai_workflow_checkpoint IS 'BootFather Agent 工作流持久化 Checkpoint 快照表（仅追加）';

CREATE INDEX IF NOT EXISTS idx_bf_ai_wf_cp_run_step ON bf_ai_workflow_checkpoint (tenant_id, run_id, step_index);

-- Seed Demo Workflow 8001: enterprise-incident-triage
MERGE INTO bf_ai_workflow_def t
USING (
    SELECT 8001 AS id, 0 AS tenant_id, 'enterprise-incident-triage' AS workflow_code, '企业级事件研判与审批工作流' AS workflow_name, '标准四段式企业安全/业务事件处置图：护栏脱敏检查 -> 权限知识库检索增强 -> 人工合规审批 Checkpoint 暂停 -> 大模型综合研判报告' AS description, '[{"nodeId":"guard_check","nodeName":"安全护栏与脱敏检查","nodeType":"GUARD_CHECK","config":{},"interruptBefore":false},{"nodeId":"rag_enrich","nodeName":"权限知识库上下文增强","nodeType":"RAG_ENRICH","config":{"topK":3},"interruptBefore":false},{"nodeId":"human_review_gate","nodeName":"人工合规审批闸门","nodeType":"HUMAN_APPROVAL","config":{"approverRole":"SUPER_ADMIN"},"interruptBefore":true},{"nodeId":"final_report","nodeName":"大模型综合研判报告","nodeType":"LLM_SYNTHESIZE","config":{"systemPrompt":"你是企业级安全事件研判专家，请结合护栏检查结果、授权知识库上下文与人工审批意见输出结构化处置方案。"},"interruptBefore":false}]' AS nodes_json, 10 AS max_steps, '' AS default_provider_code, 'ACTIVE' AS status FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, workflow_code, workflow_name, description, nodes_json, max_steps, default_provider_code, status)
    VALUES (s.id, s.tenant_id, s.workflow_code, s.workflow_name, s.description, s.nodes_json, s.max_steps, s.default_provider_code, s.status);

-- Seed MCP & Agent Workflow Permissions & Sidebar Menus (372..375 under ai:root=360)
MERGE INTO bf_iam_permission t
USING (
    SELECT 372 AS id, 0 AS tenant_id, 360 AS parent_id, 'ai:mcp:use' AS perm_code, 'MCP 工具中心' AS perm_name, 'MENU' AS perm_type, '/ai/mcp' AS route_path, 'ai/AiMcpView' AS component_path, 'Wrench' AS icon, 5 AS sort_order, 1 AS visible, 'ACTIVE' AS status FROM DUAL
    UNION ALL
    SELECT 373, 0, 372, 'ai:mcp:manage', 'MCP 服务管理', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 374, 0, 360, 'ai:workflow:read', 'Agent 工作流', 'MENU', '/ai/workflows', 'ai/AiWorkflowsView', 'GitBranch', 6, 1, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 375, 0, 374, 'ai:workflow:write', '工作流编排', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE' FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, parent_id, perm_code, perm_name, perm_type, route_path, component_path, icon, sort_order, visible, status)
    VALUES (s.id, s.tenant_id, s.parent_id, s.perm_code, s.perm_name, s.perm_type, s.route_path, s.component_path, s.icon, s.sort_order, s.visible, s.status);

-- Grant ai:mcp:use (372) & ai:workflow:read (374) to DEPT_MANAGER (201) and STAFF_MEMBER (202)
MERGE INTO bf_iam_role_permission t
USING (
    SELECT 526 AS id, 0 AS tenant_id, 201 AS role_id, 372 AS permission_id FROM DUAL
    UNION ALL
    SELECT 527, 0, 201, 374 FROM DUAL
    UNION ALL
    SELECT 528, 0, 202, 372 FROM DUAL
    UNION ALL
    SELECT 529, 0, 202, 374 FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, role_id, permission_id)
    VALUES (s.id, s.tenant_id, s.role_id, s.permission_id);


-- ----------------------------------------------------------------------------
-- Section 7: V7__init_lowcode_codegen.sql (Dameng DM8)
-- ----------------------------------------------------------------------------

-- BootFather Stage 7 Clean-Room Low-Code Dynamic Form Engine & Full-Stack Codegen Schema (Dameng DM8)

CREATE TABLE IF NOT EXISTS bf_lc_form_schema (
    id               BIGINT       NOT NULL PRIMARY KEY,
    tenant_id        BIGINT       DEFAULT 0 NOT NULL,
    form_code        VARCHAR2(64)  NOT NULL,
    form_name        VARCHAR2(128) NOT NULL,
    description      VARCHAR2(512)          DEFAULT '',
    schema_json      CLOB         NOT NULL,
    status           VARCHAR2(32)  DEFAULT 'ACTIVE' NOT NULL,
    submission_count      INT          DEFAULT 0 NOT NULL,
    workflow_process_code VARCHAR2(64)          DEFAULT '',
    created_at            TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by       VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at       TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by       VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted          SMALLINT     DEFAULT 0 NOT NULL,
    version          INT          DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_lc_form_schema IS 'BootFather 轻量化 JSON Schema 动态表单定义表';

CREATE INDEX IF NOT EXISTS idx_bf_lc_form_code ON bf_lc_form_schema (tenant_id, form_code);
CREATE INDEX IF NOT EXISTS idx_bf_lc_form_status ON bf_lc_form_schema (tenant_id, status);

CREATE TABLE IF NOT EXISTS bf_lc_form_submission (
    id             BIGINT       NOT NULL PRIMARY KEY,
    tenant_id      BIGINT       DEFAULT 0 NOT NULL,
    form_id        BIGINT       NOT NULL,
    form_code      VARCHAR2(64)  NOT NULL,
    data_json      CLOB         NOT NULL,
    submitter_id   BIGINT       DEFAULT 0 NOT NULL,
    submitter_name       VARCHAR2(64)  DEFAULT '' NOT NULL,
    workflow_instance_no VARCHAR2(64)           DEFAULT '',
    created_at           TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by     VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at     TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by     VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted        SMALLINT     DEFAULT 0 NOT NULL,
    version        INT          DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_lc_form_submission IS 'BootFather 动态表单业务填报记录表';

CREATE INDEX IF NOT EXISTS idx_bf_lc_sub_form ON bf_lc_form_submission (tenant_id, form_id, created_at);
CREATE INDEX IF NOT EXISTS idx_bf_lc_sub_user ON bf_lc_form_submission (tenant_id, submitter_id);

CREATE TABLE IF NOT EXISTS bf_codegen_blueprint (
    id                BIGINT       NOT NULL PRIMARY KEY,
    tenant_id         BIGINT       DEFAULT 0 NOT NULL,
    blueprint_code    VARCHAR2(64)  NOT NULL,
    module_name       VARCHAR2(64)  NOT NULL,
    package_name      VARCHAR2(128) NOT NULL,
    entity_name       VARCHAR2(64)  NOT NULL,
    table_name        VARCHAR2(64)  NOT NULL,
    business_title    VARCHAR2(128) NOT NULL,
    permission_prefix VARCHAR2(64)  NOT NULL,
    author            VARCHAR2(64)  DEFAULT 'BootFather Codegen' NOT NULL,
    columns_json      CLOB         NOT NULL,
    status            VARCHAR2(32)  DEFAULT 'ACTIVE' NOT NULL,
    created_at        TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by        VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at        TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by        VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted           SMALLINT     DEFAULT 0 NOT NULL,
    version           INT          DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_codegen_blueprint IS 'BootFather 全栈代码生成蓝图定义表';

CREATE INDEX IF NOT EXISTS idx_bf_codegen_bp_code ON bf_codegen_blueprint (tenant_id, blueprint_code);
CREATE INDEX IF NOT EXISTS idx_bf_codegen_bp_table ON bf_codegen_blueprint (tenant_id, table_name);

-- Seed Dynamic Form 9001: asset-requisition
MERGE INTO bf_lc_form_schema t
USING (
    SELECT 9001 AS id, 0 AS tenant_id, 'asset-requisition' AS form_code, '企业资产领用申请表' AS form_name, '标准企业 IT 办公资产与固定资产领用申请单，支持领用数量范围校验、手机号/邮箱校验及加急标识' AS description, '{"formCode":"asset-requisition","formName":"企业资产领用申请表","description":"标准企业 IT 办公资产与固定资产领用申请单","fields":[{"fieldKey":"applicantName","label":"领用人姓名","fieldType":"TEXT","required":true,"placeholder":"请输入领用人真实姓名","defaultValue":null,"options":null,"minLength":2,"maxLength":64,"min":null,"max":null},{"fieldKey":"assetName","label":"资产名称","fieldType":"TEXT","required":true,"placeholder":"例如 MacBook Pro 16","defaultValue":null,"options":null,"minLength":2,"maxLength":128,"min":null,"max":null},{"fieldKey":"assetCode","label":"资产编号","fieldType":"TEXT","required":true,"placeholder":"例如 BF-IT-2026-001","defaultValue":null,"options":null,"minLength":2,"maxLength":64,"min":null,"max":null},{"fieldKey":"quantity","label":"领用数量","fieldType":"NUMBER","required":true,"placeholder":"请输入领用数量","defaultValue":1,"options":null,"minLength":null,"maxLength":null,"min":1,"max":50},{"fieldKey":"department","label":"领用部门","fieldType":"SELECT","required":true,"placeholder":"请选择领用部门","defaultValue":"研发工程中心","options":["研发工程中心","财务合规中心","产品运营中心","综合行政部"],"minLength":null,"maxLength":null,"min":null,"max":null},{"fieldKey":"contactPhone","label":"联系电话","fieldType":"PHONE","required":true,"placeholder":"请输入 11 位手机号","defaultValue":null,"options":null,"minLength":null,"maxLength":20,"min":null,"max":null},{"fieldKey":"contactEmail","label":"联系邮箱","fieldType":"EMAIL","required":true,"placeholder":"name@bootfather.com","defaultValue":null,"options":null,"minLength":null,"maxLength":128,"min":null,"max":null},{"fieldKey":"requisitionDate","label":"领用日期","fieldType":"DATE","required":true,"placeholder":"YYYY-MM-DD","defaultValue":null,"options":null,"minLength":null,"maxLength":null,"min":null,"max":null},{"fieldKey":"urgent","label":"是否加急","fieldType":"SWITCH","required":false,"placeholder":"是否加急","defaultValue":false,"options":null,"minLength":null,"maxLength":null,"min":null,"max":null},{"fieldKey":"remark","label":"领用事由与备注","fieldType":"TEXTAREA","required":false,"placeholder":"可填写项目用途与预计归还周期","defaultValue":null,"options":null,"minLength":null,"maxLength":500,"min":null,"max":null}]}' AS schema_json, 'ACTIVE' AS status, 0 AS submission_count FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, form_code, form_name, description, schema_json, status, submission_count)
    VALUES (s.id, s.tenant_id, s.form_code, s.form_name, s.description, s.schema_json, s.status, s.submission_count);

-- Seed Codegen Blueprint 9101: asset-requisition
MERGE INTO bf_codegen_blueprint t
USING (
    SELECT 9101 AS id, 0 AS tenant_id, 'asset-requisition' AS blueprint_code, 'asset' AS module_name, 'com.bootfather.biz.asset' AS package_name, 'AssetRequisition' AS entity_name, 'bf_biz_asset_requisition' AS table_name, '企业资产领用' AS business_title, 'asset:requisition' AS permission_prefix, 'BootFather Codegen' AS author, '[{"columnName":"applicant_name","fieldName":"applicantName","javaType":"String","sqlTypeMysql":"VARCHAR(64)","sqlTypePg":"VARCHAR(64)","label":"领用人姓名","required":true,"searchable":true,"listVisible":true,"formComponent":"INPUT"},{"columnName":"asset_name","fieldName":"assetName","javaType":"String","sqlTypeMysql":"VARCHAR(128)","sqlTypePg":"VARCHAR(128)","label":"资产名称","required":true,"searchable":true,"listVisible":true,"formComponent":"INPUT"},{"columnName":"asset_code","fieldName":"assetCode","javaType":"String","sqlTypeMysql":"VARCHAR(64)","sqlTypePg":"VARCHAR(64)","label":"资产编号","required":true,"searchable":true,"listVisible":true,"formComponent":"INPUT"},{"columnName":"quantity","fieldName":"quantity","javaType":"Integer","sqlTypeMysql":"INT","sqlTypePg":"INTEGER","label":"领用数量","required":true,"searchable":false,"listVisible":true,"formComponent":"NUMBER"},{"columnName":"estimated_value","fieldName":"estimatedValue","javaType":"BigDecimal","sqlTypeMysql":"DECIMAL(14,2)","sqlTypePg":"NUMERIC(14,2)","label":"资产估值金额","required":false,"searchable":false,"listVisible":true,"formComponent":"NUMBER"},{"columnName":"requisition_date","fieldName":"requisitionDate","javaType":"LocalDate","sqlTypeMysql":"DATE","sqlTypePg":"DATE","label":"领用日期","required":true,"searchable":false,"listVisible":true,"formComponent":"DATE"},{"columnName":"urgent","fieldName":"urgent","javaType":"Boolean","sqlTypeMysql":"SMALLINT","sqlTypePg":"BOOLEAN","label":"是否加急","required":false,"searchable":false,"listVisible":true,"formComponent":"SWITCH"},{"columnName":"remark","fieldName":"remark","javaType":"String","sqlTypeMysql":"VARCHAR(512)","sqlTypePg":"VARCHAR(512)","label":"备注说明","required":false,"searchable":false,"listVisible":false,"formComponent":"TEXTAREA"}]' AS columns_json, 'ACTIVE' AS status FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, blueprint_code, module_name, package_name, entity_name, table_name, business_title, permission_prefix, author, columns_json, status)
    VALUES (s.id, s.tenant_id, s.blueprint_code, s.module_name, s.package_name, s.entity_name, s.table_name, s.business_title, s.permission_prefix, s.author, s.columns_json, s.status);

-- Seed Low-Code & Codegen Permissions & Sidebar Menus (380..384)
MERGE INTO bf_iam_permission t
USING (
    SELECT 380 AS id, 0 AS tenant_id, 0 AS parent_id, 'lowcode:root' AS perm_code, '低代码与研发提效' AS perm_name, 'DIRECTORY' AS perm_type, '/lowcode' AS route_path, CAST(NULL AS VARCHAR2(255)) AS component_path, 'Code2' AS icon, 40 AS sort_order, 1 AS visible, 'ACTIVE' AS status FROM DUAL
    UNION ALL
    SELECT 381, 0, 380, 'lowcode:form:read', '动态表单引擎', 'MENU', '/lowcode/forms', 'lowcode/DynamicFormsView', 'FormInput', 1, 1, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 382, 0, 381, 'lowcode:form:write', '动态表单维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 383, 0, 380, 'codegen:manage:read', '代码生成器', 'MENU', '/lowcode/codegen', 'lowcode/CodegenView', 'FileCode2', 2, 1, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 384, 0, 383, 'codegen:manage:write', '代码蓝图维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE' FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, parent_id, perm_code, perm_name, perm_type, route_path, component_path, icon, sort_order, visible, status)
    VALUES (s.id, s.tenant_id, s.parent_id, s.perm_code, s.perm_name, s.perm_type, s.route_path, s.component_path, s.icon, s.sort_order, s.visible, s.status);

-- Grant lowcode:root (380) & lowcode:form:read (381) to DEPT_MANAGER (201) and STAFF_MEMBER (202)
MERGE INTO bf_iam_role_permission t
USING (
    SELECT 530 AS id, 0 AS tenant_id, 201 AS role_id, 380 AS permission_id FROM DUAL
    UNION ALL
    SELECT 531, 0, 201, 381 FROM DUAL
    UNION ALL
    SELECT 532, 0, 202, 380 FROM DUAL
    UNION ALL
    SELECT 533, 0, 202, 381 FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, role_id, permission_id)
    VALUES (s.id, s.tenant_id, s.role_id, s.permission_id);


-- ----------------------------------------------------------------------------
-- Section 8: V8__init_biz_plugins.sql (Dameng DM8)
-- ----------------------------------------------------------------------------

-- BootFather Stage 8 Clean-Room Pluggable Business Modules Schema (Dameng DM8)
-- Covers: AI Bridge, Payment Center, Social SSO & Enterprise Bots, Safe ChatBI, Approval Workflow & AI HITL

CREATE TABLE IF NOT EXISTS bf_bridge_connector (
    id                BIGINT       NOT NULL PRIMARY KEY,
    tenant_id         BIGINT       DEFAULT 0 NOT NULL,
    connector_code    VARCHAR2(64)  NOT NULL,
    connector_name    VARCHAR2(128) NOT NULL,
    platform_type     VARCHAR2(32)  NOT NULL,
    endpoint_url      VARCHAR2(512) NOT NULL,
    api_key_encrypted VARCHAR2(512)          DEFAULT '',
    app_id            VARCHAR2(128)          DEFAULT '',
    enabled           SMALLINT     DEFAULT 1 NOT NULL,
    timeout_seconds   INT          DEFAULT 30 NOT NULL,
    remark            VARCHAR2(512)          DEFAULT '',
    created_at        TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by        VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at        TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by        VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted           SMALLINT     DEFAULT 0 NOT NULL,
    version           INT          DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_bridge_connector IS 'BootFather 外部 AI 编排平台连接器表（Dify / RAGFlow / 百炼）';

CREATE INDEX IF NOT EXISTS idx_bf_bridge_conn_code ON bf_bridge_connector (tenant_id, connector_code);
CREATE INDEX IF NOT EXISTS idx_bf_bridge_conn_platform ON bf_bridge_connector (tenant_id, platform_type, enabled);

CREATE TABLE IF NOT EXISTS bf_pay_order (
    id               BIGINT       NOT NULL PRIMARY KEY,
    tenant_id        BIGINT       DEFAULT 0 NOT NULL,
    order_no         VARCHAR2(64)  NOT NULL,
    channel_code     VARCHAR2(32)  NOT NULL,
    product_title    VARCHAR2(255) NOT NULL,
    amount_cents     BIGINT       NOT NULL,
    currency         VARCHAR2(16)  DEFAULT 'CNY' NOT NULL,
    order_type       VARCHAR2(32)  DEFAULT 'ONE_TIME' NOT NULL,
    status           VARCHAR2(32)  DEFAULT 'PENDING' NOT NULL,
    channel_trade_no VARCHAR2(128)          DEFAULT '',
    paid_at          TIMESTAMP             DEFAULT NULL,
    remark           VARCHAR2(512)          DEFAULT '',
    created_at       TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by       VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at       TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by       VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted          SMALLINT     DEFAULT 0 NOT NULL,
    version          INT          DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_pay_order IS 'BootFather 统一聚合支付订单主表';

CREATE UNIQUE INDEX IF NOT EXISTS uk_bf_pay_order_no ON bf_pay_order (order_no);
CREATE INDEX IF NOT EXISTS idx_bf_pay_order_status ON bf_pay_order (tenant_id, status, created_at);
CREATE INDEX IF NOT EXISTS idx_bf_pay_order_channel ON bf_pay_order (tenant_id, channel_code);

CREATE TABLE IF NOT EXISTS bf_pay_webhook_event (
    id                 BIGINT       NOT NULL PRIMARY KEY,
    tenant_id          BIGINT       DEFAULT 0 NOT NULL,
    event_id           VARCHAR2(128) NOT NULL,
    channel_code       VARCHAR2(32)  NOT NULL,
    order_no           VARCHAR2(64)  NOT NULL,
    signature_verified SMALLINT     DEFAULT 0 NOT NULL,
    payload_json       CLOB         NOT NULL,
    processed_at       TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL
);
COMMENT ON TABLE bf_pay_webhook_event IS 'BootFather 支付渠道异步 Webhook 回调幂等事件账本表（仅追加）';

CREATE UNIQUE INDEX IF NOT EXISTS uk_bf_pay_webhook_event_id ON bf_pay_webhook_event (event_id);
CREATE INDEX IF NOT EXISTS idx_bf_pay_webhook_order ON bf_pay_webhook_event (tenant_id, order_no);

CREATE TABLE IF NOT EXISTS bf_social_binding (
    id                BIGINT       NOT NULL PRIMARY KEY,
    tenant_id         BIGINT       DEFAULT 0 NOT NULL,
    user_id           BIGINT       NOT NULL,
    provider_code     VARCHAR2(32)  NOT NULL,
    open_id           VARCHAR2(128) NOT NULL,
    union_id          VARCHAR2(128)          DEFAULT '',
    external_nickname VARCHAR2(128)          DEFAULT '',
    bot_webhook_url   VARCHAR2(512)          DEFAULT '',
    status            VARCHAR2(32)  DEFAULT 'BOUND' NOT NULL,
    created_at        TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by        VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at        TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by        VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted           SMALLINT     DEFAULT 0 NOT NULL,
    version           INT          DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_social_binding IS 'BootFather 第三方社交账号绑定与企业群机器人配置表';

CREATE INDEX IF NOT EXISTS idx_bf_social_user_provider ON bf_social_binding (tenant_id, user_id, provider_code);
CREATE INDEX IF NOT EXISTS idx_bf_social_open_id ON bf_social_binding (tenant_id, provider_code, open_id);

CREATE TABLE IF NOT EXISTS bf_chatbi_datasource_policy (
    id              BIGINT        NOT NULL PRIMARY KEY,
    tenant_id       BIGINT        DEFAULT 0 NOT NULL,
    table_name      VARCHAR2(64)   NOT NULL,
    table_alias     VARCHAR2(128)  NOT NULL,
    allowed_roles   VARCHAR2(512)  DEFAULT '*' NOT NULL,
    allowed_columns VARCHAR2(1024) DEFAULT '*' NOT NULL,
    denied_columns  VARCHAR2(512)  DEFAULT '' NOT NULL,
    description     VARCHAR2(512)           DEFAULT '',
    enabled         SMALLINT      DEFAULT 1 NOT NULL,
    created_at      TIMESTAMP     DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by      VARCHAR2(64)   DEFAULT 'system' NOT NULL,
    updated_at      TIMESTAMP     DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by      VARCHAR2(64)   DEFAULT 'system' NOT NULL,
    deleted         SMALLINT      DEFAULT 0 NOT NULL,
    version         INT           DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_chatbi_datasource_policy IS 'BootFather ChatBI 数据源表级与列级访问白名单策略表';

CREATE INDEX IF NOT EXISTS idx_bf_chatbi_policy_table ON bf_chatbi_datasource_policy (tenant_id, table_name);
CREATE INDEX IF NOT EXISTS idx_bf_chatbi_policy_enabled ON bf_chatbi_datasource_policy (tenant_id, enabled);

CREATE TABLE IF NOT EXISTS bf_chatbi_query_log (
    id            BIGINT        NOT NULL PRIMARY KEY,
    tenant_id     BIGINT        DEFAULT 0 NOT NULL,
    user_id       BIGINT                 DEFAULT NULL,
    username      VARCHAR2(64)   DEFAULT '' NOT NULL,
    question      VARCHAR2(512)  DEFAULT '' NOT NULL,
    generated_sql CLOB          NOT NULL,
    status        VARCHAR2(32)   DEFAULT 'SUCCESS' NOT NULL,
    row_count     INT           DEFAULT 0 NOT NULL,
    latency_ms    BIGINT        DEFAULT 0 NOT NULL,
    error_message VARCHAR2(1024)          DEFAULT '',
    created_at    TIMESTAMP     DEFAULT CURRENT_TIMESTAMP NOT NULL
);
COMMENT ON TABLE bf_chatbi_query_log IS 'BootFather ChatBI 安全问数与 AST 拦截审计日志表（仅追加）';

CREATE INDEX IF NOT EXISTS idx_bf_chatbi_log_created ON bf_chatbi_query_log (tenant_id, created_at);
CREATE INDEX IF NOT EXISTS idx_bf_chatbi_log_user ON bf_chatbi_query_log (tenant_id, user_id, created_at);
CREATE INDEX IF NOT EXISTS idx_bf_chatbi_log_status ON bf_chatbi_query_log (tenant_id, status);

CREATE TABLE IF NOT EXISTS bf_wf_process_def (
    id                     BIGINT        NOT NULL PRIMARY KEY,
    tenant_id              BIGINT        DEFAULT 0 NOT NULL,
    process_code           VARCHAR2(64)   NOT NULL,
    process_name           VARCHAR2(128)  NOT NULL,
    approval_mode          VARCHAR2(32)   DEFAULT 'OR_SIGN' NOT NULL,
    approver_user_ids_json VARCHAR2(1024) DEFAULT '[400]' NOT NULL,
    nodes_json             CLOB,
    description            VARCHAR2(512)           DEFAULT '',
    status                 VARCHAR2(32)   DEFAULT 'ACTIVE' NOT NULL,
    created_at             TIMESTAMP     DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by             VARCHAR2(64)   DEFAULT 'system' NOT NULL,
    updated_at             TIMESTAMP     DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by             VARCHAR2(64)   DEFAULT 'system' NOT NULL,
    deleted                SMALLINT      DEFAULT 0 NOT NULL,
    version                INT           DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_wf_process_def IS 'BootFather 轻量级审批流程模板定义表';

CREATE INDEX IF NOT EXISTS idx_bf_wf_def_code ON bf_wf_process_def (tenant_id, process_code);
CREATE INDEX IF NOT EXISTS idx_bf_wf_def_status ON bf_wf_process_def (tenant_id, status);

CREATE TABLE IF NOT EXISTS bf_wf_instance (
    id                    BIGINT       NOT NULL PRIMARY KEY,
    tenant_id             BIGINT       DEFAULT 0 NOT NULL,
    instance_no           VARCHAR2(64)  NOT NULL,
    process_code          VARCHAR2(64)  NOT NULL,
    title                 VARCHAR2(255) NOT NULL,
    applicant_id          BIGINT       DEFAULT 0 NOT NULL,
    applicant_name        VARCHAR2(64)  DEFAULT '' NOT NULL,
    business_type         VARCHAR2(64)  DEFAULT 'GENERAL' NOT NULL,
    business_payload_json CLOB         NOT NULL,
    status                VARCHAR2(32)  DEFAULT 'PENDING' NOT NULL,
    current_step          INT          DEFAULT 1 NOT NULL,
    completed_at          TIMESTAMP             DEFAULT NULL,
    created_at            TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by            VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at            TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by            VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted               SMALLINT     DEFAULT 0 NOT NULL,
    version               INT          DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_wf_instance IS 'BootFather 审批流程运行实例表（含高危 AI MCP 工具 HITL 审批单）';

CREATE UNIQUE INDEX IF NOT EXISTS uk_bf_wf_instance_no ON bf_wf_instance (instance_no);
CREATE INDEX IF NOT EXISTS idx_bf_wf_inst_status ON bf_wf_instance (tenant_id, status, created_at);
CREATE INDEX IF NOT EXISTS idx_bf_wf_inst_biz ON bf_wf_instance (tenant_id, business_type, created_at);

CREATE TABLE IF NOT EXISTS bf_wf_task (
    id            BIGINT       NOT NULL PRIMARY KEY,
    tenant_id     BIGINT       DEFAULT 0 NOT NULL,
    instance_id      BIGINT       NOT NULL,
    step_order       INT          DEFAULT 1 NOT NULL,
    step_name        VARCHAR2(128)         DEFAULT '',
    assignee_id      BIGINT       NOT NULL,
    assignee_name VARCHAR2(64)  DEFAULT '' NOT NULL,
    decision         VARCHAR2(32)  DEFAULT 'PENDING' NOT NULL,
    decision_comment VARCHAR2(512)          DEFAULT '',
    acted_at         TIMESTAMP             DEFAULT NULL,
    created_at    TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by    VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at    TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by    VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted       SMALLINT     DEFAULT 0 NOT NULL,
    version       INT          DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_wf_task IS 'BootFather 审批待办与已办任务明细表';

CREATE INDEX IF NOT EXISTS idx_bf_wf_task_instance ON bf_wf_task (tenant_id, instance_id);
CREATE INDEX IF NOT EXISTS idx_bf_wf_task_assignee ON bf_wf_task (tenant_id, assignee_id, decision);

-- Seed 3 Offline-Ready Demo AI Bridge Connectors (mock://)
MERGE INTO bf_bridge_connector t
USING (
    SELECT 9501 AS id, 0 AS tenant_id, 'dify-support-flow' AS connector_code, 'Dify 客服编排演示流' AS connector_name, 'DIFY_WORKFLOW' AS platform_type, 'mock://dify.local/v1' AS endpoint_url, '' AS api_key_encrypted, 'dify-app-support-01' AS app_id, 1 AS enabled, 30 AS timeout_seconds, '离线确定性仿真 Dify Workflow 连接器，出站前强制 PII 脱敏并写本地 AI 审计流' AS remark FROM DUAL
    UNION ALL
    SELECT 9502, 0, 'ragflow-enterprise-kb', 'RAGFlow 企业知识检索演示', 'RAGFLOW_RETRIEVER', 'mock://ragflow.local/api/v1', '', 'dataset-enterprise-kb', 1, 30, '离线确定性仿真 RAGFlow 知识库检索连接器，可直接替换真实 RAGFlow 地址与密钥' FROM DUAL
    UNION ALL
    SELECT 9503, 0, 'bailian-ops-assistant', '阿里云百炼运维助手演示', 'BAILIAN_APP', 'mock://dashscope.aliyuncs.com/api/v1', '', 'bailian-ops-app-01', 1, 30, '离线确定性仿真阿里云百炼应用连接器，支持无缝切换生产 DashScope AppId' FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, connector_code, connector_name, platform_type, endpoint_url, api_key_encrypted, app_id, enabled, timeout_seconds, remark)
    VALUES (s.id, s.tenant_id, s.connector_code, s.connector_name, s.platform_type, s.endpoint_url, s.api_key_encrypted, s.app_id, s.enabled, s.timeout_seconds, s.remark);

-- Seed 4 Safe Authorized ChatBI Datasource Policies (never exposes bf_iam_user or encrypted credentials)
MERGE INTO bf_chatbi_datasource_policy t
USING (
    SELECT 9601 AS id, 0 AS tenant_id, 'bf_ai_usage_ledger' AS table_name, 'AI Token 用量账本' AS table_alias, 'SUPER_ADMIN,DEPT_MANAGER,STAFF_MEMBER' AS allowed_roles, 'id,tenant_id,user_id,department_id,provider_code,model_name,prompt_tokens,completion_tokens,total_tokens,usage_date,created_at' AS allowed_columns, '' AS denied_columns, '按模型、提供方、部门与日期统计平台 AI Token 消耗与调用次数' AS description, 1 AS enabled FROM DUAL
    UNION ALL
    SELECT 9602, 0, 'bf_iam_department', '组织部门架构表', 'SUPER_ADMIN,DEPT_MANAGER,STAFF_MEMBER', 'id,tenant_id,parent_id,dept_code,dept_name,leader_name,sort_order,status,deleted,created_at', '', '企业多级部门组织架构清单（已隔离用户口令与手机号表）', 1 FROM DUAL
    UNION ALL
    SELECT 9603, 0, 'bf_infra_job_execution', '定时任务执行历史', 'SUPER_ADMIN,DEPT_MANAGER', 'id,tenant_id,job_id,job_code,status,duration_ms,output_message,executed_at', '', '集群分布式定时任务执行状态与耗时统计', 1 FROM DUAL
    UNION ALL
    SELECT 9604, 0, 'bf_rag_knowledge_base', '权限知识库目录', 'SUPER_ADMIN,DEPT_MANAGER,STAFF_MEMBER', 'id,tenant_id,kb_code,kb_name,description,department_id,visibility_scope,embedding_provider,document_count,chunk_count,status,deleted,created_at', 'owner_user_id,allowed_roles', '企业知识库文档量与向量切片规模统计（屏蔽敏感权限配置列）', 1 FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, table_name, table_alias, allowed_roles, allowed_columns, denied_columns, description, enabled)
    VALUES (s.id, s.tenant_id, s.table_name, s.table_alias, s.allowed_roles, s.allowed_columns, s.denied_columns, s.description, s.enabled);

-- Seed 2 Approval Workflow Process Definitions (OR_SIGN for AI HITL & AND_SIGN for Countersign)
MERGE INTO bf_wf_process_def t
USING (
    SELECT 9701 AS id, 0 AS tenant_id, 'mcp-high-risk-approval' AS process_code, '高危 AI MCP 工具人工审批流' AS process_name, 'OR_SIGN' AS approval_mode, '[400]' AS approver_user_ids_json, '当 AI Agent 或用户触发高危写操作 MCP 工具时自动派生的人工介入（HITL）审批单，平台超管或签放行' AS description, 'ACTIVE' AS status FROM DUAL
    UNION ALL
    SELECT 9702, 0, 'expense-countersign', '大额费用与采购双人会签流', 'AND_SIGN', '[400, 401]', '标准双人会签审批流（平台超管与研发主管须全部审批通过方可完结），支持转办与退回', 'ACTIVE' FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, process_code, process_name, approval_mode, approver_user_ids_json, description, status)
    VALUES (s.id, s.tenant_id, s.process_code, s.process_name, s.approval_mode, s.approver_user_ids_json, s.description, s.status);

-- Seed Stage 8 Pluggable Business Modules Permissions & Sidebar Menus (390..400)
MERGE INTO bf_iam_permission t
USING (
    SELECT 390 AS id, 0 AS tenant_id, 0 AS parent_id, 'plugin:root' AS perm_code, '业务扩展插件' AS perm_name, 'DIRECTORY' AS perm_type, '/plugins' AS route_path, CAST(NULL AS VARCHAR2(255)) AS component_path, 'Plug' AS icon, 50 AS sort_order, 1 AS visible, 'ACTIVE' AS status FROM DUAL
    UNION ALL
    SELECT 391, 0, 390, 'plugin:aibridge:read', 'AI 生态桥接', 'MENU', '/plugins/ai-bridge', 'plugins/AiBridgeView', 'Plug', 1, 1, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 392, 0, 391, 'plugin:aibridge:write', 'AI 桥接维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 393, 0, 390, 'plugin:chatbi:read', 'ChatBI 安全问数', 'MENU', '/plugins/chatbi', 'plugins/ChatBiView', 'BarChart3', 2, 1, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 394, 0, 393, 'plugin:chatbi:write', 'ChatBI 策略维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 395, 0, 390, 'plugin:pay:read', '统一支付中心', 'MENU', '/plugins/pay', 'plugins/PayCenterView', 'CreditCard', 3, 1, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 396, 0, 395, 'plugin:pay:write', '支付订单维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 397, 0, 390, 'plugin:social:read', '企微钉钉 SSO', 'MENU', '/plugins/social', 'plugins/SocialSsoView', 'Share2', 4, 1, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 398, 0, 397, 'plugin:social:write', '社交绑定维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 399, 0, 390, 'plugin:workflow:read', '轻量审批与 HITL', 'MENU', '/plugins/workflow', 'plugins/ApprovalWorkflowView', 'CheckSquare', 5, 1, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 400, 0, 399, 'plugin:workflow:write', '审批流程维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE' FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, parent_id, perm_code, perm_name, perm_type, route_path, component_path, icon, sort_order, visible, status)
    VALUES (s.id, s.tenant_id, s.parent_id, s.perm_code, s.perm_name, s.perm_type, s.route_path, s.component_path, s.icon, s.sort_order, s.visible, s.status);

-- Grant plugin:root (390), plugin:chatbi:read (393), plugin:workflow:read (399) to DEPT_MANAGER (201) & STAFF_MEMBER (202)
MERGE INTO bf_iam_role_permission t
USING (
    SELECT 540 AS id, 0 AS tenant_id, 201 AS role_id, 390 AS permission_id FROM DUAL
    UNION ALL
    SELECT 541, 0, 201, 393 FROM DUAL
    UNION ALL
    SELECT 542, 0, 201, 399 FROM DUAL
    UNION ALL
    SELECT 543, 0, 202, 390 FROM DUAL
    UNION ALL
    SELECT 544, 0, 202, 393 FROM DUAL
    UNION ALL
    SELECT 545, 0, 202, 399 FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, role_id, permission_id)
    VALUES (s.id, s.tenant_id, s.role_id, s.permission_id);


-- ==============================================================================
-- V10: System Operations Monitor Menu & Permissions (410..411, 560)
-- ==============================================================================
MERGE INTO bf_iam_permission t
USING (
    SELECT 410 AS id, 0 AS tenant_id, 330 AS parent_id, 'infra:monitor:read' AS perm_code,
           '运维监控与在线会话' AS perm_name, 'MENU' AS perm_type, '/infra/monitor' AS route_path,
           'infra/MonitorView' AS component_path, 'Activity' AS icon, 7 AS sort_order, 1 AS visible, 'ACTIVE' AS status FROM DUAL
    UNION ALL
    SELECT 411, 0, 410, 'infra:monitor:write', '运维缓存清理', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE' FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, parent_id, perm_code, perm_name, perm_type, route_path, component_path, icon, sort_order, visible, status)
    VALUES (s.id, s.tenant_id, s.parent_id, s.perm_code, s.perm_name, s.perm_type, s.route_path, s.component_path, s.icon, s.sort_order, s.visible, s.status);

MERGE INTO bf_iam_role_permission t
USING (
    SELECT 560 AS id, 0 AS tenant_id, 201 AS role_id, 410 AS permission_id FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, role_id, permission_id)
    VALUES (s.id, s.tenant_id, s.role_id, s.permission_id);


-- ==============================================================================
-- V11: IAM Position Management Table & Menu Seeds (DM8)
-- ==============================================================================
CREATE TABLE IF NOT EXISTS bf_iam_position (
    id            BIGINT        NOT NULL PRIMARY KEY,
    tenant_id     BIGINT        DEFAULT 0 NOT NULL,
    position_code VARCHAR2(64)  NOT NULL,
    position_name VARCHAR2(128) NOT NULL,
    grade_code    VARCHAR2(32)  DEFAULT '',
    sort_order    INT           DEFAULT 0 NOT NULL,
    status        VARCHAR2(32)  DEFAULT 'ACTIVE' NOT NULL,
    remark        VARCHAR2(255) DEFAULT '',
    created_at    TIMESTAMP     DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by    VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at    TIMESTAMP     DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by    VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted       SMALLINT      DEFAULT 0 NOT NULL,
    version       INT           DEFAULT 0 NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_bf_iam_pos_code ON bf_iam_position (tenant_id, position_code);
CREATE INDEX IF NOT EXISTS idx_bf_iam_pos_status ON bf_iam_position (tenant_id, status);

MERGE INTO bf_iam_position t
USING (
    SELECT 150 AS id, 0 AS tenant_id, 'CTO' AS position_code, '首席技术官' AS position_name, 'M3' AS grade_code, 1 AS sort_order, 'ACTIVE' AS status, '负责平台整体技术战略与 AI 架构治理' AS remark FROM DUAL
    UNION ALL
    SELECT 151, 0, 'ARCH_LEAD', '平台架构师', 'P8', 2, 'ACTIVE', '负责核心底座设计、代码评审与安全基线' FROM DUAL
    UNION ALL
    SELECT 152, 0, 'RD_ENG', '高级研发工程师', 'P6', 3, 'ACTIVE', '负责业务模块与行业模板工程研发' FROM DUAL
    UNION ALL
    SELECT 153, 0, 'FIN_SPEC', '财务合规专员', 'P6', 4, 'ACTIVE', '负责对账审批、开票与权限合规审计' FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, position_code, position_name, grade_code, sort_order, status, remark)
    VALUES (s.id, s.tenant_id, s.position_code, s.position_name, s.grade_code, s.sort_order, s.status, s.remark);

MERGE INTO bf_iam_permission t
USING (
    SELECT 420 AS id, 0 AS tenant_id, 300 AS parent_id, 'iam:position:read' AS perm_code,
           '岗位管理' AS perm_name, 'MENU' AS perm_type, '/system/positions' AS route_path,
           'system/PositionsView' AS component_path, 'Briefcase' AS icon, 5 AS sort_order, 1 AS visible, 'ACTIVE' AS status FROM DUAL
    UNION ALL
    SELECT 421, 0, 420, 'iam:position:write', '岗位维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE' FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, parent_id, perm_code, perm_name, perm_type, route_path, component_path, icon, sort_order, visible, status)
    VALUES (s.id, s.tenant_id, s.parent_id, s.perm_code, s.perm_name, s.perm_type, s.route_path, s.component_path, s.icon, s.sort_order, s.visible, s.status);

MERGE INTO bf_iam_role_permission t
USING (
    SELECT 570 AS id, 0 AS tenant_id, 201 AS role_id, 420 AS permission_id FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, role_id, permission_id)
    VALUES (s.id, s.tenant_id, s.role_id, s.permission_id);


-- ==============================================================================
-- V12: BootFather Core v1.1.0 Enterprise Hardening (Dameng DM8, Total 49 Tables)
-- ==============================================================================
CREATE TABLE IF NOT EXISTS bf_tenant_package (
    id                  BIGINT        NOT NULL PRIMARY KEY,
    package_code        VARCHAR2(64)  NOT NULL,
    package_name        VARCHAR2(128) NOT NULL,
    permission_ids_json CLOB          NOT NULL,
    max_users_default   INT           DEFAULT 100 NOT NULL,
    status              VARCHAR2(32)  DEFAULT 'ACTIVE' NOT NULL,
    remark              VARCHAR2(512) DEFAULT '',
    created_at          TIMESTAMP     DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by          VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at          TIMESTAMP     DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by          VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted             SMALLINT      DEFAULT 0 NOT NULL,
    version             INT           DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_tenant_package IS 'SaaS 多租户功能菜单套餐表';
CREATE INDEX IF NOT EXISTS idx_bf_tenant_package_code ON bf_tenant_package (package_code);

CREATE TABLE IF NOT EXISTS bf_iam_role_dept (
    id            BIGINT    NOT NULL PRIMARY KEY,
    tenant_id     BIGINT    DEFAULT 0 NOT NULL,
    role_id       BIGINT    NOT NULL,
    department_id BIGINT    NOT NULL,
    created_at    TIMESTAMP DEFAULT CURRENT_TIMESTAMP NOT NULL
);
COMMENT ON TABLE bf_iam_role_dept IS '角色自定义数据权限部门映射表';
CREATE UNIQUE INDEX IF NOT EXISTS uk_bf_iam_role_dept ON bf_iam_role_dept (tenant_id, role_id, department_id);
CREATE INDEX IF NOT EXISTS idx_bf_iam_role_dept_role ON bf_iam_role_dept (tenant_id, role_id);

CREATE TABLE IF NOT EXISTS bf_iam_user_position (
    id          BIGINT    NOT NULL PRIMARY KEY,
    tenant_id   BIGINT    DEFAULT 0 NOT NULL,
    user_id     BIGINT    NOT NULL,
    position_id BIGINT    NOT NULL,
    created_at  TIMESTAMP DEFAULT CURRENT_TIMESTAMP NOT NULL
);
COMMENT ON TABLE bf_iam_user_position IS '用户与岗位多对多关联表';
CREATE UNIQUE INDEX IF NOT EXISTS uk_bf_iam_user_pos ON bf_iam_user_position (tenant_id, user_id, position_id);
CREATE INDEX IF NOT EXISTS idx_bf_iam_user_pos_user ON bf_iam_user_position (tenant_id, user_id);
CREATE INDEX IF NOT EXISTS idx_bf_iam_user_pos_pos ON bf_iam_user_position (tenant_id, position_id);

CREATE TABLE IF NOT EXISTS bf_infra_user_message (
    id             BIGINT        NOT NULL PRIMARY KEY,
    tenant_id      BIGINT        DEFAULT 0 NOT NULL,
    user_id        BIGINT        NOT NULL,
    sender_name    VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    category       VARCHAR2(32)  DEFAULT 'SYSTEM' NOT NULL,
    title          VARCHAR2(255) NOT NULL,
    content        CLOB          NOT NULL,
    read_flag      SMALLINT      DEFAULT 0 NOT NULL,
    read_at        TIMESTAMP     DEFAULT NULL,
    biz_type       VARCHAR2(64)  DEFAULT '',
    biz_id         VARCHAR2(64)  DEFAULT '',
    created_at     TIMESTAMP     DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by     VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at     TIMESTAMP     DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by     VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted        SMALLINT      DEFAULT 0 NOT NULL,
    version        INT           DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_infra_user_message IS '个人站内信收件箱表';
CREATE INDEX IF NOT EXISTS idx_bf_infra_umsg_user_read
    ON bf_infra_user_message (tenant_id, user_id, read_flag, deleted, created_at);

CREATE TABLE IF NOT EXISTS bf_infra_storage_config (
    id                BIGINT        NOT NULL PRIMARY KEY,
    tenant_id         BIGINT        DEFAULT 0 NOT NULL,
    config_code       VARCHAR2(64)  NOT NULL,
    config_name       VARCHAR2(128) NOT NULL,
    provider_type     VARCHAR2(32)  DEFAULT 'LOCAL' NOT NULL,
    endpoint          VARCHAR2(255) DEFAULT '',
    region            VARCHAR2(64)  DEFAULT '',
    bucket_name       VARCHAR2(128) DEFAULT '',
    access_key        VARCHAR2(255) DEFAULT '',
    secret_key_enc    VARCHAR2(512) DEFAULT '',
    base_path         VARCHAR2(255) DEFAULT './data/uploads',
    public_domain     VARCHAR2(255) DEFAULT '',
    is_default        SMALLINT      DEFAULT 0 NOT NULL,
    status            VARCHAR2(32)  DEFAULT 'ACTIVE' NOT NULL,
    remark            VARCHAR2(512) DEFAULT '',
    created_at        TIMESTAMP     DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by        VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at        TIMESTAMP     DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by        VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted           SMALLINT      DEFAULT 0 NOT NULL,
    version           INT           DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_infra_storage_config IS '运行时动态对象存储配置表';
CREATE INDEX IF NOT EXISTS idx_bf_infra_storage_code ON bf_infra_storage_config (tenant_id, config_code);

CREATE TABLE IF NOT EXISTS bf_infra_sensitive_word (
    id          BIGINT        NOT NULL PRIMARY KEY,
    tenant_id   BIGINT        DEFAULT 0 NOT NULL,
    word        VARCHAR2(128) NOT NULL,
    category    VARCHAR2(64)  DEFAULT 'COMPLIANCE' NOT NULL,
    action_type VARCHAR2(32)  DEFAULT 'REPLACE' NOT NULL,
    replacement VARCHAR2(64)  DEFAULT '***' NOT NULL,
    status      VARCHAR2(32)  DEFAULT 'ACTIVE' NOT NULL,
    remark      VARCHAR2(255) DEFAULT '',
    created_at  TIMESTAMP     DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by  VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at  TIMESTAMP     DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by  VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted     SMALLINT      DEFAULT 0 NOT NULL,
    version     INT           DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_infra_sensitive_word IS '全局与 AI 输出合规敏感词词库表';
CREATE INDEX IF NOT EXISTS idx_bf_infra_sw_tenant ON bf_infra_sensitive_word (tenant_id, status, deleted);

-- Additive enterprise columns folded into CREATE TABLE definitions above for 100% repeat-execution idempotency (DM8).

-- Seed default tenant packages (1020..1022)
MERGE INTO bf_tenant_package t
USING (
    SELECT 1020 AS id, 'ENTERPRISE_ALL' AS package_code, '企业尊享全功能套餐' AS package_name,
           '[300,301,302,303,304,305,311,312,313,314,315,316,330,331,332,333,334,335,336,341,342,343,344,345,346,360,361,362,363,364,365,366,370,371,372,373,374,375,380,381,382,383,384,390,391,392,393,394,395,396,397,398,399,400,410,411,420,421,430,431,432,433,434,435]' AS permission_ids_json,
           500 AS max_users_default, 'ACTIVE' AS status, '包含全部 IAM、基础设施、AI 网关/RAG/MCP、低代码与五大业务插件' AS remark FROM DUAL
    UNION ALL
    SELECT 1021, 'STANDARD_AI', '标准企业 AI 办公套餐',
           '[300,301,302,303,304,305,311,312,313,314,315,316,330,332,333,334,335,336,342,343,344,345,346,360,361,362,363,364,365,366,370,371,372,374,390,393,399,400,410,420,421,430,431,432,433,434,435]',
           100, 'ACTIVE', '面向成长型企业的标准权限、站内信、AI 对话、知识库与审批套餐' FROM DUAL
    UNION ALL
    SELECT 1022, 'TRIAL_STARTER', '轻量试用套餐',
           '[300,301,304,305,330,332,333,335,360,361,370,420,430]',
           20, 'ACTIVE', '限 20 席位的基础体验套餐' FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, package_code, package_name, permission_ids_json, max_users_default, status, remark)
    VALUES (s.id, s.package_code, s.package_name, s.permission_ids_json, s.max_users_default, s.status, s.remark);

UPDATE bf_tenant_account SET package_id = 1020 WHERE id = 0 AND package_id IS NULL;
UPDATE bf_tenant_account SET package_id = 1021 WHERE id = 1001 AND package_id IS NULL;
UPDATE bf_tenant_account SET package_id = 1022 WHERE id = 1002 AND package_id IS NULL;

-- Seed initial user-position bindings (650..652)
MERGE INTO bf_iam_user_position t
USING (
    SELECT 650 AS id, 0 AS tenant_id, 400 AS user_id, 150 AS position_id FROM DUAL
    UNION ALL
    SELECT 651, 0, 401, 151 FROM DUAL
    UNION ALL
    SELECT 652, 0, 402, 152 FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, user_id, position_id)
    VALUES (s.id, s.tenant_id, s.user_id, s.position_id);

-- Seed default storage config (750)
MERGE INTO bf_infra_storage_config t
USING (
    SELECT 750 AS id, 0 AS tenant_id, 'local-default' AS config_code, '本地磁盘默认存储' AS config_name,
           'LOCAL' AS provider_type, './data/uploads' AS base_path, 1 AS is_default, 'ACTIVE' AS status,
           '零依赖开箱默认本地存储，支持在控制台随时切换为 MinIO / 阿里云 OSS / 腾讯云 COS' AS remark FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, config_code, config_name, provider_type, base_path, is_default, status, remark)
    VALUES (s.id, s.tenant_id, s.config_code, s.config_name, s.provider_type, s.base_path, s.is_default, s.status, s.remark);

-- Seed initial sensitive words (760..762)
MERGE INTO bf_infra_sensitive_word t
USING (
    SELECT 760 AS id, 0 AS tenant_id, '内部机密密钥' AS word, 'DATA_LEAK' AS category,
           'REPLACE' AS action_type, '[合规屏蔽词]' AS replacement, 'ACTIVE' AS status,
           '防止 AI 输出或表单外泄内部机密' AS remark FROM DUAL
    UNION ALL
    SELECT 761, 0, '非法刷单', 'COMPLIANCE', 'BLOCK', '***', 'ACTIVE', '高危合规拦截词' FROM DUAL
    UNION ALL
    SELECT 762, 0, '代开发票', 'COMPLIANCE', 'REPLACE', '[已屏蔽]', 'ACTIVE', '风控敏感词' FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, word, category, action_type, replacement, status, remark)
    VALUES (s.id, s.tenant_id, s.word, s.category, s.action_type, s.replacement, s.status, s.remark);

-- Seed welcome per-user inbox message for admin (770)
MERGE INTO bf_infra_user_message t
USING (
    SELECT 770 AS id, 0 AS tenant_id, 400 AS user_id, 'BootFather 安全中心' AS sender_name,
           'SYSTEM' AS category, '欢迎升级至 BootFather Core v1.1.0 企业生产级底座' AS title,
           '已完成 ChatBI 租户 AST 隔离加固、租户套餐与自动初始化、CUSTOM 自定义数据权限、@Sensitive DTO 脱敏、站内信收件箱与集群 Redis Pub/Sub 同步能力升级。' AS content,
           0 AS read_flag, 'SYSTEM_RELEASE' AS biz_type, 'v1.1.0' AS biz_id FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, user_id, sender_name, category, title, content, read_flag, biz_type, biz_id)
    VALUES (s.id, s.tenant_id, s.user_id, s.sender_name, s.category, s.title, s.content, s.read_flag, s.biz_type, s.biz_id);

UPDATE bf_ai_provider SET input_price_per_1m = 2.0000, output_price_per_1m = 8.0000 WHERE provider_type = 'DEEPSEEK' AND input_price_per_1m = 0 AND output_price_per_1m = 0;
UPDATE bf_ai_provider SET input_price_per_1m = 0.8000, output_price_per_1m = 2.0000 WHERE provider_type IN ('DASHSCOPE', 'VOLCENGINE') AND input_price_per_1m = 0 AND output_price_per_1m = 0;
UPDATE bf_ai_provider SET input_price_per_1m = 1.0000, output_price_per_1m = 1.0000 WHERE provider_type = 'ZHIPU' AND input_price_per_1m = 0 AND output_price_per_1m = 0;

-- Seed new permissions (430..435) & Super-Admin / Manager grants (580..587)
MERGE INTO bf_iam_permission t
USING (
    SELECT 430 AS id, 0 AS tenant_id, 330 AS parent_id, 'infra:message:read' AS perm_code,
           '个人站内信' AS perm_name, 'BUTTON' AS perm_type, NULL AS route_path, NULL AS component_path,
           NULL AS icon, 10 AS sort_order, 0 AS visible, 'ACTIVE' AS status FROM DUAL
    UNION ALL
    SELECT 431, 0, 330, 'infra:message:write', '站内信发送', 'BUTTON', NULL, NULL, NULL, 11, 0, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 432, 0, 330, 'infra:storage:read', '存储配置查看', 'BUTTON', NULL, NULL, NULL, 12, 0, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 433, 0, 330, 'infra:storage:write', '存储配置维护', 'BUTTON', NULL, NULL, NULL, 13, 0, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 434, 0, 330, 'infra:sensitive:read', '敏感词库查看', 'BUTTON', NULL, NULL, NULL, 14, 0, 'ACTIVE' FROM DUAL
    UNION ALL
    SELECT 435, 0, 330, 'infra:sensitive:write', '敏感词库维护', 'BUTTON', NULL, NULL, NULL, 15, 0, 'ACTIVE' FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, parent_id, perm_code, perm_name, perm_type, route_path, component_path, icon, sort_order, visible, status)
    VALUES (s.id, s.tenant_id, s.parent_id, s.perm_code, s.perm_name, s.perm_type, s.route_path, s.component_path, s.icon, s.sort_order, s.visible, s.status);

MERGE INTO bf_iam_role_permission t
USING (
    SELECT 580 AS id, 0 AS tenant_id, 200 AS role_id, 430 AS permission_id FROM DUAL
    UNION ALL
    SELECT 581, 0, 200, 431 FROM DUAL
    UNION ALL
    SELECT 582, 0, 200, 432 FROM DUAL
    UNION ALL
    SELECT 583, 0, 200, 433 FROM DUAL
    UNION ALL
    SELECT 584, 0, 200, 434 FROM DUAL
    UNION ALL
    SELECT 585, 0, 200, 435 FROM DUAL
    UNION ALL
    SELECT 586, 0, 201, 430 FROM DUAL
    UNION ALL
    SELECT 587, 0, 202, 430 FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, role_id, permission_id)
    VALUES (s.id, s.tenant_id, s.role_id, s.permission_id);

-- ==============================================================================
-- V13: BootFather Core v1.2.0 Red-Team Perfection (Dameng DM8, Total 50 Tables)
-- ==============================================================================
CREATE TABLE IF NOT EXISTS bf_infra_notify_log (
    id             BIGINT        NOT NULL PRIMARY KEY,
    tenant_id      BIGINT        DEFAULT 0 NOT NULL,
    channel_type   VARCHAR2(32)  NOT NULL,
    recipient      VARCHAR2(255) NOT NULL,
    subject        VARCHAR2(255) DEFAULT '',
    content_digest VARCHAR2(512) DEFAULT '',
    send_status    VARCHAR2(32)  DEFAULT 'SUCCESS' NOT NULL,
    provider_code  VARCHAR2(64)  DEFAULT '',
    error_message  VARCHAR2(512) DEFAULT '',
    created_at     TIMESTAMP     DEFAULT CURRENT_TIMESTAMP NOT NULL,
    created_by     VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    updated_at     TIMESTAMP     DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_by     VARCHAR2(64)  DEFAULT 'system' NOT NULL,
    deleted        SMALLINT      DEFAULT 0 NOT NULL,
    version        INT           DEFAULT 0 NOT NULL
);
COMMENT ON TABLE bf_infra_notify_log IS '邮件/短信/企微通知发送审计记录表';
CREATE INDEX IF NOT EXISTS idx_bf_infra_nlog_tenant ON bf_infra_notify_log (tenant_id, channel_type, created_at);

-- V13 additive columns folded into CREATE TABLE definitions above for 100% repeat-execution idempotency (DM8).

-- Seed runtime security.captcha.enabled parameter (722) for zero-restart toggling
MERGE INTO bf_infra_param t
USING (
    SELECT 722 AS id, 0 AS tenant_id, 'security.captcha.enabled' AS param_key,
           '登录图形验证码开关' AS param_name, 'false' AS param_value,
           'SECURITY' AS category, 1 AS built_in,
           '运行时动态控制登录图形数学验证码（true=开启防暴力破解，false=关闭便于开发测试），修改后立即生效无需重启' AS remark
    FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, param_key, param_name, param_value, category, built_in, remark)
    VALUES (s.id, s.tenant_id, s.param_key, s.param_name, s.param_value, s.category, s.built_in, s.remark);

-- Backfill multi-step nodes_json on existing seed process definitions
UPDATE bf_wf_process_def
SET nodes_json = '[{"stepOrder":1,"nodeName":"平台超管复核","approvalMode":"OR_SIGN","approverUserIds":[400]}]'
WHERE process_code = 'mcp-high-risk-approval' AND nodes_json IS NULL;

UPDATE bf_wf_process_def
SET nodes_json = '[{"stepOrder":1,"nodeName":"双人会签终审","approvalMode":"AND_SIGN","approverUserIds":[400,401]}]'
WHERE process_code = 'expense-countersign' AND nodes_json IS NULL;

MERGE INTO bf_wf_process_def t
USING (
    SELECT 9703 AS id, 0 AS tenant_id, 'project-multistep-approval' AS process_code,
           '项目立项两级串行审批流' AS process_name, 'OR_SIGN' AS approval_mode, '[401]' AS approver_user_ids_json,
           '[{"stepOrder":1,"nodeName":"部门主管初审","approvalMode":"OR_SIGN","approverUserIds":[401]},{"stepOrder":2,"nodeName":"平台超管终审","approvalMode":"OR_SIGN","approverUserIds":[400]}]' AS nodes_json,
           '标准两级串行审批示例：先由研发主管初审通过，自动流转至平台超管终审完结' AS description,
           'ACTIVE' AS status
    FROM DUAL
) s
ON (t.id = s.id)
WHEN NOT MATCHED THEN
    INSERT (id, tenant_id, process_code, process_name, approval_mode, approver_user_ids_json, nodes_json, description, status)
    VALUES (s.id, s.tenant_id, s.process_code, s.process_name, s.approval_mode, s.approver_user_ids_json, s.nodes_json, s.description, s.status);
