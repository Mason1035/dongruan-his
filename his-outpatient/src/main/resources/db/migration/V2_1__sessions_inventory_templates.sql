-- Version 2.1 extends a 2.0 installation. No additional physical foreign keys.
CREATE TABLE IF NOT EXISTS login_session (
  session_key char(64) primary key, portal varchar(16) not null, account_no varchar(24) not null,
  owner_id bigint, card_id bigint, auth_revision int not null, expires_second bigint not null,
  index idx_session_expiry (expires_second), index idx_delegate (owner_id,card_id)
);

CREATE TABLE IF NOT EXISTS drug_batch (
  id bigint primary key auto_increment, drug_id int not null, batch_code varchar(32) not null,
  expires_on date not null, quantity int not null,
  unique (drug_id, batch_code), index idx_drug_expiry (drug_id,expires_on,id),
  check(quantity >= 0)
);

-- The old inventory had a single expiry for each product. Preserve that total exactly.
INSERT INTO drug_batch(drug_id,batch_code,expires_on,quantity)
SELECT i.drug_id,'INITIAL',i.expiration_date,i.quantity FROM drug_inventory i
WHERE NOT EXISTS (SELECT 1 FROM drug_batch b WHERE b.drug_id=i.drug_id);

CREATE TABLE IF NOT EXISTS drug_batch_entry (
  id bigint primary key auto_increment, movement_id bigint not null, batch_id bigint not null,
  delta int not null, unique (movement_id,batch_id), index idx_batch_ledger (batch_id,movement_id)
);

CREATE TABLE IF NOT EXISTS clinical_template (
  id bigint primary key auto_increment, kind varchar(8) not null, title varchar(48) not null,
  payload text not null, enabled int not null, revision int not null default 1,
  updated_at datetime not null, unique (kind,title)
);
