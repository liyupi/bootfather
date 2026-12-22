-- BootFather Core v1.2.2 — Hardening Migration (MySQL 8.x)
-- Strictly additive/remediation migration (never alters published V1..V13 scripts).

-- 1. Widen bf_infra_file_record.storage_provider from VARCHAR(32) to VARCHAR(80)
--    so dynamic storage routing prefix "cfg:" + 64-char config_code (max 68 chars) never truncates/fails.
ALTER TABLE bf_infra_file_record
    MODIFY COLUMN storage_provider VARCHAR(80) NOT NULL DEFAULT 'local' COMMENT '对象存储提供方（local / s3 / cfg:<code>）';

-- 2. Replace physical UNIQUE indexes on @TableLogic soft-delete tables with regular query indexes
--    so logical deletion (deleted = 1) never blocks re-creating the same code with DuplicateKeyException (HTTP 500).
ALTER TABLE bf_tenant_package
    DROP INDEX uk_bf_tenant_package_code,
    ADD INDEX idx_bf_tenant_package_code (package_code);

ALTER TABLE bf_infra_storage_config
    DROP INDEX uk_bf_infra_storage_code,
    ADD INDEX idx_bf_infra_storage_code (tenant_id, config_code);

-- 3. Backfill default model pricing per 1M tokens for built-in seed providers
--    (V12 matched provider_code='deepseek' etc. while V4 seeded 'deepseek-chat'/'dashscope-qwen'/'volcengine-doubao').
--    Guarded by zero-price predicate so custom operator pricing is never overwritten.
UPDATE bf_ai_provider
SET input_price_per_1m = 2.0000, output_price_per_1m = 8.0000
WHERE provider_type = 'DEEPSEEK' AND input_price_per_1m = 0 AND output_price_per_1m = 0;

UPDATE bf_ai_provider
SET input_price_per_1m = 0.8000, output_price_per_1m = 2.0000
WHERE provider_type IN ('DASHSCOPE', 'VOLCENGINE') AND input_price_per_1m = 0 AND output_price_per_1m = 0;

UPDATE bf_ai_provider
SET input_price_per_1m = 1.0000, output_price_per_1m = 1.0000
WHERE provider_type = 'ZHIPU' AND input_price_per_1m = 0 AND output_price_per_1m = 0;
