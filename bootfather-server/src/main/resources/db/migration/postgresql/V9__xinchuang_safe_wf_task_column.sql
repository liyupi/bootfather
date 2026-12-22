-- BootFather v1.0.3 — Xinchuang Cross-DB Reserved Word Hardening (PostgreSQL)
-- WHY: Dameng DM8 & Oracle treat `comment` as a hard reserved keyword; standardizing
-- the physical column name to `decision_comment` guarantees zero dm.ini hacks across
-- MySQL, PostgreSQL, Dameng DM8, and KingbaseES while preserving the REST `comment` field.
ALTER TABLE bf_wf_task RENAME COLUMN comment TO decision_comment;
