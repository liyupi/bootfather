-- BootFather Core v1.2.0 Red-Team Perfection Migration (MySQL 8.x)
-- Adds 1 table (bf_infra_notify_log -> clean 50 bf_* tables total) + multi-step workflow & form-workflow columns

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
    created_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by     VARCHAR(64)  NOT NULL DEFAULT 'system',
    updated_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    updated_by     VARCHAR(64)  NOT NULL DEFAULT 'system',
    deleted        TINYINT      NOT NULL DEFAULT 0,
    version        INT          NOT NULL DEFAULT 0,
    KEY idx_bf_infra_nlog_tenant (tenant_id, channel_type, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '邮件/短信/企微通知发送审计记录表';

ALTER TABLE bf_wf_process_def ADD COLUMN nodes_json TEXT;
ALTER TABLE bf_wf_task ADD COLUMN step_order INT NOT NULL DEFAULT 1;
ALTER TABLE bf_wf_task ADD COLUMN step_name VARCHAR(128) DEFAULT '';
ALTER TABLE bf_lc_form_schema ADD COLUMN workflow_process_code VARCHAR(64) DEFAULT '';
ALTER TABLE bf_lc_form_submission ADD COLUMN workflow_instance_no VARCHAR(64) DEFAULT '';

-- Seed runtime security.captcha.enabled parameter (722) for zero-restart toggling
INSERT IGNORE INTO bf_infra_param (
    id, tenant_id, param_key, param_name, param_value, category, built_in, remark
) VALUES
    (722, 0, 'security.captcha.enabled', '登录图形验证码开关', 'false', 'SECURITY', 1,
     '运行时动态控制登录图形数学验证码（true=开启防暴力破解，false=关闭便于开发测试），修改后立即生效无需重启');

-- Backfill multi-step nodes_json on existing seed process definitions
UPDATE bf_wf_process_def
SET nodes_json = '[{"stepOrder":1,"nodeName":"平台超管复核","approvalMode":"OR_SIGN","approverUserIds":[400]}]'
WHERE process_code = 'mcp-high-risk-approval' AND (nodes_json IS NULL OR nodes_json = '');

UPDATE bf_wf_process_def
SET nodes_json = '[{"stepOrder":1,"nodeName":"双人会签终审","approvalMode":"AND_SIGN","approverUserIds":[400,401]}]'
WHERE process_code = 'expense-countersign' AND (nodes_json IS NULL OR nodes_json = '');

INSERT IGNORE INTO bf_wf_process_def (
    id, tenant_id, process_code, process_name, approval_mode, approver_user_ids_json, nodes_json, description, status
) VALUES (
    9703, 0, 'project-multistep-approval', '项目立项两级串行审批流', 'OR_SIGN', '[401]',
    '[{"stepOrder":1,"nodeName":"部门主管初审","approvalMode":"OR_SIGN","approverUserIds":[401]},{"stepOrder":2,"nodeName":"平台超管终审","approvalMode":"OR_SIGN","approverUserIds":[400]}]',
    '标准两级串行审批示例：先由研发主管初审通过，自动流转至平台超管终审完结', 'ACTIVE'
);
