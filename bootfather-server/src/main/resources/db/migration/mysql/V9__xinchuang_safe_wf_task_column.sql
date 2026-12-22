-- BootFather v1.0.3 — Xinchuang Cross-DB Reserved Word Hardening (MySQL)
-- WHY: Dameng DM8 & Oracle treat `comment` as a hard reserved keyword; standardizing
-- the physical column name to `decision_comment` guarantees zero dm.ini hacks across
-- MySQL, PostgreSQL, Dameng DM8, and KingbaseES while preserving the REST `comment` field.
ALTER TABLE bf_wf_task
    CHANGE COLUMN comment decision_comment VARCHAR(512) DEFAULT '' COMMENT '审批批注或转办/退回原因';
