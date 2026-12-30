SET NAMES utf8mb4;
-- schema.sql
-- Adapted from ForestWords under Apache-2.0. Department and drug dictionaries
-- retained, other entities redesigned for a transactional outpatient workflow.
-- Idempotent bootstrap for a NEW dedicated schema. No destructive statements.
CREATE TABLE IF NOT EXISTS `department` (
  `id` int NOT NULL AUTO_INCREMENT COMMENT 'ID',
  `dept_code` varchar(64) DEFAULT NULL COMMENT '科室编码，如：SJNK',
  `dept_name` varchar(64) DEFAULT NULL COMMENT '科室名称，如：神经内科',
  `dept_type` varchar(64) DEFAULT NULL COMMENT '科室类型',
  `delmark` int DEFAULT '1' COMMENT '生效标记：1-正常，0-已删除',
  PRIMARY KEY (`id`)
);
CREATE TABLE IF NOT EXISTS `drug_info` (
  `id` int NOT NULL AUTO_INCREMENT COMMENT 'ID',
  `drug_code` varchar(255) DEFAULT NULL COMMENT '药品编码',
  `drug_name` varchar(255) DEFAULT NULL COMMENT '药品名称',
  `drug_format` varchar(255) DEFAULT NULL COMMENT '药品规格',
  `drug_unit` varchar(16) DEFAULT NULL COMMENT '包装单位',
  `manufacturer` varchar(255) DEFAULT NULL COMMENT '生产厂家',
  `drug_dosage` varchar(64) DEFAULT NULL COMMENT '药剂类型',
  `drug_type` varchar(64) DEFAULT NULL COMMENT '药品类型',
  `drug_price` decimal(8,2) DEFAULT NULL COMMENT '药品单价',
  `mnemonic_code` varchar(255) DEFAULT NULL COMMENT '拼音助记码',
  `creation_date` date DEFAULT NULL COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY idx_drug_code (`drug_code`)
);
CREATE TABLE IF NOT EXISTS employee (
  id int primary key, realname varchar(40) not null, department_id int not null,
  title varchar(30) not null, room varchar(50) not null, fee int not null
);
CREATE TABLE IF NOT EXISTS scheduling (
  id bigint primary key auto_increment, doctor_id int not null, visit_day date not null,
  quota int not null, unique (doctor_id, visit_day)
);
CREATE TABLE IF NOT EXISTS patient (
  id bigint primary key auto_increment, real_name varchar(30) not null, gender varchar(4) not null,
  age int not null, pin_digest varchar(80) not null, created_at datetime not null
);
CREATE TABLE IF NOT EXISTS register (
  id bigint primary key auto_increment, patient_id bigint not null, doctor_id int not null,
  visit_day date not null, queue_no int not null, visit_state varchar(20) not null,
  arrived_at datetime not null, called_at datetime, started_at datetime, ended_at datetime,
  updated_at datetime not null, unique(visit_day,queue_no),
  index idx_doctor_day (doctor_id,visit_day), index idx_patient (patient_id)
);
CREATE TABLE IF NOT EXISTS medical_record (
  register_id bigint primary key, complaint varchar(500) not null, history varchar(1000) not null,
  allergy varchar(250) not null, diagnosis varchar(500) not null, advice varchar(1000) not null,
  revision int not null, updated_at datetime not null, confirmed_at datetime
);
CREATE TABLE IF NOT EXISTS medical_technology (
  id int primary key, tech_name varchar(80) not null, tech_type varchar(12) not null,
  tech_price int not null, destination varchar(60) not null
);
CREATE TABLE IF NOT EXISTS care_order (
  id bigint primary key auto_increment, register_id bigint not null, kind varchar(12) not null,
  item_id int not null, item_name varchar(80) not null, quantity int not null, unit_price int not null,
  instruction varchar(160) not null, order_state varchar(20) not null, report varchar(1000),
  created_at datetime not null, updated_at datetime not null,
  index idx_visit_order (register_id,order_state), index idx_reservations (kind,order_state,item_id)
);
CREATE TABLE IF NOT EXISTS expense_records (
  id bigint primary key auto_increment, register_id bigint not null, order_id bigint not null,
  amount int not null, method varchar(20) not null, actor varchar(48) not null, created_at datetime not null,
  trade_no varchar(36) unique, pay_channel varchar(16) not null default 'LEGACY',
  pay_state varchar(16) not null default 'SUCCESS', gateway_no varchar(40) unique,
  original_no varchar(36) unique, request_key varchar(80) unique, active_order bigint unique,
  issued_at datetime, expires_at datetime, label varchar(128), reason varchar(160),
  index idx_revenue (created_at), index idx_charges (register_id),
  index idx_expiry (pay_state,expires_at), index idx_issued (issued_at)
);
CREATE TABLE IF NOT EXISTS drug_inventory (
  drug_id int primary key, quantity int not null, threshold_qty int not null, expiration_date date not null
);
CREATE TABLE IF NOT EXISTS drug_transaction (
  id bigint primary key auto_increment, drug_id int not null, order_id bigint,
  delta int not null, reason varchar(80) not null, actor varchar(48) not null, created_at datetime not null
);
CREATE TABLE IF NOT EXISTS audit_event (
  id bigint primary key auto_increment, register_id bigint, actor varchar(48) not null,
  activity varchar(150) not null, created_at datetime not null, index idx_log (register_id)
);
CREATE TABLE IF NOT EXISTS work_lock (
  id int primary key, initialized int not null
);
CREATE TABLE IF NOT EXISTS submission (
  request_key varchar(80) primary key, created_at datetime not null
);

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


-- db/migration/V2_1__sessions_inventory_templates.sql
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


-- db/migration/V2_1_1__shift_quotas.sql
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


-- db/migration/V2_1_2__directory_state.sql
-- Keep the original IDs for completed visits, order snapshots and financial history.
-- A missing row means active at revision zero. Restoring a record retains its version.
CREATE TABLE IF NOT EXISTS directory_state (
  item_type varchar(12) not null, item_id int not null, archived int not null,
  revision int not null, primary key (item_type, item_id)
);


-- db/migration/V3_0__booking.sql
-- A temporary closure preserves the roster and all paid bookings.
CREATE TABLE IF NOT EXISTS clinic_closure (
 doctor_id int NOT NULL, visit_day date NOT NULL, suspended int NOT NULL,
 substitute_id int, reason varchar(80) NOT NULL, revision int NOT NULL,
 updated_at datetime NOT NULL, PRIMARY KEY (doctor_id,visit_day)
);

-- Only a timed offer holds a place. An unoffered request never changes capacity.
CREATE TABLE IF NOT EXISTS booking_wait (
 id bigint PRIMARY KEY AUTO_INCREMENT, patient_id bigint NOT NULL, doctor_id int NOT NULL,
 visit_day date NOT NULL, slot_code varchar(12) NOT NULL, wait_state varchar(16) NOT NULL,
 created_at datetime NOT NULL, expires_at datetime, updated_at datetime NOT NULL,
 INDEX idx_wait_slot(doctor_id,visit_day,wait_state,id),
 INDEX idx_wait_patient(patient_id,wait_state), INDEX idx_wait_timer(wait_state,expires_at)
);

-- Several credits can draw on the same original registration charge.
-- Full one-shot reversals still use expense_records.original_no.
CREATE TABLE IF NOT EXISTS registration_credit (
 refund_no varchar(36) PRIMARY KEY, source_no varchar(36) NOT NULL,
 INDEX idx_registration_source(source_no)
);


-- db/migration/V3_0_1__card.sql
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


-- db/migration/V3_0_2__clinical.sql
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


-- db/migration/V3_0_3__supply.sql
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


-- db/migration/V3_0_4__reconciliation.sql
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


-- db/migration/V3_0_5__assistant.sql
-- Application writes the single settings row with a revision check. The master key stays off the database.
CREATE TABLE IF NOT EXISTS assistant_profile (
  id int primary key, enabled int not null, model_id varchar(64) not null, top_k int not null,
  key_source varchar(16) not null, key_cipher varchar(512), revision int not null,
  updated_at datetime
);
INSERT INTO assistant_profile(id,enabled,model_id,top_k,key_source,revision)
 SELECT 1,0,'deepseek-flash',3,'SERVER',0 WHERE NOT EXISTS (SELECT 1 FROM assistant_profile WHERE id=1);

-- The existing service_guide remains local-only. A separate publication decision is required for RAG documents.
CREATE TABLE IF NOT EXISTS rag_document (
  id bigint primary key auto_increment, title varchar(60) not null unique,
  keywords varchar(160) not null, body text not null, published int not null,
  allow_model int not null, revision int not null, updated_at datetime not null
);
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '查找部分出齐的报告','部分出齐 只出了一份 报告复核 报告没出 同名报告',
 '打开患者端的「查报告」，先核对就诊人和就诊日期。只出了一份时，可先打开已发布的那一项。采样和复核中的项目仍要等候。
同名报告可按项目编号、时间或条码区分。需要的报告都出齐后，尚在诊的患者可按原就诊号回诊，无需再挂号。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='查找部分出齐的报告');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '核对本次实付','本次实付 合并单明细 费用核对 退款流水 收费明细',
 '在就诊详情的「本次费用」里核对已支付、已退款和本次实付。展开合并支付可以逐项核对金额。
已全额退款和没有收费记录含义不同。若发现退款与原收款无法对应，请持就诊凭证到收费窗口核对。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='核对本次实付');


-- db/migration/V3_0_6__patient_guides.sql
-- 仅首次添加患者办事指引。保留同名既有文章、下架状态与逐篇外发授权。
-- 每篇独立成段，避免单独命中半句操作条件。默认不发送给模型。

-- 就诊前
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '第一次来门诊','第一次来 第一次看病 第一次就诊 第一次挂号 就医流程 就诊流程 从挂号到取药 看病顺序 先做什么 从哪里开始 看病怎么走流程 全部流程',
 '第一次来，先在患者端建卡或登录，选科室、医生和时段，模拟付款后核对就诊凭证。到院报到，等叫号再进诊室。医生开了检查或检验，就先缴费、按项目地点办理，等结果齐了再回原诊室。开了处方再缴药费，到一楼门诊药房取药。没有开单的步骤可以跳过。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='第一次来门诊');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '建卡与找回账号','没有卡 没有就诊卡 没卡 建卡 自助建卡 注册 开卡 办卡 没有账号 卡号忘了 忘记卡号 忘了卡号 卡丢了 取卡码',
 '还没有就诊卡，在患者登录页点「自助建卡」，用虚构资料完成实训，单独保存卡号和一次性恢复码。窗口办卡可用卡号和取卡码登录。已有卡但忘了卡号或遗失取卡码，请到挂号窗口核对，避免重复建卡。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='建卡与找回账号');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '密码与家庭授权','忘记密码 忘了密码 密码忘了 密码丢了 重置密码 找回密码 改密码 修改密码 恢复码 账号安全',
 '忘记密码可在患者登录页点「忘记密码」，按提示用卡号和恢复码办理。没有恢复码请联系挂号窗口。修改密码后保存新恢复码并重新登录，原家庭授权会失效。请勿在问答中输入任何密码或恢复码。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='密码与家庭授权');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '为家人切卡和撤销授权','给孩子挂号 帮妈妈挂号 帮爸爸挂号 给老人挂号 切错卡 换卡 切回本人 代办切卡 撤销授权 解除授权 代缴 代付 授权失效 不是我的 切换家人',
 '请先核对首页的就诊人和卡号。家人用自己的卡在「我的」生成授权码，你在「我的」添加家人后点「切换就诊人」。挂号、付款前再确认一次。要撤销授权，先切回本人，在「我的」找到对应关系后解除。请勿共用登录密码。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='为家人切卡和撤销授权');

-- 预约
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '选医生和分时号','怎么挂号 如何挂号 怎样挂号 怎么预约 怎样预约 预约流程 网上挂号 手机挂号 挂普通号 预约步骤 挂号步骤 选时段 分时段 分时号 选医生 约几天 预约几天',
 '在首页点「预约挂号」，可按科室或医生搜索，选今天起七天内有余号的日期与时段。核对就诊人、科室、医生、时间和挂号费，再到模拟收银台付款。如果只选了时段还没付款，号源尚未锁定。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='选医生和分时号');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '没号时怎样候补','没号 没有号 挂不上 挂不到 没抢到 号满了 约满 号源已满 没有余号 约不到 怎么候补 加入候补 候补收费',
 '可以换时段、日期或同科医生。想等原时段，可点已满且提供候补的时段，核对就诊人后确认候补。排队不收费，也不代表挂号成功。到首页或「消息」看进度，收到名额后还需在期限内完成付款。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='没号时怎样候补');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '候补有号后的操作','候补有号 候补成功 候补通知 候补到了 候补过期 候补超时 取消候补 保留多久 候补缴费 候补能等多久 候补付款',
 '收到名额通知后，在首页或「消息」核对就诊人和时段，按页面倒计时及时模拟付款。名额最多保留 10 分钟，最晚到该时段开始。超时或取消会顺延给下一人，不会自动扣款。付款后请确认已有就诊凭证。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='候补有号后的操作');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '确认挂号是否成功','挂上了吗 挂号成功了吗 挂号成功没 挂到号 挂好了吗 预约成功了吗 挂没挂上 挂号记录 我的预约 就诊凭证 凭证在哪 挂号单 预约单 在哪里看号 找不到预约',
 '在患者首页核对就诊人、日期、医生、时段和就诊凭证，也可到「就诊档案」查看。只有选了号源或生成待付款单，还没有挂号成功。若付款结果不明确，先在收银台查询，别反复提交。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='确认挂号是否成功');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '改约补差与退差','改约补差 退差价 补差价 改约失败 改约没成功 原来的号 原预约 贵了 便宜了 换个医生 换个时间 换一天 改到明天',
 '未报到的预约可在首页点「改约时间」，选新日期、时段或同科医生。新号更贵需补差价，便宜则按原模拟渠道退差。改约成功前原号保留。付款不确定先查询，成功后核对新凭证并更新日历提醒。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='改约补差与退差');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '医生停诊后转约','医生不来了 医生停诊 停诊了 停诊后 停诊怎么办 医生请假 临时取消出诊 停诊转约 原号怎么办',
 '打开首页受影响的预约，先核对医生和日期。尚未接诊可按页面提示转约同科其他医生、改天或全额退号。请等新预约成功后再按新时间到院。已接诊请联系原诊室。停诊未恢复且当日结束仍未接诊的预约会自动退号退款。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='医生停诊后转约');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '退号后核对退款','不想去了 去不了 不去了 退挂号费 挂号费退 退号退款 退号后 退号后钱退 退号后的钱 取消后退 退号的钱 退预约 取消了预约 退号多久到账',
 '当日或未来的预约尚未接诊时，可在首页找到对应凭证点「退号」，核对后确认。成功后在就诊详情「本次费用」核对退款，按原模拟支付渠道退回，补过差价的可能有多笔退款。已接诊或已过就诊日，请向挂号窗口核实。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='退号后核对退款');

-- 缴费
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '模拟收银台付款','怎么付款 怎么支付 怎么交费 怎么交钱 怎么缴费 怎么付钱 怎样付款 支付方式 扫不了码 微信支付 支付宝 模拟付款 模拟支付 挂号缴费 挂号费怎么付 真的扣钱 真扣钱 真钱',
 '先核对就诊人、项目和金额，再选模拟微信或支付宝。生成支付单后，在本页点「模拟付款成功」，也可用模拟付款页。看到成功再返回首页。实训不会真实扣款，也不需要银行卡、付款密码或真实转账。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='模拟收银台付款');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '付款结果不确定','扣款了 已扣款 扣款 钱扣了 交过钱 付过钱 已经交了 付过费 交过费 付了没 付过了 已经付过 付了钱 付完款没 支付后没 付款后没 钱付了 付了两次 重复付款 重复缴费 重复支付 支付中 一直转圈 支付状态 付款成功但 付款成功没 缴费没 付了没显示',
 '先不要再付。在原收银台点「查询」或「重新查询」。挂号请核对首页就诊凭证，项目缴费请到就诊详情看「本次费用」。状态仍不一致，请带就诊凭证到收费窗口核对支付记录，确认上一笔未成功再重试。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='付款结果不确定');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '支付失败与重新选单','支付失败 付款失败 模拟失败 支付超时 付款超时 付款码过期 支付单过期 订单过期 取消支付 支付取消 付款取消 付款没成功 支付没成功 支付单多久',
 '模拟支付单有效期 5 分钟。先查原单，明确失败、取消或超时且没有成功记录后，挂号请重新查余号，医技或处方请从「门诊缴费」重新选待缴项目。若改约失败，先核对原预约。不要同时开多张付款单。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='支付失败与重新选单');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '医生开单后缴费','开单了 医生开单 开了单 开完单 开好单 开了检查 开了化验 缴检查费 交检查费 检查缴费 检验缴费 医嘱缴费 门诊缴费 检查单怎么交费 交钱在哪 缴费入口 待缴费 检查怎么收费',
 '到首页「门诊缴费」查看待缴项目，先核对就诊人、医生、项目和金额。可单项缴费，也可合并同一次就诊的多项费用。付款成功后回首页看每项的地点和进度。交了挂号费不等于交了检查费或药费。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='医生开单后缴费');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '合并付款的范围','一起付款 一起缴费 一起付 一起交 一次付 一次交 打包付 合并付款 合并支付 一起结算 分开付 不能合并 合并不了 多项缴费 分别缴费',
 '同一就诊人的同一次就诊，有多项待缴时可点「合并缴费」，勾选需要办理的项目后核对总额。不同就诊、不同卡和已付项目不可混交。成功后可在「本次费用」展开合并单逐项核对。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='合并付款的范围');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '已付款项目如何退费','检查退费 检验退费 检查没做 检验没做 项目没做 不做了 不想检查 检查取消 取消检查 申请退费 项目退费 没做检查 还没做 退检查费 没有做检查 医嘱退费',
 '先带就诊凭证到挂号收费窗口，说明要取消的具体项目。已付且仍允许退费的未执行项目，由窗口核对后办理。已完成的检查、检验或处置不能直接退费。退费后看「本次费用」，无需再去办理已退项目。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='已付款项目如何退费');

-- 到院候诊
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '到院报到的时段','我到了 到医院了 已经到了 我到医院 到了医院 到了干嘛 去哪报到 何时报到 报到时间 几点报到 报到窗口 什么时候报到 什么时候签到 怎么签到 提前多久 提前多长时间 现场号',
 '到院当天先打开首页，找到当天的就诊凭证，点「我已到院，报到」并确认。分时号从时段开始前 30 分钟开放，至时段结束后 30 分钟前可办，例如 08:00–08:30 的号请在 07:30 到 09:00 之前报到。现场号看页面提示。已在候诊就不用再点。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='到院报到的时段');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '错过报到时间','不能报到 不能签到 报到不了 报不了到 无法报到 报到按钮 不能点 灰色按钮 提早到了 来早了 来晚了 晚到了 迟到了 过了报到时间 补报到 超过时间 报到过期',
 '先核对日期、时段和网络。还没开放就等页面显示的报到时间，临时停诊请按提示改约或退号。当天已过自助时段，带就诊凭证到一楼挂号窗口询问补报到。已过就诊日请先联系窗口核对，别重复付费。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='错过报到时间');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '排在队首还要等吗','前方 排第几 排队进度 排队人数 还要等 等多久 还有几人 还有几个人 还有多少人 多少号 排到我 排在队首 什么时候叫我 候诊号 候诊进度 几个人在等',
 '报到成功后，在首页就诊凭证旁看候诊号、诊室和前方人数。显示 0 人表示排在队首，仍要等医生叫号。人数待更新不等于没人排队。不同诊室分开排队，无法按人数准确推算分钟数，请在诊室附近等候。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='排在队首还要等吗');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '叫到我后去哪里','叫我了 叫到我 叫到号 叫到了 轮到我 正在叫号 已叫号 请到诊室 进诊室 进哪个诊室 接诊流程',
 '请先对照首页的就诊凭证、医生和诊室。叫到你的号码后，到对应诊室出示凭证，医生接诊后再看本次医嘱。房间号没显示或现场信息不一致，请看候诊大屏并向导诊台核实，别按其他人的号码进诊室。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='叫到我后去哪里');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '错过叫号后的重排','错过叫号 错过了叫号 没听见叫号 没听到叫号 过号了 已过号 过号后 过号要 过号重排 过号已重排 叫过了 重新排队 没赶上叫号',
 '先回原诊室附近，查看首页候诊状态。医生确认过号后，原号码会排到本诊室队尾，等再次叫号即可。过号和退号不同，不用重新挂号或再交挂号费。若状态不明，到诊台核对。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='错过叫号后的重排');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '断网时怎样核对进度','断网 掉线 没网 离线 重新同步 刷新不出来 网络不好 叫号不更新 没有更新 没收到通知 页面不动',
 '网络中断或正在同步时，旧的叫号、余号和付款状态可能已经变化。候诊请留意现场大屏，恢复连接后回首页核对就诊人和最新状态。付款不确定先查原单，别连续提交。仍异常请找对应窗口核对。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='断网时怎样核对进度');

-- 接诊与医技
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '医生接诊后看哪里','医生接诊 接诊了 接诊后 刚看完医生 医生看完 看完医生 看完病 医嘱在哪 找不到医嘱 没有医嘱 没看到单子 就医清单',
 '医生接诊后，回首页看本次就医清单。医生开单后，先核对待缴项目，付款后按各项地点办理。没有新项目时请先向接诊医生确认是否还要等待。不要把其他日期或家人的旧申请当成这次的医嘱。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='医生接诊后看哪里');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '检查和检验分开办理','检查和检验 检查检验 医技流程 做检查的流程 做完检查去哪里 检查费交了 检验费交了 交完钱去哪里 交完检查费 付完检查费 交完费去哪 缴费后去哪 检查先后 先检查 先抽血 多个检查',
 '请在本次就医清单逐项核对地点。检查、检验、处置是分开的，付过一项不代表其余项目已付。已缴费的按地点分别办理，未缴的先到「门诊缴费」。有先后顺序或准备要求，请按医生和执行科室的说明安排。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='检查和检验分开办理');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '检查登记与影像复核','检查流程 影像检查 拍片流程 做完检查了 做完检查后 检查做完 检查报告没出 检查待审核 报告审核中 待审核 影像报告 双人复核 正在复核',
 '缴费后按项目指引到检查区，出示就诊凭证。检查完成后，部分报告还要由另一名工作人员复核。「待审核」时请等待正式发布，不用重复缴费。可在「查报告」核对进度。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='检查登记与影像复核');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '检验条码与采样','验血流程 抽血流程 检验流程 抽血怎么 化验流程 待采样 条码已生成 标本条码 采样条码 检验条码 还没采样 去采样',
 '检验费付清后按项目指引到检验区，出示凭证并配合核对条码和项目。显示「待采样」说明还要到现场采样。采样完成后看「查报告」里的进度。是否需要空腹等准备，请先问开单医生或检验窗口。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='检验条码与采样');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '已采样还没出结果','已经抽血 抽完血 抽了血 抽好血 血抽完 采样后 已采样 已采集 标本已采 采完了 采完样 还没出结果 化验结果没出 已经采样 检验中 多久出结果',
 '「已采样」表示标本已采集，检验结果还没正式发布。请在「查报告」核对本次项目，按现场告知的时间查看，不必重复采样或缴费。若超过现场告知的时间仍无更新，请带凭证向检验窗口核实。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='已采样还没出结果');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '处置签到与完成','处置签到 处置流程 处置怎么做 处置已签到 做处置 已签到 换药签到 处置完成 处置没有报告 处置没报告 做完处置',
 '先缴费，再按清单指引到处置区，由工作人员确认签到。签到后仍需等待现场执行。处置完成后有的项目只有完成记录，没有单独报告，可在就诊详情查看。仍在诊且所需项目都完成时，按提示回原诊室。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='处置签到与完成');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '检查报告被退回复核','复核退回 审核退回 报告退回 报告被退回 退回修改 复核未通过 报告驳回 退回重做 检查被退回',
 '检查报告复核退回时，由检查科室修改后重新提交。它不是正式结果，也不表示你退号或需要再次交费。先看「查报告」进度，如需补做请以科室通知为准，别自行重复开单。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='检查报告被退回复核');

-- 报告与回诊
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '查到已发布报告','怎么看报告 怎么查报告 查化验单 看化验单 查检验结果 看检查结果 报告在哪 报告入口 查结果 结果在哪 报告单 报告打印 打印报告 下载报告 保存报告',
 '首页点「查报告」，或打开「就诊档案」里的「报告」。核对当前就诊人和日期，点开已发布的项目看详情。需要纸质版时，可在详情点「打印报告」或「下载报告 PDF」。仍在采样、复核中的项目只能查看进度。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='查到已发布报告');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '同名报告如何区分','同名报告 两份报告 两个一样 同一项目 两次检验 报告对不上 找错报告 哪一份报告 两张化验单',
 '先核对当前就诊人，再按就诊日期和医生找到对应记录。同一天同名的项目按项目编号、时间或标本条码区分，点目标项目查看对应详情。发现信息不一致，请停止使用该结果并联系出具科室核对。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='同名报告如何区分');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '报告不全时先做什么','报告没出齐 报告没有出齐 报告不全 报告还没出 只出了一项 只出了一张 少一份报告 还差一项 只有一份 结果没出齐 报告没出来 部分报告 报告怎么还没',
 '到「查报告」逐项看进度。只出了部分结果时，先核对其余项目是否待缴、待采样或正在复核。未办的项目按指引办理，等待中的不用再付钱。所需结果齐了且仍在诊，再按提示回原诊室。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='报告不全时先做什么');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '结果齐了怎样回诊','回诊 报告齐了 结果出来后 报告都出来 报告出来 检查完还要 检验完还要 看结果要挂 看结果要再挂 报告出来后 报告出来了 报告出齐 检查都做完 检查完了 检查完怎么办 检查之后怎么办 结果出来了 报告都出了 看完报告 回去找医生',
 '先看首页本次就诊状态。仍在诊、需要的检查检验和处置都已完成，按清单提示带原就诊凭证回原诊室，医生可以查看结果，无需重复挂号。只出了一部分时先核对剩下项目。已经结诊或另一天复诊，请先向诊台确认安排。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='结果齐了怎样回诊');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '找不到历史报告','以前的报告 历史报告 旧报告 查不到报告 找不到报告 报告不见了 报告怎么没有 空白报告 已完成没报告',
 '请先检查当前就诊卡和就诊日期，在「就诊档案」的「报告」里切到全部项目。未发布、作废、退费的项目没有可读的正式报告，部分处置只有完成记录。若科室已告知发布却仍找不到，带就诊凭证联系原科室核对。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='找不到历史报告');

-- 处方、药房与结诊
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '医生开处方以后','开处方后 医生开了处方 开完处方 开了处方 开好药 开了药 开药后 开完药 开完方 处方缴费 怎么付药费 药费怎么交 缴药费 交药费 药费没付 处方未付',
 '医生开了处方，先到「就诊档案」选「处方」，核对就诊人、日期和项目。仍待缴费时，到「门诊缴费」核对金额后模拟付款。已付且待取时再去一楼门诊药房。若显示审方驳回，先联系原诊室，不要再付原单。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='医生开处方以后');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '在哪里查看电子处方','处方在哪 看处方 查看处方 电子处方 处方单 处方明细 查处方 处方下载 打印处方 处方记录 看药单 药品清单 用法在哪里 用法在哪 用药说明在哪 找不到处方',
 '从「就诊档案」选「处方」，按日期和医生打开对应就诊的「报告与处方」。查看已记录的用法、单次用量、频次和天数，还可下载处方 PDF 或打印。找不到时先核对是否切错卡，再找开方医生确认。具体用药请咨询医生或药师。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='在哪里查看电子处方');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '药费已付去哪里领取','待取药 处方待取 等发药 待发药 药费交了 药费已付 药费付了 交完药费 付完药费 药房领药 领药 取药带什么 拿药带什么 取药流程 取药凭证 怎么拿药 去哪拿药 怎么取药',
 '处方显示已缴费、待取药时，带就诊凭证到一楼门诊药房，出示给药师核对。等药师审核并发药，再核对药品名称和数量。若仍待缴费，先核对原付款结果。已发药、已退药或审方驳回的项目请勿重复领取。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='药费已付去哪里领取');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '药师驳回了处方','审方驳回 处方驳回 处方被退 处方退回 药房退回 药师驳回 药房驳回 处方被拒 审方没过 审方不通过 处方被驳 处方审核失败 驳回退款',
 '先不要取药或重复付款。在本次就诊详情看药师写的驳回原因，原处方已退款，可在「本次费用」核对。仍在诊时，带原凭证回原诊室找医生处理，无需重新挂号。医生另开处方后，只核对新单。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='药师驳回了处方');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '发药后核对品种和数量','已发药 已取药 药拿到了 取完药 取完了药 已经取药 拿完药 发完药 取到药了 拿到药 药少了 药不对 拿错药 数量不对 没拿到药 还没拿到药 没取到药 药房说发了',
 '领到药后，对照本次处方核对就诊人、药品名称和数量。系统显示已发药但尚未领取，或实物和记录不符，请保留凭证，当场找药师核对，别重复付款或再次领药。对用药有疑问请咨询医生或药师。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='发药后核对品种和数量');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '退药与原单退款','想退药 怎么退药 能退药 可以退药 药能退 退药流程 已退药 药房退款 退药退款 退药了 药退了 退药后 退药费',
 '本实训中，已发药想退回，请携带药品和就诊凭证向药房说明原因，由药师核对原处方。办妥后在就诊详情查看退药原因及按原模拟渠道退回的记录。已退药的项目不再取药。现实中的退药条件请以实际医院规定为准。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='退药与原单退款');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '药品暂时无法结算','库存不足 药品不足 药不够 没有库存 药房没药 缺药 药品缺货 药费付不了 处方无法支付',
 '如果支付时提示库存不足，请先在「本次费用」确认原单状态。不要反复付款。带本次就诊凭证向药房核对供应情况，需要调整处方请联系开方医生。助手不能替换药品或改动处方。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='药品暂时无法结算');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '结诊与再次就诊','结诊 复诊怎么 预约复诊 怎么复诊 再次就诊 就诊结束 看完了 还没结诊 可以走吗 可以回家吗 怎么结束 结束就诊',
 '在首页核对本次有没有待缴、待检查、待回诊或待取药项目。都处理后，是否可以离院请向接诊人员确认，由医生完成结诊。历史记录可在「就诊档案」查。以后需要复诊，可在原就诊记录点「预约复诊」，重新选择出诊时段。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='结诊与再次就诊');

-- 通用
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '合并单与退款核对','钱退到哪 退到哪里 退款去哪 钱退了吗 退的钱 钱没退 退款在哪 退款没到 退款记录 退费记录 少退了 退了几笔 分几笔 分多笔 退款分几笔 已全额退款 为什么多笔 退款到账 原路退回',
 '在「就诊档案」选对应记录，打开费用明细，核对「本次费用」的已支付、已退款和本次实付。合并缴费按项目看，补过差价可能分多笔退回。实训只记录模拟渠道，没有真实银行卡到账。对不上时请带凭证到收费窗口核对。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='合并单与退款核对');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '在手机上找到下一步','下一步 接下来 下一站 现在干什么 现在怎么办 该干嘛 该干什么 我要干嘛 我该去哪 该去哪儿 现在该去哪 该去哪里 现在去哪 还要干嘛 怎么继续',
 '先回首页核对就诊人、日期和医生。未报到请看报到时间，候诊中等叫号。接诊后看「现在可以办」，有待缴先核对缴费，再按各项目地点办理。报告齐了仍在诊就回原诊室，处方已付待取再到一楼药房。请以本次凭证和现场通知为准。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='在手机上找到下一步');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '就诊资料与费用凭据','费用清单 打印明细 打印费用 费用打印 下载凭证 实付多少 一共花了 花了多少 交了多少钱 账单在哪 查账单 查缴费 缴费记录 收据 发票 医保 报销',
 '在「就诊档案」选中对应就诊，在详情的费用页查看本次实付和逐笔流水，点「打印」可打印模拟费用明细。教学系统不办理真实医保结算，不开具正式发票，模拟凭据不能用于真实报销。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='就诊资料与费用凭据');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '看不清字和院内找路','大字 字太小 字看不清 看不清 大字号 放大字体 无障碍 电梯 轮椅 路线怎么找 路怎么走 找路 找不到诊室',
 '看不清字，可在患者端点「大字」。找路可在首页点「3D 导览」或进入「院内导览」，选择凭证或就医清单上的目的地。需要少走楼梯时可选无障碍路线，按现场标识找电梯。诊室没显示时请先问导诊台。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='看不清字和院内找路');
INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '检查前是否需要准备','空腹 能吃饭吗 能喝水吗 要准备什么 检查前准备 需要准备什么 注意事项 停药 采样前准备',
 '检查、检验的准备要求因项目而异。先在本次就诊详情核对具体项目和备注，并向开单医生或执行科室确认。助手不能判断你是否需要空腹、调整饮水或停药，请不要根据通用指引自行改变用药。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='检查前是否需要准备');


-- db/migration/V3_0_7__waitlist_message.sql
-- 只修订原样发布、未经编辑的本地说明。保留管理员编辑、下架和授权决定。
UPDATE rag_document
   SET body='收到候补名额通知后，在首页或「消息」核对就诊人和时段，按页面倒计时及时模拟付款。名额最多保留 10 分钟，最晚到该时段开始。超时或取消会顺延给下一人，不会自动扣款。付款后请确认已有就诊凭证。', revision=revision+1, updated_at=CURRENT_TIMESTAMP
 WHERE title='候补有号后的操作' AND revision=1 AND published=1 AND allow_model=0
   AND keywords='候补有号 候补成功 候补通知 候补到了 候补过期 候补超时 取消候补 保留多久 候补缴费 候补能等多久 候补付款' AND body='收到名额通知后，在首页或「消息」核对就诊人和时段，按页面倒计时及时模拟付款。名额最多保留 10 分钟，最晚到该时段开始。超时或取消会顺延给下一人，不会自动扣款。付款后请确认已有就诊凭证。';


-- db/migration/V3_0_8__visit_intake.sql
-- A patient's statement is not an entry in the doctor's signed chart.
-- A change of appointment invalidates both the statement and the one-visit permission.
CREATE TABLE IF NOT EXISTS visit_intake (
 register_id BIGINT NOT NULL PRIMARY KEY,
 doctor_id INT NOT NULL,
 booking_revision INT NOT NULL,
 complaint VARCHAR(500) NOT NULL,
 history VARCHAR(1000) NOT NULL,
 allergy VARCHAR(300) NOT NULL,
 share_history INT NOT NULL DEFAULT 0,
 source VARCHAR(12) NOT NULL,
 revision INT NOT NULL,
 updated_at DATETIME(3) NOT NULL
);


-- db/migration/V4_0_1__nursing.sql
-- All observations are append-only. A return to the same consultation never creates a billable visit.
CREATE TABLE IF NOT EXISTS nurse_observation (
  register_id BIGINT NOT NULL, revision INT NOT NULL, doctor_id INT NOT NULL,
  temperature DECIMAL(4,1), systolic INT, diastolic INT, pulse INT, oxygen INT,
  destination VARCHAR(80) NOT NULL, concern VARCHAR(240) NOT NULL, author VARCHAR(100) NOT NULL,
  recorded_at DATETIME NOT NULL, acknowledged_by VARCHAR(100), acknowledged_at DATETIME,
  PRIMARY KEY (register_id, revision)
);
CREATE TABLE IF NOT EXISTS nurse_order (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, register_id BIGINT NOT NULL, content VARCHAR(260) NOT NULL,
  state_code VARCHAR(20) NOT NULL, creator VARCHAR(100) NOT NULL, created_at DATETIME NOT NULL,
  executor VARCHAR(100), completed_at DATETIME, outcome VARCHAR(260), revision INT NOT NULL,
  INDEX idx_nurse_visit(register_id,state_code)
);
CREATE TABLE IF NOT EXISTS return_queue (
  register_id BIGINT NOT NULL PRIMARY KEY, service_day DATE NOT NULL, doctor_id INT NOT NULL,
  display_no INT NOT NULL, cycle_id BIGINT NOT NULL, revision INT NOT NULL, queue_state VARCHAR(16) NOT NULL,
  rank_no INT NOT NULL, joined_at DATETIME NOT NULL, called_at DATETIME, handled_at DATETIME,
  INDEX idx_return_desk(doctor_id,service_day,queue_state,rank_no)
);


-- db/migration/V4_0_2__pharmacy.sql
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


-- db/migration/V4_0_3__clinical.sql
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


-- db/migration/V4_0_4__insights.sql
-- Keep a snapshot at upgrade and at each edit. Revisions before the upgrade are not reconstructed.
CREATE TABLE IF NOT EXISTS rag_revision (
    document_id bigint NOT NULL, revision int NOT NULL,
    title varchar(60) NOT NULL, keywords varchar(160) NOT NULL, body text NOT NULL,
    published int NOT NULL, allow_model int NOT NULL, updated_at datetime NOT NULL,
    PRIMARY KEY(document_id, revision)
);
INSERT INTO rag_revision(document_id, revision, title, keywords, body, published, allow_model, updated_at)
 SELECT id, revision, title, keywords, body, published, allow_model, updated_at FROM rag_document d
 WHERE NOT EXISTS (SELECT 1 FROM rag_revision h WHERE h.document_id=d.id AND h.revision=d.revision);

-- A response has no patient, account, session or free-text field. Only its original session
-- and card can redeem its one-time feedback ticket. The random ticket itself is never saved.
CREATE TABLE IF NOT EXISTS assistant_metric (
    receipt char(64) PRIMARY KEY,
    created_at datetime NOT NULL, topic varchar(20) NOT NULL, outcome varchar(16) NOT NULL,
    elapsed_ms int NOT NULL, model_id varchar(64), model_ms int, model_used int NOT NULL,
    feedback int, reason varchar(20),
    INDEX idx_assistant_day(created_at)
);


-- db/migration/V4_0_5__patient_services.sql
CREATE TABLE IF NOT EXISTS preferred_doctor (
    patient_id bigint NOT NULL, doctor_id int NOT NULL, selected int NOT NULL, revision int NOT NULL,
    updated_at datetime(3) NOT NULL, PRIMARY KEY(patient_id,doctor_id)
);
CREATE TABLE IF NOT EXISTS visit_feedback (
    register_id bigint PRIMARY KEY, patient_id bigint NOT NULL, doctor_id int NOT NULL,
    score int NOT NULL, topic varchar(16) NOT NULL, submitted_at datetime(3) NOT NULL,
    INDEX idx_feedback_day (submitted_at), INDEX idx_feedback_card (patient_id)
);
CREATE TABLE IF NOT EXISTS doctor_profile (
    doctor_id int PRIMARY KEY, description varchar(300) NOT NULL, revision int NOT NULL,
    updated_at datetime(3) NOT NULL
);


-- db/migration/V4_0_6__governance.sql
CREATE TABLE IF NOT EXISTS clinic_rule (
    rule_key varchar(48) PRIMARY KEY, rule_value int NOT NULL, revision int NOT NULL,
    updated_by varchar(24) NOT NULL, updated_at datetime(3) NOT NULL
);
CREATE TABLE IF NOT EXISTS staff_change (
    id bigint PRIMARY KEY AUTO_INCREMENT, staff_no varchar(24) NOT NULL,
    previous_role varchar(16), new_role_code varchar(16) NOT NULL, previous_doctor int, current_doctor int,
    previous_enabled int, current_enabled int NOT NULL, previous_unit varchar(40), current_unit varchar(40) NOT NULL,
    changed_by varchar(24) NOT NULL, changed_at datetime(3) NOT NULL, version_no int NOT NULL, reset_flag int NOT NULL,
    INDEX idx_staff_change(staff_no,id)
);
CREATE TABLE IF NOT EXISTS clinic_bulletin (
    id bigint PRIMARY KEY AUTO_INCREMENT, heading varchar(70) NOT NULL, body varchar(500) NOT NULL,
    audience varchar(16) NOT NULL, author varchar(24) NOT NULL, published_at datetime(3) NOT NULL,
    end_at datetime NOT NULL, withdrawn_at datetime, INDEX idx_notice_active(audience,end_at)
);
CREATE TABLE IF NOT EXISTS bulletin_read (
    bulletin_id bigint NOT NULL, recipient varchar(64) NOT NULL, read_at datetime(3) NOT NULL,
    PRIMARY KEY(bulletin_id,recipient)
);


-- db/migration/V4_0_7__journey.sql
-- Only update unchanged course defaults. Keep local edits, unpublishing and model permissions.

UPDATE rag_document SET body='收到候补名额通知后，打开首页或「消息」，核对就诊人和时段。请在本次倒计时结束前完成模拟付款，最晚到该时段开始。不同批次的保留时长可能不同。超时或取消后名额会顺延给下一人，不会自动扣款。付完后请确认已有就诊凭证。',revision=revision+1,updated_at=CURRENT_TIMESTAMP
 WHERE title='候补有号后的操作' AND published=1 AND allow_model=0 AND revision=2
 AND keywords='候补有号 候补成功 候补通知 候补到了 候补过期 候补超时 取消候补 保留多久 候补缴费 候补能等多久 候补付款' AND body='收到候补名额通知后，在首页或「消息」核对就诊人和时段，按页面倒计时及时模拟付款。名额最多保留 10 分钟，最晚到该时段开始。超时或取消会顺延给下一人，不会自动扣款。付款后请确认已有就诊凭证。';

UPDATE rag_document SET body='请先看首页本次就诊。仍在诊、医生需要的项目都已完成且显示「回诊报到」时，到达原诊区后按此按钮，核对姓名、就诊卡和诊室，确认报到后等回诊叫号。沿用本次就诊，无需重复挂号或付挂号费。只出了一部分时先核对剩下的项目。已结诊或找不到入口，请联系分诊台核实安排。',revision=revision+1,updated_at=CURRENT_TIMESTAMP
 WHERE title='结果齐了怎样回诊' AND published=1 AND allow_model=0 AND revision=1
 AND keywords='回诊 报告齐了 结果出来后 报告都出来 报告出来 检查完还要 检验完还要 看结果要挂 看结果要再挂 报告出来后 报告出来了 报告出齐 检查都做完 检查完了 检查完怎么办 检查之后怎么办 结果出来了 报告都出了 看完报告 回去找医生' AND body='先看首页本次就诊状态。仍在诊、需要的检查检验和处置都已完成，按清单提示带原就诊凭证回原诊室，医生可以查看结果，无需重复挂号。只出了一部分时先核对剩下项目。已经结诊或另一天复诊，请先向诊台确认安排。';

UPDATE rag_document SET body='打开「就诊档案」里的「处方」核对药品和进度。待审方、待调配、待复核都表示药房仍在处理。显示待发药或待取药后，带就诊凭证到一楼门诊药房核对领取。已发药、已退药或审方驳回的项目请勿重复领取。付款结果不清楚时先核对本次费用。',revision=revision+1,updated_at=CURRENT_TIMESTAMP
 WHERE title='药费已付去哪里领取' AND published=1 AND allow_model=0 AND revision=1
 AND keywords='待取药 处方待取 等发药 待发药 药费交了 药费已付 药费付了 交完药费 付完药费 药房领药 领药 取药带什么 拿药带什么 取药流程 取药凭证 怎么拿药 去哪拿药 怎么取药' AND body='处方显示已缴费、待取药时，带就诊凭证到一楼门诊药房，出示给药师核对。等药师审核并发药，再核对药品名称和数量。若仍待缴费，先核对原付款结果。已发药、已退药或审方驳回的项目请勿重复领取。';

INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '找常看的医生','收藏医生 收藏了医生 取消收藏 常用医生 常看的医生 再找上次医生 看过的医生 找以前的医生 看过哪个医生 医生介绍','在首页展开「按科室找医生」。点「已收藏」找常用医生，点「看过的」找曾接诊的医生。点医生可查看排班。收藏跟随当前就诊卡，代办时先确认就诊人。收藏不占号，仍需选择实际出诊时段并付款。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='找常看的医生');

INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '分诊与测量记录','分诊台 护士分诊 分诊之后 量体温 分诊记录 护理记录 测量记录 生命体征','到院报到后请按原就诊凭证去候诊区。护士会核对就诊人、诊室并记录实际测量结果。在就诊详情可查看已保存的测量记录。分诊不改变已挂的医生，不需要再付挂号费。信息有误请联系分诊台。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='分诊与测量记录');

INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '检查时间预约和改约','预约检查时间 预约检查 怎么约检查 检查时间 检查改约 改约检查 检查预约 检查室排队 检查签到 检查叫号','检查费支付后，在首页就医清单找到本次检查，打开详情点「预约检查时间」。按日期选择可用设备和时段，核对后提交。未签到时如有「改约检查时间」可重新选择，成功后再按新预约前往。到检查区请让工作人员核对并签到，留意现场叫号。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='检查时间预约和改约');

INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '标本退回和重新采集','重新采集 重新采样 补采 标本退回 退回标本 检验重采 标本被退回 采样不合格 重新抽血','清单提示重新采集时，请核对原检验项目，到检验区让工作人员确认退回原因和重新采集安排。沿用这张检验单，无需自行再挂号或重复缴费。显示已采集或已签收时，请等结果发布。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='标本退回和重新采集');

INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '回诊号与普通候诊号','回诊号 回诊已叫号 继续接诊 回诊过号 回诊排队 回诊报到在哪里 过了回诊号 错过回诊号','回诊报到后，首页会显示本次回诊号。请在原诊区留意叫号，叫到后去显示的诊室。错过回诊叫号请联系分诊台核对重排，无需另挂同一次就诊。跨日请以首页显示的回诊号为准。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='回诊号与普通候诊号');

INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '并排查看历史检验值','对比报告 报告对比 历史检验 健康时间轴 对照结果 检验结果对照 检验对比 指标对比 历史化验 历史趋势','在「就诊档案」选择「健康时间轴」，确认当前就诊卡，再展开「检验结果对照」。可按日期或科室筛选。至少有两份报告同时满足项目、指标、单位相同且结果为已发布的数值，才能对照。点结果可打开原报告。具体含义请咨询接诊医生。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='并排查看历史检验值');

INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '药房处理进度','待审方 待调配 调配中 待复核 药房处理中 药房正在处理 为什么还不能取药 已调配 还没调配 药品复核','待审方、待调配、待复核都是药房正在处理的步骤，请勿重复付款或提前领药。显示待发药或待取药后，按就医清单提示带就诊凭证去药房核对。多张处方进度可能不同，请逐项查看。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='药房处理进度');

INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '驳回后的新旧处方','处方已重开 原方 已重开为处方 重新开药 重开处方 医生不重开 已处理不重开 不再开药','审方驳回的原单会退款，不能继续取药。点开本次就诊查看处理说明。已重开时请按关联的新处方号核对项目和费用，仅对待缴的新单付款。医生确认不重开时无需处理原单。如仍显示待核对，仍在诊时请联系原诊室。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='驳回后的新旧处方');

INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '查看随访和回复','随访计划 随访回复 怎么随访 提交随访反馈 医生回复 复诊提醒 随访日期','进入「消息」，核对当前就诊卡、科室、就诊日期和随访日期。打开相应计划，根据页面提示填写反馈，提交后可在这里看医生回复。随访反馈不会自动预约挂号。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='查看随访和回复');

INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '查看院内公告','院内公告 已读回执 已读公告 确认阅读 院内消息 公告在哪','打开「消息」选择「公告」，核对公告标题、时间和正文后，点「我已阅读」。代办时请核对就诊卡，切卡后公告回执分别记录。过期或已撤回的公告不再显示。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='查看院内公告');

INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '用完门诊服务如何评价','评价医生 就诊评价 评价本次就诊 服务打分 满意度 反馈体验','在「就诊档案」的「全部」列表找到已结诊的记录，点「评价本次就诊」。先确认就诊人和日期，再选择服务环节与评分后提交。每次就诊只能提交一份评价。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='用完门诊服务如何评价');

INSERT INTO rag_revision(document_id, revision, title, keywords, body, published, allow_model, updated_at)
 SELECT id, revision, title, keywords, body, published, allow_model, updated_at FROM rag_document d
 WHERE NOT EXISTS (SELECT 1 FROM rag_revision h WHERE h.document_id=d.id AND h.revision=d.revision);


-- db/migration/V4_1_0__patient_identity.sql
-- Only new cards are bound. Keep existing patient IDs and care records intact.
CREATE TABLE IF NOT EXISTS patient_identity (
  card_id bigint PRIMARY KEY,
  identity_digest char(64) NOT NULL UNIQUE,
  CONSTRAINT fk_identity_card FOREIGN KEY (card_id) REFERENCES patient(id) ON DELETE CASCADE
);


-- db/migration/V4_1_1__phone_reset.sql
-- 旧列为 NOT NULL，保留列结构并清除已停用的凭据。无需变更登录版本和已有会话。
UPDATE card_security SET recovery_hash='' WHERE recovery_hash<>'';

-- 只更新原版指引，保留人工编辑的正文、发布状态与外发设置。
UPDATE rag_document
 SET keywords='没有卡 没有就诊卡 没卡 建卡 自助建卡 注册 开卡 办卡 没有账号 卡号忘了 忘记卡号 忘了卡号 卡丢了 取卡码 绑定手机号',
     body='在患者登录页点「自助建卡」，用虚构资料完成实训。请记好卡号并使用密码登录。可在建卡时或「我的」的「账号安全」绑定模拟手机号，仅用于找回密码。窗口办卡可用卡号和取卡码登录。忘记卡号请到挂号窗口核对，避免重复建卡。',
     revision=revision+1, updated_at=CURRENT_TIMESTAMP
 WHERE title='建卡与找回账号' AND revision=1
   AND keywords='没有卡 没有就诊卡 没卡 建卡 自助建卡 注册 开卡 办卡 没有账号 卡号忘了 忘记卡号 忘了卡号 卡丢了 取卡码'
   AND body='还没有就诊卡，在患者登录页点「自助建卡」，用虚构资料完成实训，单独保存卡号和一次性恢复码。窗口办卡可用卡号和取卡码登录。已有卡但忘了卡号或遗失取卡码，请到挂号窗口核对，避免重复建卡。';

UPDATE rag_document
 SET keywords='忘记密码 忘了密码 密码忘了 密码丢了 重置密码 找回密码 改密码 修改密码 手机号 验证码 绑定 换绑 账号安全',
     body='忘记密码时，请在绑定手机号的浏览器点「忘记密码」，输入已绑定的模拟手机号，获取页面上的模拟验证码并设置新密码。验证码不能登录，不发送真实短信。未绑定或无法接收验证码请到窗口核验。改密后家庭授权失效，须使用就诊卡号和新密码登录。请勿在问答中输入手机号、密码或验证码。',
     revision=revision+1, updated_at=CURRENT_TIMESTAMP
 WHERE title='密码与家庭授权' AND revision=1
   AND keywords='忘记密码 忘了密码 密码忘了 密码丢了 重置密码 找回密码 改密码 修改密码 恢复码 账号安全'
   AND body='忘记密码可在患者登录页点「忘记密码」，按提示用卡号和恢复码办理。没有恢复码请联系挂号窗口。修改密码后保存新恢复码并重新登录，原家庭授权会失效。请勿在问答中输入任何密码或恢复码。';


-- db/migration/V4_1_2__phone_devices.sql
-- 仅清空废弃的浏览器凭证。保留号码绑定、脱敏显示、卡号与密码版本。
UPDATE demo_phone SET handset_key='' WHERE handset_key<>'';

-- 仅更新上版原文，保留人工修订的内容和发布配置。
UPDATE rag_document
   SET keywords='忘记密码 忘了密码 密码忘了 密码丢了 重置密码 找回密码 改密码 修改密码 手机号 验证码 绑定 换绑 账号安全 换设备 换手机 换浏览器',
       body='忘记密码时，可在任意设备打开患者登录页，点「忘记密码」，输入已绑定的模拟手机号。点「获取验证码」，输入页面显示的 6 位模拟验证码，再设置新密码。换设备无需重新绑定。系统不发短信，验证码不能登录。重置后原登录和家庭授权失效，请用就诊卡号和新密码登录。未绑定或无法核验请到窗口办理。仅用虚构号码，请勿在问答中输入手机号、密码或验证码。',
       revision=revision+1, updated_at=CURRENT_TIMESTAMP
 WHERE title='密码与家庭授权' AND revision=2
   AND keywords='忘记密码 忘了密码 密码忘了 密码丢了 重置密码 找回密码 改密码 修改密码 手机号 验证码 绑定 换绑 账号安全'
   AND body='忘记密码时，请在绑定手机号的浏览器点「忘记密码」，输入已绑定的模拟手机号，获取页面上的模拟验证码并设置新密码。验证码不能登录，不发送真实短信。未绑定或无法接收验证码请到窗口核验。改密后家庭授权失效，须使用就诊卡号和新密码登录。请勿在问答中输入手机号、密码或验证码。';


-- db/migration/V4_1_3__patient_login.sql
-- 仅同步未被编辑的内置登录指引。保留发布状态、外发设置和所有原卡数据。
UPDATE rag_document
   SET keywords='没有卡 没有就诊卡 没卡 建卡 自助建卡 注册 开卡 办卡 没有账号 卡号忘了 忘记卡号 忘了卡号 卡丢了 取卡码 绑定手机号 身份证号登录 手机号登录 就诊卡号登录 登录账号',
       body='在「患者服务」输入就诊卡号、建卡时登记的身份证号或已绑定的手机号，任选一种，再输入就诊卡密码。窗口新卡可用八位取卡码。忘记卡号可用已登记的号码登录，未登记请到窗口核对。新用户点「自助建卡」，仅填写虚构资料。建卡时或在「我的 → 账号安全」可绑定模拟手机号。',
       revision=revision+1, updated_at=CURRENT_TIMESTAMP
 WHERE title='建卡与找回账号' AND revision=2
   AND keywords='没有卡 没有就诊卡 没卡 建卡 自助建卡 注册 开卡 办卡 没有账号 卡号忘了 忘记卡号 忘了卡号 卡丢了 取卡码 绑定手机号'
   AND body='在患者登录页点「自助建卡」，用虚构资料完成实训。请记好卡号并使用密码登录。可在建卡时或「我的」的「账号安全」绑定模拟手机号，仅用于找回密码。窗口办卡可用卡号和取卡码登录。忘记卡号请到挂号窗口核对，避免重复建卡。';

UPDATE rag_document
   SET keywords='忘记密码 忘了密码 密码忘了 密码丢了 重置密码 找回密码 改密码 修改密码 手机号 验证码 绑定 换绑 账号安全 换设备 换手机 换浏览器',
       body='忘记密码时，可在任意设备打开患者登录页，点「忘记密码」，输入已绑定的模拟手机号。点「获取验证码」，输入页面显示的 6 位模拟验证码，再设置新密码。系统不发短信，验证码不能登录。重置后原登录和家庭授权失效。请用就诊卡号、已登记的身份证号或已绑定的手机号配合新密码登录。未绑定或无法核验请到窗口办理。请勿在问答中输入证件号、手机号、密码或验证码。',
       revision=revision+1, updated_at=CURRENT_TIMESTAMP
 WHERE title='密码与家庭授权' AND revision=3
   AND keywords='忘记密码 忘了密码 密码忘了 密码丢了 重置密码 找回密码 改密码 修改密码 手机号 验证码 绑定 换绑 账号安全 换设备 换手机 换浏览器'
   AND body='忘记密码时，可在任意设备打开患者登录页，点「忘记密码」，输入已绑定的模拟手机号。点「获取验证码」，输入页面显示的 6 位模拟验证码，再设置新密码。换设备无需重新绑定。系统不发短信，验证码不能登录。重置后原登录和家庭授权失效，请用就诊卡号和新密码登录。未绑定或无法核验请到窗口办理。仅用虚构号码，请勿在问答中输入手机号、密码或验证码。';
