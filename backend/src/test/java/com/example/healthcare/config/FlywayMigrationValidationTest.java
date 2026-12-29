package com.example.healthcare.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FlywayMigrationValidationTest {

    private String readMigration(String fileName) throws Exception {
        ClassPathResource resource = new ClassPathResource("db/migration/" + fileName);
        assertTrue(resource.exists(), fileName + " must exist on classpath");

        try (InputStream is = resource.getInputStream()) {
            String sql = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            assertNotNull(sql);
            assertFalse(sql.isBlank(), fileName + " must not be blank");
            return sql;
        }
    }

    private void assertNoUnsupportedTiDbConstructs(String sql, String label) {
        String upper = sql.toUpperCase();
        assertFalse(upper.contains("DROP PROCEDURE"), label + " must not contain DROP PROCEDURE");
        assertFalse(upper.contains("CREATE PROCEDURE"), label + " must not contain CREATE PROCEDURE");
        assertFalse(upper.contains("DELIMITER"), label + " must not contain DELIMITER");
        assertFalse(upper.contains("PREPARE "), label + " must not contain dynamic SQL PREPARE");
        assertFalse(upper.contains("EXECUTE "), label + " must not contain dynamic SQL EXECUTE");
        assertFalse(upper.contains("DEALLOCATE"), label + " must not contain DEALLOCATE PREPARE");
        assertFalse(upper.contains("CALL "), label + " must not contain stored procedure CALL statements");
        assertFalse(upper.contains("DECLARE "), label + " must not contain procedural DECLARE statements");
    }

    @Test
    @DisplayName("Verify V1, V2, and V3 migrations exist on classpath")
    void testAllMigrationsExist() {
        assertTrue(new ClassPathResource("db/migration/V1__init_schema.sql").exists(),
                "V1__init_schema.sql must exist");
        assertTrue(new ClassPathResource("db/migration/V2__add_performance_indexes.sql").exists(),
                "V2__add_performance_indexes.sql must exist");
        assertTrue(new ClassPathResource("db/migration/V3__add_correlation_id_and_align_schema.sql").exists(),
                "V3__add_correlation_id_and_align_schema.sql must exist");
    }

    @Test
    @DisplayName("Verify V2 migration is TiDB-compatible and preserves all 20 performance indexes")
    void testV2MigrationTiDbCompatibility() throws Exception {
        String sql = readMigration("V2__add_performance_indexes.sql");
        assertNoUnsupportedTiDbConstructs(sql, "V2");

        // Verify all 20 intended performance indexes and their column definitions are preserved
        String[] expectedStatements = {
                "CREATE INDEX IF NOT EXISTS `idx_audit_logs_hospital_id` ON `audit_logs` (`hospital_id`);",
                "CREATE INDEX IF NOT EXISTS `idx_audit_logs_timestamp` ON `audit_logs` (`timestamp`);",
                "CREATE INDEX IF NOT EXISTS `idx_audit_logs_action` ON `audit_logs` (`action`);",
                "CREATE INDEX IF NOT EXISTS `idx_audit_logs_outcome` ON `audit_logs` (`outcome`);",
                "CREATE INDEX IF NOT EXISTS `idx_audit_logs_resource_type` ON `audit_logs` (`resource_type`);",
                "CREATE INDEX IF NOT EXISTS `idx_deliv_status_retry` ON `delivery_results` (`status`, `next_retry_at`);",
                "CREATE INDEX IF NOT EXISTS `idx_deliv_hospital_status` ON `delivery_results` (`hospital_id`, `status`);",
                "CREATE INDEX IF NOT EXISTS `idx_deliv_hospital_attempt` ON `delivery_results` (`hospital_id`, `attempt_timestamp`);",
                "CREATE INDEX IF NOT EXISTS `idx_deliv_conversion_id` ON `delivery_results` (`conversion_id`);",
                "CREATE INDEX IF NOT EXISTS `idx_conv_hosp_created` ON `conversions` (`hospital_id`, `created_at`);",
                "CREATE INDEX IF NOT EXISTS `idx_conv_hosp_status` ON `conversions` (`hospital_id`, `status`);",
                "CREATE INDEX IF NOT EXISTS `idx_conv_msg_ctrl` ON `conversions` (`message_control_id`);",
                "CREATE INDEX IF NOT EXISTS `idx_patient_ident_hosp` ON `patients` (`patient_identifier`, `hospital_id`);",
                "CREATE INDEX IF NOT EXISTS `idx_patient_hosp_created` ON `patients` (`hospital_id`, `created_at`);",
                "CREATE INDEX IF NOT EXISTS `idx_enc_patient_hosp` ON `encounters` (`patient_id`, `hospital_id`);",
                "CREATE INDEX IF NOT EXISTS `idx_enc_ident_hosp` ON `encounters` (`encounter_identifier`, `hospital_id`);",
                "CREATE INDEX IF NOT EXISTS `idx_enc_hosp_created` ON `encounters` (`hospital_id`, `created_at`);",
                "CREATE INDEX IF NOT EXISTS `idx_obs_patient_hosp` ON `observations` (`patient_id`, `hospital_id`);",
                "CREATE INDEX IF NOT EXISTS `idx_obs_encounter_hosp` ON `observations` (`encounter_id`, `hospital_id`);",
                "CREATE INDEX IF NOT EXISTS `idx_obs_hosp_created` ON `observations` (`hospital_id`, `created_at`);"
        };

        for (String statement : expectedStatements) {
            assertTrue(sql.contains(statement), "Missing expected V2 index statement: " + statement);
        }
    }

    @Test
    @DisplayName("Verify V3 migration is TiDB-compatible and preserves all schema alignment operations")
    void testV3MigrationTiDbCompatibility() throws Exception {
        String sql = readMigration("V3__add_correlation_id_and_align_schema.sql");
        assertNoUnsupportedTiDbConstructs(sql, "V3");

        String upper = sql.toUpperCase();
        assertFalse(upper.contains("DROP TABLE"), "V3 must not drop tables");
        assertFalse(upper.contains("TRUNCATE "), "V3 must not truncate tables");
        assertFalse(upper.contains("DELETE FROM"), "V3 must not delete application data");

        String[] expectedStatements = {
                // 1. audit_logs
                "ALTER TABLE `audit_logs` ADD COLUMN IF NOT EXISTS `correlation_id` VARCHAR(100) NULL;",
                "ALTER TABLE `audit_logs` ADD COLUMN IF NOT EXISTS `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP;",
                "ALTER TABLE `audit_logs` MODIFY COLUMN IF EXISTS `details` TEXT NULL;",
                "CREATE INDEX IF NOT EXISTS `idx_audit_logs_correlation_id` ON `audit_logs` (`correlation_id`);",
                // 2. destinations
                "ALTER TABLE `destinations` CHANGE COLUMN IF EXISTS `mock` `is_mock` BOOLEAN NOT NULL DEFAULT FALSE;",
                "ALTER TABLE `destinations` ADD COLUMN IF NOT EXISTS `is_mock` BOOLEAN NOT NULL DEFAULT FALSE;",
                "ALTER TABLE `destinations` MODIFY COLUMN IF EXISTS `auth_token` VARCHAR(1000) NULL;",
                // 3. hospitals
                "ALTER TABLE `hospitals` CHANGE COLUMN IF EXISTS `identifier` `code` VARCHAR(100) NOT NULL;",
                "ALTER TABLE `hospitals` ADD COLUMN IF NOT EXISTS `code` VARCHAR(50) NOT NULL;",
                "ALTER TABLE `hospitals` CHANGE COLUMN IF EXISTS `active` `enabled` BOOLEAN NOT NULL DEFAULT TRUE;",
                "ALTER TABLE `hospitals` ADD COLUMN IF NOT EXISTS `enabled` BOOLEAN NOT NULL DEFAULT TRUE;",
                "ALTER TABLE `hospitals` ADD COLUMN IF NOT EXISTS `email` VARCHAR(100) NULL;",
                "ALTER TABLE `hospitals` ADD COLUMN IF NOT EXISTS `phone` VARCHAR(50) NULL;",
                "ALTER TABLE `hospitals` ADD COLUMN IF NOT EXISTS `address` VARCHAR(255) NULL;",
                "ALTER TABLE `hospitals` ADD COLUMN IF NOT EXISTS `updated_at` DATETIME NULL;",
                // 4. observations
                "ALTER TABLE `observations` CHANGE COLUMN IF EXISTS `value_numeric` `value_quantity` DOUBLE NULL;",
                "ALTER TABLE `observations` ADD COLUMN IF NOT EXISTS `value_quantity` DOUBLE NULL;",
                "ALTER TABLE `observations` CHANGE COLUMN IF EXISTS `units` `unit` VARCHAR(50) NULL;",
                "ALTER TABLE `observations` ADD COLUMN IF NOT EXISTS `unit` VARCHAR(50) NULL;",
                // 5. users
                "ALTER TABLE `users` CHANGE COLUMN IF EXISTS `active` `enabled` BOOLEAN NOT NULL DEFAULT TRUE;",
                "ALTER TABLE `users` ADD COLUMN IF NOT EXISTS `enabled` BOOLEAN NOT NULL DEFAULT TRUE;"
        };

        for (String statement : expectedStatements) {
            assertTrue(sql.contains(statement), "Missing expected V3 statement: " + statement);
        }

        // Verify backfill UPDATE for audit_logs.created_at is preserved
        assertTrue(sql.contains("UPDATE `audit_logs`"), "V3 must backfill audit_logs.created_at");
        assertTrue(sql.contains("SET `created_at` = `timestamp`"), "V3 must set created_at from timestamp");
    }
}
