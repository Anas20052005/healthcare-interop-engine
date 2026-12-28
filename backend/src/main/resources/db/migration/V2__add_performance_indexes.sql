-- V2__add_performance_indexes.sql
-- Composite performance indexes for query optimization, retry polling, and tenant-scoped lookups
-- Uses TiDB-compatible idempotent CREATE INDEX IF NOT EXISTS statements (no stored procedures or dynamic SQL)

-- Audit logs indexes
CREATE INDEX IF NOT EXISTS `idx_audit_logs_hospital_id` ON `audit_logs` (`hospital_id`);
CREATE INDEX IF NOT EXISTS `idx_audit_logs_timestamp` ON `audit_logs` (`timestamp`);
CREATE INDEX IF NOT EXISTS `idx_audit_logs_action` ON `audit_logs` (`action`);
CREATE INDEX IF NOT EXISTS `idx_audit_logs_outcome` ON `audit_logs` (`outcome`);
CREATE INDEX IF NOT EXISTS `idx_audit_logs_resource_type` ON `audit_logs` (`resource_type`);

-- Delivery results indexes for bounded retry polling and hospital delivery history
CREATE INDEX IF NOT EXISTS `idx_deliv_status_retry` ON `delivery_results` (`status`, `next_retry_at`);
CREATE INDEX IF NOT EXISTS `idx_deliv_hospital_status` ON `delivery_results` (`hospital_id`, `status`);
CREATE INDEX IF NOT EXISTS `idx_deliv_hospital_attempt` ON `delivery_results` (`hospital_id`, `attempt_timestamp`);
CREATE INDEX IF NOT EXISTS `idx_deliv_conversion_id` ON `delivery_results` (`conversion_id`);

-- Conversion history indexes
CREATE INDEX IF NOT EXISTS `idx_conv_hosp_created` ON `conversions` (`hospital_id`, `created_at`);
CREATE INDEX IF NOT EXISTS `idx_conv_hosp_status` ON `conversions` (`hospital_id`, `status`);
CREATE INDEX IF NOT EXISTS `idx_conv_msg_ctrl` ON `conversions` (`message_control_id`);

-- Clinical data indexes for fast patient demographic and observation lookup
CREATE INDEX IF NOT EXISTS `idx_patient_ident_hosp` ON `patients` (`patient_identifier`, `hospital_id`);
CREATE INDEX IF NOT EXISTS `idx_patient_hosp_created` ON `patients` (`hospital_id`, `created_at`);

CREATE INDEX IF NOT EXISTS `idx_enc_patient_hosp` ON `encounters` (`patient_id`, `hospital_id`);
CREATE INDEX IF NOT EXISTS `idx_enc_ident_hosp` ON `encounters` (`encounter_identifier`, `hospital_id`);
CREATE INDEX IF NOT EXISTS `idx_enc_hosp_created` ON `encounters` (`hospital_id`, `created_at`);

CREATE INDEX IF NOT EXISTS `idx_obs_patient_hosp` ON `observations` (`patient_id`, `hospital_id`);
CREATE INDEX IF NOT EXISTS `idx_obs_encounter_hosp` ON `observations` (`encounter_id`, `hospital_id`);
CREATE INDEX IF NOT EXISTS `idx_obs_hosp_created` ON `observations` (`hospital_id`, `created_at`);
