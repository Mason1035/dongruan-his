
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

-- Run offline after a backup. v1.1 future walk-ins had no time slot or check-in record.
-- Do not invent a morning appointment. Keep their ticket, day and original receipt.
SET @hospital_today = DATE(UTC_TIMESTAMP() + INTERVAL 8 HOUR);
START TRANSACTION;
INSERT INTO visit_booking(register_id,slot_code,channel_name,registration_fee)
SELECT r.id,'WALK_IN','LEGACY', COALESCE(
   (SELECT MAX(e.amount) FROM expense_records e WHERE e.register_id=r.id
      AND e.order_id=0 AND e.amount>0 AND e.pay_state='SUCCESS'), d.fee)
FROM register r JOIN employee d ON d.id=r.doctor_id
LEFT JOIN visit_booking b ON b.register_id=r.id
WHERE r.visit_state='WAITING' AND r.visit_day>@hospital_today AND b.register_id IS NULL;
UPDATE register r JOIN visit_booking b ON b.register_id=r.id
SET r.visit_state='BOOKED'
WHERE r.visit_day>@hospital_today AND r.visit_state='WAITING'
  AND b.channel_name='LEGACY' AND b.checked_in_at IS NULL;
COMMIT;
