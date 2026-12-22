-- BootFather Stage 7 Clean-Room Low-Code Dynamic Form Engine & Full-Stack Codegen Schema (MySQL 8.x)

CREATE TABLE IF NOT EXISTS bf_lc_form_schema (
    id               BIGINT       NOT NULL PRIMARY KEY,
    tenant_id        BIGINT       NOT NULL DEFAULT 0,
    form_code        VARCHAR(64)  NOT NULL,
    form_name        VARCHAR(128) NOT NULL,
    description      VARCHAR(512)          DEFAULT '',
    schema_json      MEDIUMTEXT   NOT NULL,
    status           VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    submission_count INT          NOT NULL DEFAULT 0,
    created_at       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by       VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    updated_by       VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted          TINYINT      NOT NULL DEFAULT 0,
    version          INT          NOT NULL DEFAULT 0,
    KEY idx_bf_lc_form_code (tenant_id, form_code),
    KEY idx_bf_lc_form_status (tenant_id, status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather 轻量化 JSON Schema 动态表单定义表';

CREATE TABLE IF NOT EXISTS bf_lc_form_submission (
    id             BIGINT       NOT NULL PRIMARY KEY,
    tenant_id      BIGINT       NOT NULL DEFAULT 0,
    form_id        BIGINT       NOT NULL,
    form_code      VARCHAR(64)  NOT NULL,
    data_json      MEDIUMTEXT   NOT NULL,
    submitter_id   BIGINT       NOT NULL DEFAULT 0,
    submitter_name VARCHAR(64)  NOT NULL DEFAULT '',
    created_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by     VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    updated_by     VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted        TINYINT      NOT NULL DEFAULT 0,
    version        INT          NOT NULL DEFAULT 0,
    KEY idx_bf_lc_sub_form (tenant_id, form_id, created_at),
    KEY idx_bf_lc_sub_user (tenant_id, submitter_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather 动态表单业务填报记录表';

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
    columns_json      MEDIUMTEXT   NOT NULL,
    status            VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    created_at        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by        VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    updated_by        VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted           TINYINT      NOT NULL DEFAULT 0,
    version           INT          NOT NULL DEFAULT 0,
    KEY idx_bf_codegen_bp_code (tenant_id, blueprint_code),
    KEY idx_bf_codegen_bp_table (tenant_id, table_name)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather 全栈代码生成蓝图定义表';

-- Seed Dynamic Form 9001: asset-requisition
INSERT IGNORE INTO bf_lc_form_schema (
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
);

-- Seed Codegen Blueprint 9101: asset-requisition
INSERT IGNORE INTO bf_codegen_blueprint (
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
    '[{"columnName":"applicant_name","fieldName":"applicantName","javaType":"String","sqlTypeMysql":"VARCHAR(64)","sqlTypePg":"VARCHAR(64)","label":"领用人姓名","required":true,"searchable":true,"listVisible":true,"formComponent":"INPUT"},{"columnName":"asset_name","fieldName":"assetName","javaType":"String","sqlTypeMysql":"VARCHAR(128)","sqlTypePg":"VARCHAR(128)","label":"资产名称","required":true,"searchable":true,"listVisible":true,"formComponent":"INPUT"},{"columnName":"asset_code","fieldName":"assetCode","javaType":"String","sqlTypeMysql":"VARCHAR(64)","sqlTypePg":"VARCHAR(64)","label":"资产编号","required":true,"searchable":true,"listVisible":true,"formComponent":"INPUT"},{"columnName":"quantity","fieldName":"quantity","javaType":"Integer","sqlTypeMysql":"INT","sqlTypePg":"INTEGER","label":"领用数量","required":true,"searchable":false,"listVisible":true,"formComponent":"NUMBER"},{"columnName":"estimated_value","fieldName":"estimatedValue","javaType":"BigDecimal","sqlTypeMysql":"DECIMAL(14,2)","sqlTypePg":"NUMERIC(14,2)","label":"资产估值金额","required":false,"searchable":false,"listVisible":true,"formComponent":"NUMBER"},{"columnName":"requisition_date","fieldName":"requisitionDate","javaType":"LocalDate","sqlTypeMysql":"DATE","sqlTypePg":"DATE","label":"领用日期","required":true,"searchable":false,"listVisible":true,"formComponent":"DATE"},{"columnName":"urgent","fieldName":"urgent","javaType":"Boolean","sqlTypeMysql":"TINYINT(1)","sqlTypePg":"BOOLEAN","label":"是否加急","required":false,"searchable":false,"listVisible":true,"formComponent":"SWITCH"},{"columnName":"remark","fieldName":"remark","javaType":"String","sqlTypeMysql":"VARCHAR(512)","sqlTypePg":"VARCHAR(512)","label":"备注说明","required":false,"searchable":false,"listVisible":false,"formComponent":"TEXTAREA"}]',
    'ACTIVE'
);

-- Seed Low-Code & Codegen Permissions & Sidebar Menus (380..384)
INSERT IGNORE INTO bf_iam_permission (
    id, tenant_id, parent_id, perm_code, perm_name, perm_type, route_path, component_path, icon, sort_order, visible, status
) VALUES
    (380, 0, 0, 'lowcode:root', '低代码与研发提效', 'DIRECTORY', '/lowcode', NULL, 'Code2', 40, 1, 'ACTIVE'),
    (381, 0, 380, 'lowcode:form:read', '动态表单引擎', 'MENU', '/lowcode/forms', 'lowcode/DynamicFormsView', 'FormInput', 1, 1, 'ACTIVE'),
    (382, 0, 381, 'lowcode:form:write', '动态表单维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE'),
    (383, 0, 380, 'codegen:manage:read', '代码生成器', 'MENU', '/lowcode/codegen', 'lowcode/CodegenView', 'FileCode2', 2, 1, 'ACTIVE'),
    (384, 0, 383, 'codegen:manage:write', '代码蓝图维护', 'BUTTON', NULL, NULL, NULL, 1, 0, 'ACTIVE');

-- Grant lowcode:root (380) & lowcode:form:read (381) to DEPT_MANAGER (201) and STAFF_MEMBER (202)
INSERT IGNORE INTO bf_iam_role_permission (id, tenant_id, role_id, permission_id)
VALUES (530, 0, 201, 380),
       (531, 0, 201, 381),
       (532, 0, 202, 380),
       (533, 0, 202, 381);
