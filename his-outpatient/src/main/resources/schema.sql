-- Adapted from ForestWords under Apache-2.0. Department and drug dictionaries
-- retained, other entities redesigned for a transactional outpatient workflow.
-- Idempotent bootstrap for a NEW dedicated schema. No destructive statements.
CREATE TABLE IF NOT EXISTS `department` (
  `id` int NOT NULL AUTO_INCREMENT COMMENT 'ID',
  `dept_code` varchar(64) DEFAULT NULL COMMENT '科室编码，如：SJNK',
  `dept_name` varchar(64) DEFAULT NULL COMMENT '科室名称，如：神经内科',
  `dept_type` varchar(64) DEFAULT NULL COMMENT '科室类型',
  `delmark` int DEFAULT '1' COMMENT '生效标记：1-正常，0-已删除',
  PRIMARY KEY (`id`)
);
CREATE TABLE IF NOT EXISTS `drug_info` (
  `id` int NOT NULL AUTO_INCREMENT COMMENT 'ID',
  `drug_code` varchar(255) DEFAULT NULL COMMENT '药品编码',
  `drug_name` varchar(255) DEFAULT NULL COMMENT '药品名称',
  `drug_format` varchar(255) DEFAULT NULL COMMENT '药品规格',
  `drug_unit` varchar(16) DEFAULT NULL COMMENT '包装单位',
  `manufacturer` varchar(255) DEFAULT NULL COMMENT '生产厂家',
  `drug_dosage` varchar(64) DEFAULT NULL COMMENT '药剂类型',
  `drug_type` varchar(64) DEFAULT NULL COMMENT '药品类型',
  `drug_price` decimal(8,2) DEFAULT NULL COMMENT '药品单价',
  `mnemonic_code` varchar(255) DEFAULT NULL COMMENT '拼音助记码',
  `creation_date` date DEFAULT NULL COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY idx_drug_code (`drug_code`)
);
CREATE TABLE IF NOT EXISTS employee (
  id int primary key, realname varchar(40) not null, department_id int not null,
  title varchar(30) not null, room varchar(50) not null, fee int not null
);
CREATE TABLE IF NOT EXISTS scheduling (
  id bigint primary key auto_increment, doctor_id int not null, visit_day date not null,
  quota int not null, unique (doctor_id, visit_day)
);
CREATE TABLE IF NOT EXISTS patient (
  id bigint primary key auto_increment, real_name varchar(30) not null, gender varchar(4) not null,
  age int not null, pin_digest varchar(80) not null, created_at datetime not null
);
CREATE TABLE IF NOT EXISTS register (
  id bigint primary key auto_increment, patient_id bigint not null, doctor_id int not null,
  visit_day date not null, queue_no int not null, visit_state varchar(20) not null,
  arrived_at datetime not null, called_at datetime, started_at datetime, ended_at datetime,
  updated_at datetime not null, unique(visit_day,queue_no),
  index idx_doctor_day (doctor_id,visit_day), index idx_patient (patient_id)
);
CREATE TABLE IF NOT EXISTS medical_record (
  register_id bigint primary key, complaint varchar(500) not null, history varchar(1000) not null,
  allergy varchar(250) not null, diagnosis varchar(500) not null, advice varchar(1000) not null,
  revision int not null, updated_at datetime not null, confirmed_at datetime
);
CREATE TABLE IF NOT EXISTS medical_technology (
  id int primary key, tech_name varchar(80) not null, tech_type varchar(12) not null,
  tech_price int not null, destination varchar(60) not null
);
CREATE TABLE IF NOT EXISTS care_order (
  id bigint primary key auto_increment, register_id bigint not null, kind varchar(12) not null,
  item_id int not null, item_name varchar(80) not null, quantity int not null, unit_price int not null,
  instruction varchar(160) not null, order_state varchar(20) not null, report varchar(1000),
  created_at datetime not null, updated_at datetime not null,
  index idx_visit_order (register_id,order_state), index idx_reservations (kind,order_state,item_id)
);
CREATE TABLE IF NOT EXISTS expense_records (
  id bigint primary key auto_increment, register_id bigint not null, order_id bigint not null,
  amount int not null, method varchar(20) not null, actor varchar(48) not null, created_at datetime not null,
  trade_no varchar(36) unique, pay_channel varchar(16) not null default 'LEGACY',
  pay_state varchar(16) not null default 'SUCCESS', gateway_no varchar(40) unique,
  original_no varchar(36) unique, request_key varchar(80) unique, active_order bigint unique,
  issued_at datetime, expires_at datetime, label varchar(128), reason varchar(160),
  index idx_revenue (created_at), index idx_charges (register_id),
  index idx_expiry (pay_state,expires_at), index idx_issued (issued_at)
);
CREATE TABLE IF NOT EXISTS drug_inventory (
  drug_id int primary key, quantity int not null, threshold_qty int not null, expiration_date date not null
);
CREATE TABLE IF NOT EXISTS drug_transaction (
  id bigint primary key auto_increment, drug_id int not null, order_id bigint,
  delta int not null, reason varchar(80) not null, actor varchar(48) not null, created_at datetime not null
);
CREATE TABLE IF NOT EXISTS audit_event (
  id bigint primary key auto_increment, register_id bigint, actor varchar(48) not null,
  activity varchar(150) not null, created_at datetime not null, index idx_log (register_id)
);
CREATE TABLE IF NOT EXISTS work_lock (
  id int primary key, initialized int not null
);
CREATE TABLE IF NOT EXISTS submission (
  request_key varchar(80) primary key, created_at datetime not null
);

-- 2.0. Staff identities are distinct from the clinical roster and patient credentials.
CREATE TABLE IF NOT EXISTS staff_account (
 staff_no varchar(24) primary key, display_name varchar(20) not null,
 role_code varchar(16) not null, unit_name varchar(40) not null,
 doctor_id int unique, secret_hash varchar(80) not null, enabled int not null,
 revision int not null default 1
);
CREATE TABLE IF NOT EXISTS identity_event (
 id bigint primary key auto_increment, actor varchar(48) not null, action_name varchar(120) not null,
 happened_at datetime not null
);
CREATE TABLE IF NOT EXISTS card_security (
 card_id bigint primary key, recovery_hash varchar(80) not null, revision int not null default 1
);
CREATE TABLE IF NOT EXISTS family_grant (
 owner_id bigint not null, member_id bigint not null, created_at datetime not null,
 primary key(owner_id, member_id)
);
CREATE TABLE IF NOT EXISTS service_guide (
 id int primary key auto_increment, title varchar(50) not null unique,
 keywords varchar(120) not null, body varchar(500) not null, enabled int not null
);
CREATE TABLE IF NOT EXISTS hospital_setting (
 setting_key varchar(30) primary key, setting_value varchar(240) not null
);
CREATE TABLE IF NOT EXISTS message_read (
 recipient varchar(60) primary key, last_event bigint not null
);

-- Paid appointments are kept separately from the legacy encounter and finance tables.
CREATE TABLE IF NOT EXISTS visit_booking (
 register_id bigint primary key, slot_code varchar(12) not null, channel_name varchar(12) not null,
 checked_in_at datetime(3), queue_rank int, skipped_count int not null default 0,
 registration_fee int not null, booking_revision int not null default 1
);

-- One payment decision may settle several item receipts. No aggregate receipt is posted.
CREATE TABLE IF NOT EXISTS payment_bundle (
 trade_no varchar(36) primary key, bundle_no varchar(36) not null, order_id bigint not null,
 unique (bundle_no,order_id), index idx_bundle_order (order_id)
);

-- Optional structured data on the same order. Earlier text-only orders remain readable.
CREATE TABLE IF NOT EXISTS order_document (
  order_id bigint primary key, payload text not null
);
