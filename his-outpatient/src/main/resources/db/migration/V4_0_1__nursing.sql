-- All observations are append-only. A return to the same consultation never creates a billable visit.
CREATE TABLE IF NOT EXISTS nurse_observation (
  register_id BIGINT NOT NULL, revision INT NOT NULL, doctor_id INT NOT NULL,
  temperature DECIMAL(4,1), systolic INT, diastolic INT, pulse INT, oxygen INT,
  destination VARCHAR(80) NOT NULL, concern VARCHAR(240) NOT NULL, author VARCHAR(100) NOT NULL,
  recorded_at DATETIME NOT NULL, acknowledged_by VARCHAR(100), acknowledged_at DATETIME,
  PRIMARY KEY (register_id, revision)
);
CREATE TABLE IF NOT EXISTS nurse_order (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, register_id BIGINT NOT NULL, content VARCHAR(260) NOT NULL,
  state_code VARCHAR(20) NOT NULL, creator VARCHAR(100) NOT NULL, created_at DATETIME NOT NULL,
  executor VARCHAR(100), completed_at DATETIME, outcome VARCHAR(260), revision INT NOT NULL,
  INDEX idx_nurse_visit(register_id,state_code)
);
CREATE TABLE IF NOT EXISTS return_queue (
  register_id BIGINT NOT NULL PRIMARY KEY, service_day DATE NOT NULL, doctor_id INT NOT NULL,
  display_no INT NOT NULL, cycle_id BIGINT NOT NULL, revision INT NOT NULL, queue_state VARCHAR(16) NOT NULL,
  rank_no INT NOT NULL, joined_at DATETIME NOT NULL, called_at DATETIME, handled_at DATETIME,
  INDEX idx_return_desk(doctor_id,service_day,queue_state,rank_no)
);
