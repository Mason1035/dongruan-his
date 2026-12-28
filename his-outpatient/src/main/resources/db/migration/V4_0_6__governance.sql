CREATE TABLE IF NOT EXISTS clinic_rule (
    rule_key varchar(48) PRIMARY KEY, rule_value int NOT NULL, revision int NOT NULL,
    updated_by varchar(24) NOT NULL, updated_at datetime(3) NOT NULL
);
CREATE TABLE IF NOT EXISTS staff_change (
    id bigint PRIMARY KEY AUTO_INCREMENT, staff_no varchar(24) NOT NULL,
    previous_role varchar(16), new_role_code varchar(16) NOT NULL, previous_doctor int, current_doctor int,
    previous_enabled int, current_enabled int NOT NULL, previous_unit varchar(40), current_unit varchar(40) NOT NULL,
    changed_by varchar(24) NOT NULL, changed_at datetime(3) NOT NULL, version_no int NOT NULL, reset_flag int NOT NULL,
    INDEX idx_staff_change(staff_no,id)
);
CREATE TABLE IF NOT EXISTS clinic_bulletin (
    id bigint PRIMARY KEY AUTO_INCREMENT, heading varchar(70) NOT NULL, body varchar(500) NOT NULL,
    audience varchar(16) NOT NULL, author varchar(24) NOT NULL, published_at datetime(3) NOT NULL,
    end_at datetime NOT NULL, withdrawn_at datetime, INDEX idx_notice_active(audience,end_at)
);
CREATE TABLE IF NOT EXISTS bulletin_read (
    bulletin_id bigint NOT NULL, recipient varchar(64) NOT NULL, read_at datetime(3) NOT NULL,
    PRIMARY KEY(bulletin_id,recipient)
);
