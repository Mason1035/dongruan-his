-- A null morning quota keeps the previous all-day pool. Each edit has a monotonic version.
CREATE TABLE IF NOT EXISTS schedule_shift (
  doctor_id int not null, visit_day date not null, morning_quota int,
  revision int not null default 1, primary key(doctor_id,visit_day)
);

-- A walk-in can originate from a different day via rescheduling.
-- Remember when it became a walk-in without modifying the original registration timestamp.
CREATE TABLE IF NOT EXISTS walk_in_shift (
  register_id bigint primary key, morning int not null
);
