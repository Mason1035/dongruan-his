-- Keep original order IDs and posted ledger entries. Historic records remain readable.
CREATE TABLE IF NOT EXISTS rx_step (
  order_id bigint primary key,
  rx_stage varchar(16) not null,
  replaces_id bigint unique,
  replaced_by_id bigint unique,
  resolution varchar(120),
  note_revision int,
  check (rx_stage in ('ISSUED','REVIEW','PREPARING','CHECKING','READY','DISPENSED','RETURNED',
                   'VOID','REFUNDED','REJECTED','REPLACED','CLOSED'))
);
CREATE TABLE IF NOT EXISTS rx_step_event (
  order_id bigint not null,
  stage varchar(16) not null,
  actor varchar(96) not null,
  recorded_at datetime(6) not null,
  primary key(order_id,stage)
);
CREATE TABLE IF NOT EXISTS drug_purchase_review (
  purchase_id bigint primary key,
  decision varchar(10) not null,
  reason varchar(80) not null,
  actor varchar(96) not null,
  reviewed_at datetime(6) not null,
  check (decision in ('APPROVED','DECLINED'))
);
CREATE TABLE IF NOT EXISTS drug_price_change (
  id bigint primary key auto_increment,
  drug_id int not null,
  old_fen int not null,
  new_fen int not null,
  reason varchar(80) not null,
  actor varchar(96) not null,
  created_at datetime(6) not null,
  index idx_price_drug (drug_id,id),
  check (new_fen between 1 and 999999)
);
