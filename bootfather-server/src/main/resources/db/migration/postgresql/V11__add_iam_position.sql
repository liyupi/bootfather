-- ==============================================================================
-- BootFather v1.0.5 — IAM Position Management Table & Menu Seeds (PostgreSQL)
-- Seed IDs follow REPO_MAP.md reservation: permission 420+, role_permission 570+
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
