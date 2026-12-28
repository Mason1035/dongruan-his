-- A patient's statement is not an entry in the doctor's signed chart.
-- A change of appointment invalidates both the statement and the one-visit permission.
CREATE TABLE IF NOT EXISTS visit_intake (
 register_id BIGINT NOT NULL PRIMARY KEY,
 doctor_id INT NOT NULL,
 booking_revision INT NOT NULL,
 complaint VARCHAR(500) NOT NULL,
 history VARCHAR(1000) NOT NULL,
 allergy VARCHAR(300) NOT NULL,
 share_history INT NOT NULL DEFAULT 0,
 source VARCHAR(12) NOT NULL,
 revision INT NOT NULL,
 updated_at DATETIME(3) NOT NULL
);
