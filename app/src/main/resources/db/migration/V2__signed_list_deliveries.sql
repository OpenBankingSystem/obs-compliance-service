-- Existing timestamps were filesystem metadata. Only a verified import may mark a list authoritative.
ALTER TABLE compliance.lists
    ADD COLUMN source_version BIGINT NOT NULL DEFAULT 0 CHECK (source_version >= 0),
    ADD COLUMN signing_key VARCHAR(128),
    ADD CONSTRAINT signed_source CHECK ((source_version = 0) = (signing_key IS NULL));
UPDATE compliance.lists SET last_error = 'UNVERIFIED_LIST' WHERE version > 0;

-- Preserve the accepted delivery identity for each decision. No proof is invented for historical screenings.
ALTER TABLE compliance.screenings ADD COLUMN list_deliveries JSONB;
