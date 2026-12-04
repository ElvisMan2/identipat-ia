ALTER TABLE analyses DROP CONSTRAINT ck_analyses_input_type;
ALTER TABLE analyses ADD CONSTRAINT ck_analyses_input_type
    CHECK (input_type IN ('TEXT', 'PDF', 'AUDIO', 'IMAGE'));

ALTER TABLE analysis_admissions DROP CONSTRAINT ck_analysis_admissions_input_type;
ALTER TABLE analysis_admissions ADD CONSTRAINT ck_analysis_admissions_input_type
    CHECK (input_type IN ('TEXT', 'PDF', 'AUDIO', 'IMAGE'));

ALTER TABLE analysis_idempotency_keys DROP CONSTRAINT ck_analysis_idempotency_input_type;
ALTER TABLE analysis_idempotency_keys ADD CONSTRAINT ck_analysis_idempotency_input_type
    CHECK (input_type IN ('TEXT', 'PDF', 'AUDIO', 'IMAGE'));

CREATE TABLE analysis_image_documents (
    analysis_id UUID PRIMARY KEY,
    content BYTEA NOT NULL,
    media_type VARCHAR(100) NOT NULL,
    size_bytes BIGINT NOT NULL,
    sha256 VARCHAR(64) NOT NULL,
    original_sha256 VARCHAR(64) NOT NULL,
    original_size_bytes BIGINT NOT NULL,
    width INTEGER NOT NULL,
    height INTEGER NOT NULL,
    normalization_version VARCHAR(32) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_analysis_image_documents_analysis
        FOREIGN KEY (analysis_id) REFERENCES analyses (analysis_id) ON DELETE CASCADE,
    CONSTRAINT ck_analysis_image_documents_media_type
        CHECK (media_type IN ('image/jpeg', 'image/png')),
    CONSTRAINT ck_analysis_image_documents_size
        CHECK (size_bytes > 0 AND octet_length(content) = size_bytes AND original_size_bytes > 0),
    CONSTRAINT ck_analysis_image_documents_hashes
        CHECK (sha256 ~ '^[0-9a-f]{64}$' AND original_sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_analysis_image_documents_dimensions
        CHECK (width > 0 AND height > 0),
    CONSTRAINT ck_analysis_image_documents_version
        CHECK (normalization_version ~ '^[A-Za-z0-9._-]{1,32}$')
);

CREATE INDEX idx_analysis_image_documents_created_at
    ON analysis_image_documents (created_at);
