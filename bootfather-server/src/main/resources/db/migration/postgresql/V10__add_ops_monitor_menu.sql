-- ==============================================================================
-- BootFather v1.0.4 — System Operations Monitor Menu & Permissions (PostgreSQL)
-- Seed IDs follow REPO_MAP.md reservation: bf_iam_permission 410+, role_permission 560+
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
