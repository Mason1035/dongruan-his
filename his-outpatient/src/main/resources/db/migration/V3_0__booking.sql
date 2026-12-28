-- A temporary closure preserves the roster and all paid bookings.
CREATE TABLE IF NOT EXISTS clinic_closure (
 doctor_id int NOT NULL, visit_day date NOT NULL, suspended int NOT NULL,
 substitute_id int, reason varchar(80) NOT NULL, revision int NOT NULL,
 updated_at datetime NOT NULL, PRIMARY KEY (doctor_id,visit_day)
);

-- Only a timed offer holds a place. An unoffered request never changes capacity.
CREATE TABLE IF NOT EXISTS booking_wait (
 id bigint PRIMARY KEY AUTO_INCREMENT, patient_id bigint NOT NULL, doctor_id int NOT NULL,
 visit_day date NOT NULL, slot_code varchar(12) NOT NULL, wait_state varchar(16) NOT NULL,
 created_at datetime NOT NULL, expires_at datetime, updated_at datetime NOT NULL,
 INDEX idx_wait_slot(doctor_id,visit_day,wait_state,id),
 INDEX idx_wait_patient(patient_id,wait_state), INDEX idx_wait_timer(wait_state,expires_at)
);

-- Several credits can draw on the same original registration charge.
-- Full one-shot reversals still use expense_records.original_no.
CREATE TABLE IF NOT EXISTS registration_credit (
 refund_no varchar(36) PRIMARY KEY, source_no varchar(36) NOT NULL,
 INDEX idx_registration_source(source_no)
);
