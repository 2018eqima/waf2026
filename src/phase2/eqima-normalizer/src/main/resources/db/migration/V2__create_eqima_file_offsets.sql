-- EQIMA AI Shield - Phase 2
-- Tracks byte offsets for each Fluent Bit output file.
-- Allows the normalizer to resume from the correct position after restart.

CREATE TABLE IF NOT EXISTS eqima_file_offsets (
    file_path    VARCHAR(500) NOT NULL,
    byte_offset  BIGINT       NOT NULL DEFAULT 0,
    last_updated TIMESTAMPTZ  NOT NULL DEFAULT NOW(),

    PRIMARY KEY (file_path)
);