-- Only the in-memory local demo can enroll a simulated handset.
CREATE TABLE IF NOT EXISTS demo_phone (
  card_id bigint primary key, phone_key char(64) not null unique,
  masked_phone varchar(16) not null, binding_ref varchar(32) not null,
  handset_key char(64) not null
);

-- Neither a displayed card code nor the cashier's confirmation token is stored verbatim.
CREATE TABLE IF NOT EXISTS visit_card_pass (
  code_key char(64) primary key, card_id bigint not null,
  issuer_key char(64) unique, issuer_portal varchar(16),
  reader_key char(64), proof_key char(64) unique,
  expires_second bigint not null, completed int not null default 0,
  index idx_card_pass_expiry (expires_second),
  index idx_card_pass_reader (reader_key)
);
