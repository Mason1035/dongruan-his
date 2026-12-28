-- Existing batches and movements stay intact. Historical supplier names are kept on purchases.
CREATE TABLE IF NOT EXISTS drug_supplier (
  id bigint primary key auto_increment, supplier_code varchar(24) not null unique,
  supplier_name varchar(64) not null unique, contact_name varchar(24) not null,
  phone varchar(30) not null, enabled int not null, revision int not null,
  updated_by varchar(48) not null, updated_at datetime not null, check (enabled in (0,1))
);

CREATE TABLE IF NOT EXISTS drug_purchase (
  id bigint primary key auto_increment, supplier_id bigint not null,
  supplier_code varchar(24) not null, supplier_name varchar(64) not null,
  delivery_no varchar(32) not null, purchase_state varchar(12) not null,
  remark varchar(96) not null, created_by varchar(48) not null, created_at datetime not null,
  finished_by varchar(48), finished_at datetime, cancel_reason varchar(80),
  unique (supplier_id,delivery_no), index idx_purchase_state (purchase_state,id),
  check (purchase_state in ('PENDING','RECEIVED','CANCELLED'))
);

CREATE TABLE IF NOT EXISTS drug_purchase_line (
  purchase_id bigint not null, line_no int not null, drug_id int not null,
  batch_code varchar(32) not null, expires_on date not null, quantity int not null,
  unit_cost_fen int not null, movement_id bigint unique,
  primary key (purchase_id,line_no), unique (purchase_id,drug_id,batch_code),
  check (quantity between 1 and 1000000), check (unit_cost_fen between 1 and 999999)
);

-- A count with no discrepancy is a signed observation, with no stock movement.
CREATE TABLE IF NOT EXISTS drug_stocktake (
  id bigint primary key auto_increment, drug_id int not null, batch_id bigint not null,
  book_qty int not null, counted_qty int not null, reason varchar(64) not null,
  actor varchar(48) not null, created_at datetime not null, movement_id bigint unique,
  index idx_stocktake_batch (batch_id,id),
  check (book_qty between 0 and 1000000), check (counted_qty between 0 and 1000000)
);
