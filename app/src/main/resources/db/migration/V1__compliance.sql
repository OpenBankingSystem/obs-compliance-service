-- Trusted extension: the owner of the database may create it.
CREATE EXTENSION IF NOT EXISTS pg_trgm WITH SCHEMA compliance;

CREATE TABLE compliance.lists (
    list_code VARCHAR(16) PRIMARY KEY,
    version BIGINT NOT NULL CHECK (version >= 0),
    subjects INTEGER NOT NULL CHECK (subjects >= 0),
    content_hash VARCHAR(64),
    obtained_at TIMESTAMPTZ,
    loaded_at TIMESTAMPTZ,
    last_error VARCHAR(64)
);
CREATE TABLE compliance.listed_subjects (
    listed_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    list_code VARCHAR(16) NOT NULL REFERENCES compliance.lists,
    source_id VARCHAR(128) NOT NULL,
    kind VARCHAR(16) NOT NULL CHECK (kind IN ('PERSON','ORGANISATION','OTHER')),
    name TEXT NOT NULL,
    program TEXT NOT NULL,
    birth_dates TEXT[] NOT NULL,
    UNIQUE (list_code, source_id)
);
CREATE TABLE compliance.listed_names (
    listed_id BIGINT NOT NULL REFERENCES compliance.listed_subjects ON DELETE CASCADE,
    name_key TEXT NOT NULL,
    PRIMARY KEY (listed_id, name_key)
);
CREATE INDEX listed_names_similar ON compliance.listed_names USING gin (name_key compliance.gin_trgm_ops);
CREATE TABLE compliance.listed_identifiers (
    identifier VARCHAR(64) NOT NULL,
    listed_id BIGINT NOT NULL REFERENCES compliance.listed_subjects ON DELETE CASCADE,
    PRIMARY KEY (identifier, listed_id)
);
CREATE INDEX listed_identifiers_subject ON compliance.listed_identifiers (listed_id);

-- Proof of every answer: who was checked, against which list versions, with what result.
CREATE TABLE compliance.screenings (
    screening_id UUID PRIMARY KEY DEFAULT uuidv7(),
    client_id UUID NOT NULL,
    subject_type VARCHAR(64) NOT NULL,
    subject_id VARCHAR(128) NOT NULL,
    fingerprint VARCHAR(64) NOT NULL,
    parties JSONB NOT NULL,
    list_versions JSONB NOT NULL,
    status VARCHAR(8) NOT NULL CHECK (status IN ('CLEAR','REVIEW','BLOCKED')),
    case_id UUID,
    screened_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX screenings_subject ON compliance.screenings (subject_type, subject_id, screening_id DESC);

CREATE TABLE compliance.cases (
    case_id UUID PRIMARY KEY DEFAULT uuidv7(),
    client_id UUID NOT NULL,
    subject_type VARCHAR(64) NOT NULL,
    subject_id VARCHAR(128) NOT NULL,
    fingerprint VARCHAR(64) NOT NULL,
    parties JSONB NOT NULL,
    matches JSONB NOT NULL,
    state VARCHAR(12) NOT NULL CHECK (state IN ('OPEN','CLEARED','CONFIRMED')),
    revision BIGINT NOT NULL CHECK (revision > 0),
    opened_at TIMESTAMPTZ NOT NULL,
    decided_by UUID,
    reason VARCHAR(1000),
    decided_at TIMESTAMPTZ,
    UNIQUE (subject_type, subject_id, fingerprint),
    CHECK ((state = 'OPEN') = (decided_by IS NULL)),
    CHECK ((decided_by IS NULL) = (decided_at IS NULL) AND (decided_by IS NULL) = (reason IS NULL))
);
CREATE INDEX cases_queue ON compliance.cases (state, case_id DESC);

-- Read and written by ua.obs.messaging.AuditOutboxStore.
CREATE TABLE compliance.audit_outbox (
    sequence BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id UUID NOT NULL UNIQUE,
    partition_key VARCHAR(200) NOT NULL,
    payload TEXT NOT NULL CHECK (octet_length(payload) <= 65536),
    state VARCHAR(12) NOT NULL DEFAULT 'PENDING' CHECK (state IN ('PENDING','LEASED','PUBLISHED')),
    attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    available_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    lease_owner UUID,
    lease_until TIMESTAMPTZ,
    published_at TIMESTAMPTZ,
    CHECK ((state = 'LEASED') = (lease_owner IS NOT NULL AND lease_until IS NOT NULL)),
    CHECK ((state = 'PUBLISHED') = (published_at IS NOT NULL))
);
CREATE INDEX audit_outbox_due ON compliance.audit_outbox (available_at,sequence) WHERE state <> 'PUBLISHED';
CREATE INDEX audit_outbox_key ON compliance.audit_outbox (partition_key,sequence) WHERE state <> 'PUBLISHED';
