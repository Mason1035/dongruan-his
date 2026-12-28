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
