-- BootFather Stage 1 Framework Metadata Table (PostgreSQL 17 + pgvector)
CREATE EXTENSION IF NOT EXISTS vector;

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

CREATE UNIQUE INDEX IF NOT EXISTS uk_bf_framework_meta_key
    ON bf_framework_metadata (tenant_id, meta_key, deleted);

INSERT INTO bf_framework_metadata (id, tenant_id, meta_key, meta_value, remark)
VALUES (100001, 0, 'platform.spec.version', '1.0.0', 'BootFather OpenAPI 3.1 契约版本'),
       (100002, 0, 'platform.db.vendor', 'POSTGRESQL', 'AI 向量一等公民 pgvector 原生支持')
ON CONFLICT (id) DO NOTHING;
