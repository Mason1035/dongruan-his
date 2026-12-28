-- A cleared draft retains only a revision fence so an old tab cannot bring it back.
CREATE TABLE IF NOT EXISTS visit_note_draft (
  register_id bigint not null, owner_account varchar(24) not null,
  revision int not null, base_revision int not null, updated_at datetime(3) not null,
  complaint varchar(500), history varchar(1000), allergy varchar(250), diagnosis varchar(500), advice varchar(1000),
  primary key (register_id, owner_account)
);

-- Personal combinations never contain a visit, patient, signature, amount or payment state.
CREATE TABLE IF NOT EXISTS rx_favorite (
  id bigint primary key auto_increment, owner_account varchar(24) not null,
  title varchar(48) not null, payload text not null, revision int not null,
  updated_at datetime(3) not null, unique (owner_account, title)
);

-- One optional workflow per paid service order. No draft result goes in care_order or order_document.
CREATE TABLE IF NOT EXISTS clinical_task (
  order_id bigint primary key, stage varchar(16) not null, revision int not null,
  appointment_at datetime, barcode varchar(20) unique, sample_type varchar(24),
  started_at datetime(3) not null, started_by varchar(48) not null,
  recorded_at datetime(3), recorded_by varchar(48), author_account varchar(24),
  draft_text varchar(1000), image_code varchar(24), return_reason varchar(160),
  reviewer varchar(48), updated_at datetime(3) not null
);
