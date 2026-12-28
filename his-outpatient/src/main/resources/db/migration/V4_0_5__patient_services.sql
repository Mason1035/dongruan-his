CREATE TABLE IF NOT EXISTS preferred_doctor (
    patient_id bigint NOT NULL, doctor_id int NOT NULL, selected int NOT NULL, revision int NOT NULL,
    updated_at datetime(3) NOT NULL, PRIMARY KEY(patient_id,doctor_id)
);
CREATE TABLE IF NOT EXISTS visit_feedback (
    register_id bigint PRIMARY KEY, patient_id bigint NOT NULL, doctor_id int NOT NULL,
    score int NOT NULL, topic varchar(16) NOT NULL, submitted_at datetime(3) NOT NULL,
    INDEX idx_feedback_day (submitted_at), INDEX idx_feedback_card (patient_id)
);
CREATE TABLE IF NOT EXISTS doctor_profile (
    doctor_id int PRIMARY KEY, description varchar(300) NOT NULL, revision int NOT NULL,
    updated_at datetime(3) NOT NULL
);
