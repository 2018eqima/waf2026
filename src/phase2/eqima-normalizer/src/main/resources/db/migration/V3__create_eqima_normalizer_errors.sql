-- EQIMA AI Shield - Phase 2
-- Records lines that could not be parsed by the normalizer.
-- Allows post-mortem analysis without losing raw data.

CREATE TABLE IF NOT EXISTS eqima_normalizer_errors (
    id            BIGSERIAL    PRIMARY KEY,
    file_path     VARCHAR(500) NOT NULL,
    raw_line      TEXT         NOT NULL,
    error_message VARCHAR(2000),
    occurred_at   TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_normalizer_errors_file
    ON eqima_normalizer_errors (file_path, occurred_at DESC);