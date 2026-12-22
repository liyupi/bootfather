-- BootFather Stage 3 Clean-Room Multi-Tenant & Foundation Infra Schema (MySQL 8.x)

CREATE TABLE IF NOT EXISTS bf_tenant_account (
    id            BIGINT       NOT NULL PRIMARY KEY,
    tenant_code   VARCHAR(64)  NOT NULL,
    tenant_name   VARCHAR(128) NOT NULL,
    contact_name  VARCHAR(64)           DEFAULT '',
    contact_phone VARCHAR(32)           DEFAULT '',
    status        VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    package_tier  VARCHAR(32)  NOT NULL DEFAULT 'STANDARD',
    max_users     INT          NOT NULL DEFAULT 50,
    expire_at     DATETIME              DEFAULT NULL,
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by    VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    updated_by    VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted       TINYINT      NOT NULL DEFAULT 0,
    version       INT          NOT NULL DEFAULT 0,
    KEY idx_bf_tenant_code (tenant_code),
    KEY idx_bf_tenant_status (status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather 多租户主档表';

CREATE TABLE IF NOT EXISTS bf_infra_dict_type (
    id         BIGINT       NOT NULL PRIMARY KEY,
    tenant_id  BIGINT       NOT NULL DEFAULT 0,
    dict_code  VARCHAR(64)  NOT NULL,
    dict_name  VARCHAR(128) NOT NULL,
    status     VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    remark     VARCHAR(255)          DEFAULT '',
    created_at DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    updated_by VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted    TINYINT      NOT NULL DEFAULT 0,
    version    INT          NOT NULL DEFAULT 0,
    KEY idx_bf_infra_dict_type_code (tenant_id, dict_code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather 数据字典类型表';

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
    created_at DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    updated_by VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted    TINYINT      NOT NULL DEFAULT 0,
    version    INT          NOT NULL DEFAULT 0,
    KEY idx_bf_infra_dict_item_code (tenant_id, dict_code, sort_order)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather 数据字典明细项表';

CREATE TABLE IF NOT EXISTS bf_infra_param (
    id          BIGINT        NOT NULL PRIMARY KEY,
    tenant_id   BIGINT        NOT NULL DEFAULT 0,
    param_key   VARCHAR(128)  NOT NULL,
    param_name  VARCHAR(128)  NOT NULL,
    param_value VARCHAR(1024) NOT NULL DEFAULT '',
    category    VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM',
    built_in    TINYINT       NOT NULL DEFAULT 0,
    remark      VARCHAR(255)           DEFAULT '',
    created_at  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by  VARCHAR(64)   NOT NULL DEFAULT 'system',
    updated_at  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    updated_by  VARCHAR(64)   NOT NULL DEFAULT 'system',
    deleted     TINYINT       NOT NULL DEFAULT 0,
    version     INT           NOT NULL DEFAULT 0,
    KEY idx_bf_infra_param_key (tenant_id, param_key),
    KEY idx_bf_infra_param_cat (tenant_id, category)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather 系统动态参数配置表';

CREATE TABLE IF NOT EXISTS bf_infra_file_record (
    id               BIGINT       NOT NULL PRIMARY KEY,
    tenant_id        BIGINT       NOT NULL DEFAULT 0,
    original_name    VARCHAR(255) NOT NULL,
    object_key       VARCHAR(512) NOT NULL,
    storage_provider VARCHAR(32)  NOT NULL DEFAULT 'local',
    content_type     VARCHAR(128)          DEFAULT 'application/octet-stream',
    file_size        BIGINT       NOT NULL DEFAULT 0,
    sha256           VARCHAR(64)           DEFAULT '',
    created_at       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by       VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    updated_by       VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted          TINYINT      NOT NULL DEFAULT 0,
    version          INT          NOT NULL DEFAULT 0,
    KEY idx_bf_infra_file_created (tenant_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather 对象存储文件元数据表';

CREATE TABLE IF NOT EXISTS bf_infra_notice (
    id             BIGINT       NOT NULL PRIMARY KEY,
    tenant_id      BIGINT       NOT NULL DEFAULT 0,
    title          VARCHAR(255) NOT NULL,
    content        TEXT         NOT NULL,
    notice_type    VARCHAR(32)  NOT NULL DEFAULT 'ANNOUNCEMENT',
    publish_status VARCHAR(32)  NOT NULL DEFAULT 'DRAFT',
    published_at   DATETIME              DEFAULT NULL,
    created_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by     VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    updated_by     VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted        TINYINT      NOT NULL DEFAULT 0,
    version        INT          NOT NULL DEFAULT 0,
    KEY idx_bf_infra_notice_status (tenant_id, publish_status, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather 平台通知公告表';

CREATE TABLE IF NOT EXISTS bf_infra_job_definition (
    id              BIGINT       NOT NULL PRIMARY KEY,
    tenant_id       BIGINT       NOT NULL DEFAULT 0,
    job_code        VARCHAR(64)  NOT NULL,
    job_name        VARCHAR(128) NOT NULL,
    handler_code    VARCHAR(128) NOT NULL,
    cron_expression VARCHAR(64)  NOT NULL,
    job_params      VARCHAR(512)          DEFAULT '',
    status          VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by      VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    updated_by      VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted         TINYINT      NOT NULL DEFAULT 0,
    version         INT          NOT NULL DEFAULT 0,
    KEY idx_bf_infra_job_code (tenant_id, job_code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather 分布式定时任务定义表';

CREATE TABLE IF NOT EXISTS bf_infra_job_execution (
    id             BIGINT        NOT NULL PRIMARY KEY,
    tenant_id      BIGINT        NOT NULL DEFAULT 0,
    job_id         BIGINT        NOT NULL,
    job_code       VARCHAR(64)   NOT NULL,
    status         VARCHAR(32)   NOT NULL DEFAULT 'SUCCESS',
    duration_ms    BIGINT        NOT NULL DEFAULT 0,
    output_message VARCHAR(1024)          DEFAULT '',
    executed_at    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_bf_infra_job_exec (tenant_id, job_id, executed_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather 定时任务执行历史记录表';

-- Seed Tenants (0=Platform Default, 1001=ACME, 1002=GLOBEX)
INSERT IGNORE INTO bf_tenant_account (id, tenant_code, tenant_name, contact_name, contact_phone, status, package_tier, max_users, expire_at)
VALUES (0, 'PLATFORM', '平台默认租户', 'System Admin', '13800000000', 'ACTIVE', 'ENTERPRISE', 9999, NULL),
       (1001, 'ACME', '星火科技租户', '张明', '13800131001', 'ACTIVE', 'PRO', 200, '2028-12-31 23:59:59'),
       (1002, 'GLOBEX', '远景制造租户', '李华', '13800131002', 'ACTIVE', 'STANDARD', 100, '2028-12-31 23:59:59');

-- Seed Dict Types & Items
INSERT IGNORE INTO bf_infra_dict_type (id, tenant_id, dict_code, dict_name, status, remark)
VALUES (700, 0, 'common_status', '通用启停状态', 'ACTIVE', '平台标准启用与停用状态字典'),
       (701, 0, 'notice_type', '通知公告类型', 'ACTIVE', '平台通知、维护与告警分类');

INSERT IGNORE INTO bf_infra_dict_item (id, tenant_id, dict_code, item_label, item_value, css_tag, sort_order, status, remark)
VALUES (710, 0, 'common_status', '启用', 'ACTIVE', 'success', 1, 'ACTIVE', '正常运行态'),
       (711, 0, 'common_status', '停用', 'DISABLED', 'danger', 2, 'ACTIVE', '已停用状态'),
       (712, 0, 'notice_type', '系统公告', 'ANNOUNCEMENT', 'primary', 1, 'ACTIVE', '版本发布与日常通知'),
       (713, 0, 'notice_type', '维护通知', 'MAINTENANCE', 'warning', 2, 'ACTIVE', '计划停机或升级窗口'),
       (714, 0, 'notice_type', '安全告警', 'ALERT', 'danger', 3, 'ACTIVE', '等保安全与紧急提醒');

-- Seed Initial Parameters
INSERT IGNORE INTO bf_infra_param (id, tenant_id, param_key, param_name, param_value, category, built_in, remark)
VALUES (720, 0, 'site.welcome', '平台欢迎语', '欢迎使用 BootFather AI 应用开发底座', 'PLATFORM', 1, '控制台默认欢迎文案'),
       (721, 0, 'ai.default.temperature', '默认模型温度系数', '0.7', 'AI', 1, 'AI 对话默认采样温度');

-- Seed Published Notice
INSERT IGNORE INTO bf_infra_notice (id, tenant_id, title, content, notice_type, publish_status, published_at)
VALUES (730, 0, 'BootFather v0.3.0 多租户与基础研发设施上线',
        '平台已正式启用可开关多租户隔离、数据字典、系统参数（支持 FastExcel 导入导出）、对象存储抽象缝隙与集群安全定时任务。',
        'ANNOUNCEMENT', 'PUBLISHED', CURRENT_TIMESTAMP);

-- Seed Built-in Scheduled Job
INSERT IGNORE INTO bf_infra_job_definition (id, tenant_id, job_code, job_name, handler_code, cron_expression, job_params, status)
VALUES (740, 0, 'system.health.digest', '平台健康巡检摘要', 'system.health.digest', '0 0/30 * * * ?', '{"includeMemory":true}', 'ACTIVE');

-- Seed Permissions & Sidebar Menus (330..346, sort_order=20 after iam:system=10)
INSERT IGNORE INTO bf_iam_permission (id, tenant_id, parent_id, perm_code, perm_name, perm_type, route_path, component_path, icon, sort_order, visible, status)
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
       (346, 0, 336, 'infra:job:write', '任务维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE');
