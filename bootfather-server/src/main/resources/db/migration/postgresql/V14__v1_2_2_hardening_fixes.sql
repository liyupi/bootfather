-- BootFather Core v1.2.2 — Hardening Migration (PostgreSQL 17)
-- Strictly additive/remediation migration (never alters published V1..V13 scripts).

-- 1. Widen bf_infra_file_record.storage_provider from VARCHAR(32) to VARCHAR(80)
--    so dynamic storage routing prefix "cfg:" + 64-char config_code (max 68 chars) never truncates/fails.
ALTER TABLE bf_infra_file_record
    ALTER COLUMN storage_provider TYPE VARCHAR(80);

-- 2. Replace physical UNIQUE constraints on @TableLogic soft-delete tables with partial unique indexes (WHERE deleted = 0)
--    so logical deletion never blocks re-creating the same code while preserving uniqueness among active rows.
ALTER TABLE bf_tenant_package
    DROP CONSTRAINT IF EXISTS uk_bf_tenant_package_code;
CREATE UNIQUE INDEX IF NOT EXISTS uk_bf_tenant_package_code_active
    ON bf_tenant_package (package_code) WHERE deleted = 0;

ALTER TABLE bf_infra_storage_config
    DROP CONSTRAINT IF EXISTS uk_bf_infra_storage_code;
CREATE UNIQUE INDEX IF NOT EXISTS uk_bf_infra_storage_code_active
    ON bf_infra_storage_config (tenant_id, config_code) WHERE deleted = 0;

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
