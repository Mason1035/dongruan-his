-- Archive the published note and the private draft separately.
CREATE TABLE IF NOT EXISTS clinical_note_version (
  register_id bigint not null, revision int not null, actor varchar(64) not null,
  complaint varchar(500) not null, history varchar(1000) not null, allergy varchar(250) not null,
  diagnosis varchar(500) not null, advice varchar(1000) not null, details text,
  updated_at datetime(3) not null, confirmed_at datetime(3),
  primary key (register_id,revision)
);
CREATE TABLE IF NOT EXISTS clinical_draft_detail (
  register_id bigint not null, owner_account varchar(24) not null, revision int not null,
  details text, primary key (register_id,owner_account)
);

-- Corrections are signed addenda. Never rewrite original observations or test values.
CREATE TABLE IF NOT EXISTS clinical_amendment (
  id bigint primary key auto_increment, register_id bigint not null, order_id bigint not null,
  kind varchar(12) not null, source_revision int not null, version_no int not null,
  original_excerpt varchar(1000) not null, reason varchar(300) not null, addition varchar(1000) not null,
  submitted_by varchar(24) not null, submitted_at datetime(3) not null,
  state varchar(12) not null, reviewed_by varchar(24), reviewed_at datetime(3), response varchar(300),
  index idx_amdment_state (state, submitted_at),
  index idx_amdment_visit (register_id, order_id, state)
);
CREATE TABLE IF NOT EXISTS clinical_followup (
  register_id bigint primary key, due_date date not null, plan_text varchar(500) not null,
  planned_at datetime(3) not null, planned_by varchar(24) not null, revision int not null,
  reply_text varchar(500), reply_at datetime(3), reply_from varchar(12),
  response_text varchar(500), response_at datetime(3), response_by varchar(24)
);

CREATE TABLE IF NOT EXISTS clinical_device (
  code varchar(20) primary key, display_name varchar(48) not null, room varchar(60) not null,
  minutes int not null, open_hour int not null, close_hour int not null, enabled int not null,
  revision int not null, briefing varchar(300) not null, service_id int not null
);
INSERT INTO clinical_device(code,display_name,room,minutes,open_hour,close_hour,enabled,revision,briefing,service_id)
VALUES ('IMG-A','综合检查设备 A','2F · 检查一区',20,0,24,1,1,'请带就诊凭证，检查准备请向检查区工作人员确认。',0),
       ('IMG-B','综合检查设备 B','2F · 检查二区',20,0,24,1,1,'请带就诊凭证，检查准备请向检查区工作人员确认。',0)
ON DUPLICATE KEY UPDATE code=code;
CREATE TABLE IF NOT EXISTS clinical_device_booking (
  order_id bigint primary key, patient_id bigint not null, device_code varchar(20) not null,
  device_name varchar(48) not null, room_name varchar(60) not null, starts_at datetime not null,
  ends_at datetime not null, checked_at datetime(3), called_at datetime(3), active int not null,
  briefing varchar(300) not null,
  index idx_exam_device(device_code,active,starts_at), index idx_exam_patient(patient_id,active,starts_at)
);
CREATE TABLE IF NOT EXISTS specimen_action (
  id bigint primary key auto_increment, order_id bigint not null, barcode varchar(20) not null,
  action_name varchar(20) not null, reason varchar(200) not null,
  recorded_by varchar(24) not null, recorded_at datetime(3) not null,
  index idx_specimen_order (order_id,id)
);
CREATE TABLE IF NOT EXISTS clinical_alert (
  order_id bigint primary key, register_id bigint not null, kind varchar(12) not null,
  message varchar(500) not null, issued_by varchar(24) not null, issued_at datetime(3) not null,
  received_by varchar(24), received_at datetime(3), handling varchar(500), closed_at datetime(3),
  index idx_clinical_alert(register_id,closed_at)
);
