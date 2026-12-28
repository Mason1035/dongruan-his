-- 东软云医疗 1.0.0 → 1.1.0，仅在备份并停用旧应用后，在原 1.0 专用库执行一次。
-- 全新数据库使用 schema.sql，切勿同时执行本文件。DDL 会隐式提交。
-- 保留所有历史流水、新增字段使用默认值，历史病历不伪造医生确认时间。
CREATE UNIQUE INDEX idx_drug_code ON drug_info (drug_code);
CREATE INDEX idx_reservations ON care_order (kind, order_state, item_id);
ALTER TABLE medical_record ADD COLUMN confirmed_at DATETIME NULL;

ALTER TABLE expense_records ADD (
  trade_no VARCHAR(36) NULL,
  pay_channel VARCHAR(16) NOT NULL DEFAULT 'LEGACY',
  pay_state VARCHAR(16) NOT NULL DEFAULT 'SUCCESS',
  gateway_no VARCHAR(40) NULL,
  original_no VARCHAR(36) NULL,
  request_key VARCHAR(80) NULL,
  active_order BIGINT NULL,
  issued_at DATETIME NULL,
  expires_at DATETIME NULL,
  label VARCHAR(128) NULL,
  reason VARCHAR(160) NULL
);
CREATE UNIQUE INDEX uk_trade_no ON expense_records (trade_no);
CREATE UNIQUE INDEX uk_gateway_no ON expense_records (gateway_no);
CREATE UNIQUE INDEX uk_original_no ON expense_records (original_no);
CREATE UNIQUE INDEX uk_request_key ON expense_records (request_key);
CREATE UNIQUE INDEX uk_active_order ON expense_records (active_order);
CREATE INDEX idx_expiry ON expense_records (pay_state, expires_at);
CREATE INDEX idx_issued ON expense_records (issued_at);
