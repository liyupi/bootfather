-- BootFather Stage 5 Clean-Room Permission-Aware AI RAG Schema (PostgreSQL 17 + pgvector)
CREATE EXTENSION IF NOT EXISTS vector;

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
    embedding        vector(256),
    deleted          SMALLINT     NOT NULL DEFAULT 0,
    created_at       TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_bf_rag_chunk_kb_scope
    ON bf_rag_chunk (tenant_id, deleted, kb_id, visibility_scope, department_id);
CREATE INDEX IF NOT EXISTS idx_bf_rag_chunk_doc
    ON bf_rag_chunk (tenant_id, document_id);
CREATE INDEX IF NOT EXISTS idx_bf_rag_chunk_embedding_hnsw
    ON bf_rag_chunk USING hnsw (embedding vector_cosine_ops);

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
