-- Keep the original IDs for completed visits, order snapshots and financial history.
-- A missing row means active at revision zero. Restoring a record retains its version.
CREATE TABLE IF NOT EXISTS directory_state (
  item_type varchar(12) not null, item_id int not null, archived int not null,
  revision int not null, primary key (item_type, item_id)
);
