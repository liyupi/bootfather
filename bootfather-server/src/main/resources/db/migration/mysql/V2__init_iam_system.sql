-- BootFather Stage 2 Clean-Room IAM & Security Audit Schema (MySQL 8.x)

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
    created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by  VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    updated_by  VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted     TINYINT      NOT NULL DEFAULT 0,
    version     INT          NOT NULL DEFAULT 0,
    KEY idx_bf_iam_dept_parent (tenant_id, parent_id),
    KEY idx_bf_iam_dept_code (tenant_id, dept_code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather 部门组织架构表';

CREATE TABLE IF NOT EXISTS bf_iam_role (
    id          BIGINT       NOT NULL PRIMARY KEY,
    tenant_id   BIGINT       NOT NULL DEFAULT 0,
    role_code   VARCHAR(64)  NOT NULL,
    role_name   VARCHAR(128) NOT NULL,
    data_scope  VARCHAR(32)  NOT NULL DEFAULT 'SELF_ONLY',
    status      VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    description VARCHAR(255)          DEFAULT '',
    created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by  VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    updated_by  VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted     TINYINT      NOT NULL DEFAULT 0,
    version     INT          NOT NULL DEFAULT 0,
    KEY idx_bf_iam_role_code (tenant_id, role_code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather 角色与数据权限表';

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
    visible        TINYINT      NOT NULL DEFAULT 1,
    status         VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    created_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by     VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    updated_by     VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted        TINYINT      NOT NULL DEFAULT 0,
    version        INT          NOT NULL DEFAULT 0,
    KEY idx_bf_iam_perm_parent (tenant_id, parent_id),
    KEY idx_bf_iam_perm_code (tenant_id, perm_code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather 菜单与细粒度权限资源表';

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
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by      VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    updated_by      VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted         TINYINT      NOT NULL DEFAULT 0,
    version         INT          NOT NULL DEFAULT 0,
    KEY idx_bf_iam_user_username (tenant_id, username),
    KEY idx_bf_iam_user_dept (tenant_id, department_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather 平台用户账号表';

CREATE TABLE IF NOT EXISTS bf_iam_user_role (
    id        BIGINT NOT NULL PRIMARY KEY,
    tenant_id BIGINT NOT NULL DEFAULT 0,
    user_id   BIGINT NOT NULL,
    role_id   BIGINT NOT NULL,
    UNIQUE KEY uk_bf_iam_user_role (user_id, role_id),
    KEY idx_bf_iam_user_role_role (role_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather 用户与角色关联表';

CREATE TABLE IF NOT EXISTS bf_iam_role_permission (
    id            BIGINT NOT NULL PRIMARY KEY,
    tenant_id     BIGINT NOT NULL DEFAULT 0,
    role_id       BIGINT NOT NULL,
    permission_id BIGINT NOT NULL,
    UNIQUE KEY uk_bf_iam_role_perm (role_id, permission_id),
    KEY idx_bf_iam_role_perm_perm (permission_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather 角色与权限关联表';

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
    success       TINYINT      NOT NULL DEFAULT 1,
    detail        VARCHAR(512)          DEFAULT '',
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_bf_iam_audit_created (tenant_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather 等保不可篡改操作审计表';

CREATE TABLE IF NOT EXISTS bf_iam_login_record (
    id          BIGINT       NOT NULL PRIMARY KEY,
    tenant_id   BIGINT       NOT NULL DEFAULT 0,
    username    VARCHAR(64)  NOT NULL,
    device_type VARCHAR(32)  NOT NULL DEFAULT 'WEB',
    client_ip   VARCHAR(64)           DEFAULT '',
    user_agent  VARCHAR(255)          DEFAULT '',
    success     TINYINT      NOT NULL DEFAULT 1,
    message     VARCHAR(255)          DEFAULT '',
    created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_bf_iam_login_created (tenant_id, created_at),
    KEY idx_bf_iam_login_user (tenant_id, username)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather 登录审计记录表';

-- Seed Departments
INSERT IGNORE INTO bf_iam_department (id, tenant_id, parent_id, ancestors, dept_code, dept_name, leader_name, sort_order, status)
VALUES (100, 0, 0, '0', 'HQ', 'BootFather 总部', 'System Admin', 1, 'ACTIVE'),
       (101, 0, 100, '0,100', 'ENG', '研发工程中心', 'Engineering Lead', 2, 'ACTIVE'),
       (102, 0, 100, '0,100', 'FIN', '财务合规中心', 'Finance Lead', 3, 'ACTIVE');

-- Seed Roles
INSERT IGNORE INTO bf_iam_role (id, tenant_id, role_code, role_name, data_scope, status, description)
VALUES (200, 0, 'SUPER_ADMIN', '超级管理员', 'ALL', 'ACTIVE', '拥有全平台治理权限与全量行级数据范围'),
       (201, 0, 'DEPT_MANAGER', '部门主管', 'DEPT_AND_CHILDREN', 'ACTIVE', '可查看本部门及下级子部门数据与安全审计'),
       (202, 0, 'STAFF_MEMBER', '普通成员', 'SELF_ONLY', 'ACTIVE', '仅限查看本人基础档案数据');

-- Seed Permissions / Menus
INSERT IGNORE INTO bf_iam_permission (id, tenant_id, parent_id, perm_code, perm_name, perm_type, route_path, component_path, icon, sort_order, visible, status)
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
       (316, 0, 305, 'iam:session:kick', '踢出下线', 'BUTTON', NULL, NULL, NULL, 2, 0, 'ACTIVE');

-- Seed Role-Permission Bindings (SUPER_ADMIN automatically inherits all active permissions)
INSERT IGNORE INTO bf_iam_role_permission (id, tenant_id, role_id, permission_id)
VALUES (501, 0, 201, 300),
       (502, 0, 201, 301),
       (503, 0, 201, 304),
       (504, 0, 201, 305),
       (505, 0, 202, 300),
       (506, 0, 202, 301);

-- Seed Users (bootstrap placeholders replaced with per-instance salted SM3 hashes on startup)
INSERT IGNORE INTO bf_iam_user (id, tenant_id, username, password_hash, display_name, email, phone_encrypted, department_id, status)
VALUES (400, 0, 'admin', '__BOOTSTRAP_ADMIN__', '平台超级管理员', 'admin@bootfather.com', NULL, 100, 'ACTIVE'),
       (401, 0, 'eng_lead', '__BOOTSTRAP_LEAD__', '研发工程主管', 'eng_lead@bootfather.com', NULL, 101, 'ACTIVE'),
       (402, 0, 'fin_staff', '__BOOTSTRAP_STAFF__', '财务合规专员', 'fin_staff@bootfather.com', NULL, 102, 'ACTIVE');

-- Seed User-Role Bindings
INSERT IGNORE INTO bf_iam_user_role (id, tenant_id, user_id, role_id)
VALUES (601, 0, 400, 200),
       (602, 0, 401, 201),
       (603, 0, 402, 202);
