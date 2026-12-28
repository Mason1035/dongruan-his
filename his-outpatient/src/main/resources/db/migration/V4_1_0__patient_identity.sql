-- Only new cards are bound. Keep existing patient IDs and care records intact.
CREATE TABLE IF NOT EXISTS patient_identity (
  card_id bigint PRIMARY KEY,
  identity_digest char(64) NOT NULL UNIQUE,
  CONSTRAINT fk_identity_card FOREIGN KEY (card_id) REFERENCES patient(id) ON DELETE CASCADE
);
