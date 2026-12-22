-- BootFather Stage 1 Framework Metadata Table (MySQL 8.x)
CREATE TABLE IF NOT EXISTS bf_framework_metadata (
    id          BIGINT       NOT NULL PRIMARY KEY,
    tenant_id   BIGINT       NOT NULL DEFAULT 0,
    meta_key    VARCHAR(100) NOT NULL,
    meta_value  VARCHAR(500) NOT NULL,
    remark      VARCHAR(255)          DEFAULT '',
    created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by  VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    updated_by  VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted     TINYINT      NOT NULL DEFAULT 0,
    version     INT          NOT NULL DEFAULT 0,
    UNIQUE KEY uk_bf_framework_meta_key (tenant_id, meta_key, deleted)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'BootFather 平台运行元数据表';

INSERT IGNORE INTO bf_framework_metadata (id, tenant_id, meta_key, meta_value, remark)
VALUES (100001, 0, 'platform.spec.version', '1.0.0', 'BootFather OpenAPI 3.1 契约版本'),
       (100002, 0, 'platform.db.vendor', 'MYSQL', '默认零门槛数据库主力');
