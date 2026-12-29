-- V3__add_correlation_id_and_align_schema.sql
-- Safely add missing columns and align table schemas with JPA entities for TiDB Cloud Starter
-- Uses TiDB-native conditional DDL (IF NOT EXISTS / IF EXISTS) for idempotent reruns without procedural SQL

-- 1. audit_logs: add correlation_id, created_at, widen details to TEXT, and index correlation_id
ALTER TABLE `audit_logs` ADD COLUMN IF NOT EXISTS `correlation_id` VARCHAR(100) NULL;
ALTER TABLE `audit_logs` ADD COLUMN IF NOT EXISTS `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE `audit_logs` MODIFY COLUMN IF EXISTS `details` TEXT NULL;
CREATE INDEX IF NOT EXISTS `idx_audit_logs_correlation_id` ON `audit_logs` (`correlation_id`);

-- Backfill created_at from historical timestamp for rows inserted before created_at was added
UPDATE `audit_logs`
SET `created_at` = `timestamp`
WHERE `timestamp` IS NOT NULL
  AND (`created_at` IS NULL OR `created_at` > `timestamp`);

-- 2. destinations: align mock -> is_mock (data-preserving rename with fallback add) and widen auth_token
ALTER TABLE `destinations` CHANGE COLUMN IF EXISTS `mock` `is_mock` BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE `destinations` ADD COLUMN IF NOT EXISTS `is_mock` BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE `destinations` MODIFY COLUMN IF EXISTS `auth_token` VARCHAR(1000) NULL;

-- 3. hospitals: align identifier -> code (preserving V1 width of 100 and UNIQUE constraint), active -> enabled, and add missing fields
ALTER TABLE `hospitals` CHANGE COLUMN IF EXISTS `identifier` `code` VARCHAR(100) NOT NULL;
ALTER TABLE `hospitals` ADD COLUMN IF NOT EXISTS `code` VARCHAR(50) NOT NULL;
ALTER TABLE `hospitals` CHANGE COLUMN IF EXISTS `active` `enabled` BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE `hospitals` ADD COLUMN IF NOT EXISTS `enabled` BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE `hospitals` ADD COLUMN IF NOT EXISTS `email` VARCHAR(100) NULL;
ALTER TABLE `hospitals` ADD COLUMN IF NOT EXISTS `phone` VARCHAR(50) NULL;
ALTER TABLE `hospitals` ADD COLUMN IF NOT EXISTS `address` VARCHAR(255) NULL;
ALTER TABLE `hospitals` ADD COLUMN IF NOT EXISTS `updated_at` DATETIME NULL;

-- 4. observations: align value_numeric -> value_quantity and units -> unit
ALTER TABLE `observations` CHANGE COLUMN IF EXISTS `value_numeric` `value_quantity` DOUBLE NULL;
ALTER TABLE `observations` ADD COLUMN IF NOT EXISTS `value_quantity` DOUBLE NULL;
ALTER TABLE `observations` CHANGE COLUMN IF EXISTS `units` `unit` VARCHAR(50) NULL;
ALTER TABLE `observations` ADD COLUMN IF NOT EXISTS `unit` VARCHAR(50) NULL;

-- 5. users: align active -> enabled
ALTER TABLE `users` CHANGE COLUMN IF EXISTS `active` `enabled` BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE `users` ADD COLUMN IF NOT EXISTS `enabled` BOOLEAN NOT NULL DEFAULT TRUE;
