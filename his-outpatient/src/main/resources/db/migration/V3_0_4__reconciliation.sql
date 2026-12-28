-- A reconciliation is a point-in-time sign-off, not a lock on later settlements.
CREATE TABLE IF NOT EXISTS cash_reconciliation (
  id bigint primary key auto_increment, cash_day date not null,
  scope_key varchar(64) not null, staff_no varchar(64) not null, actor varchar(96) not null,
  request_key varchar(80) not null, previous_id bigint not null,
  ledger_ids mediumtext not null, line_count int not null, payment_count int not null, refund_count int not null,
  paid_fen bigint not null, refunded_fen bigint not null, cash_fen bigint not null, counted_fen bigint not null,
  note varchar(160) not null, saved_at datetime not null,
  unique(staff_no,request_key), unique(cash_day,scope_key,previous_id),
  index idx_cash_day(cash_day,scope_key,id)
);
