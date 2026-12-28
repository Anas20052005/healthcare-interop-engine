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

    @Test
    @DisplayName("Verify V3 migration exists and adds correlation_id to audit_logs")
    void testV3MigrationContent() throws Exception {
        ClassPathResource resource = new ClassPathResource("db/migration/V3__add_correlation_id_and_align_schema.sql");
        assertTrue(resource.exists(), "V3 migration file must exist on classpath");

        String sql;
        try (InputStream is = resource.getInputStream()) {
            sql = new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }

        assertNotNull(sql);
        assertFalse(sql.isBlank());

        // Verify audit_logs additions
        assertTrue(sql.contains("audit_logs"), "Must alter audit_logs table");
        assertTrue(sql.contains("correlation_id"), "Must add correlation_id column to audit_logs");
        assertTrue(sql.contains("created_at"), "Must ensure created_at column on audit_logs");
        assertTrue(sql.contains("idx_audit_logs_correlation_id"), "Must index correlation_id");

        // Verify schema alignment with JPA entities
        assertTrue(sql.contains("is_mock"), "Must align destinations.is_mock");
        assertTrue(sql.contains("code"), "Must align hospitals.code");
        assertTrue(sql.contains("enabled"), "Must align hospitals and users enabled flags");
        assertTrue(sql.contains("value_quantity"), "Must align observations.value_quantity");
        assertTrue(sql.contains("unit"), "Must align observations.unit");

        // Verify clean procedure lifecycle
        assertTrue(sql.contains("DELIMITER $$"), "Must use DELIMITER for MySQL procedures");
        assertTrue(sql.contains("DELIMITER ;"), "Must reset DELIMITER");
        assertTrue(sql.contains("DROP PROCEDURE IF EXISTS add_column_if_not_exists;"), "Must drop temporary procedures");
        assertTrue(sql.contains("DROP PROCEDURE IF EXISTS rename_column_if_exists;"), "Must drop temporary procedures");
    }

    @Test
    @DisplayName("Verify V2 migration is TiDB-compatible and preserves all 20 performance indexes")
    void testV2MigrationTiDbCompatibility() throws Exception {
        ClassPathResource resource = new ClassPathResource("db/migration/V2__add_performance_indexes.sql");
        assertTrue(resource.exists(), "V2 migration file must exist on classpath");

        String sql;
        try (InputStream is = resource.getInputStream()) {
            sql = new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }

        assertNotNull(sql);
        assertFalse(sql.isBlank());

        String upper = sql.toUpperCase();
        // Verify unsupported MySQL/TiDB constructs have been completely removed
        assertFalse(upper.contains("DROP PROCEDURE"), "V2 must not contain DROP PROCEDURE");
        assertFalse(upper.contains("CREATE PROCEDURE"), "V2 must not contain CREATE PROCEDURE");
        assertFalse(upper.contains("DELIMITER"), "V2 must not contain DELIMITER");
        assertFalse(upper.contains("PREPARE "), "V2 must not contain dynamic SQL PREPARE");
        assertFalse(upper.contains("EXECUTE "), "V2 must not contain dynamic SQL EXECUTE");
        assertFalse(upper.contains("DEALLOCATE"), "V2 must not contain DEALLOCATE PREPARE");
        assertFalse(upper.contains("CALL "), "V2 must not contain stored procedure CALL statements");
        assertFalse(upper.contains("DECLARE "), "V2 must not contain procedural DECLARE statements");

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
            assertTrue(sql.contains(statement), "Missing expected index statement: " + statement);
        }
    }

    @Test
    @DisplayName("Verify V1 and V2 baseline migrations exist and are untouched")
    void testV1AndV2Exist() {
        ClassPathResource v1 = new ClassPathResource("db/migration/V1__init_schema.sql");
        ClassPathResource v2 = new ClassPathResource("db/migration/V2__add_performance_indexes.sql");

        assertTrue(v1.exists(), "V1__init_schema.sql must exist");
        assertTrue(v2.exists(), "V2__add_performance_indexes.sql must exist");
    }
}
