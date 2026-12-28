-- EQIMA AI Shield - Phase 2
-- Main events table, monthly partitioned on event_timestamp.
--
-- Partition key (event_timestamp) must be part of every unique constraint in PostgreSQL.
-- The idempotence_key is a SHA-256 hex string that includes the timestamp, so a unique
-- index on (idempotence_key, event_timestamp) is functionally equivalent to a global unique.
--
-- PostgreSQL 14+ required (partition pruning, gen_random_uuid).

CREATE TABLE IF NOT EXISTS eqima_events (
    id                  UUID        NOT NULL DEFAULT gen_random_uuid(),
    idempotence_key     CHAR(64)    NOT NULL,
    event_timestamp     TIMESTAMPTZ NOT NULL,       -- partition key; from Docker time field
    event_timestamp_ns  BIGINT      NOT NULL,       -- nanoseconds since epoch (full precision)
    source_instance     VARCHAR(100) NOT NULL,      -- e.g. "bunkerweb-preprod"
    fluent_bit_tag      VARCHAR(100) NOT NULL,      -- e.g. "bw.preprod.access"
    event_type          VARCHAR(50)  NOT NULL,      -- EventType enum value
    log_source          VARCHAR(50)  NOT NULL,      -- LogSource enum value
    stream              VARCHAR(10),                -- "stdout" or "stderr"
    raw_log             TEXT         NOT NULL,      -- the "log" field value from Fluent Bit record
    fields              JSONB,                      -- type-specific parsed fields
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT NOW(),

    PRIMARY KEY (id, event_timestamp)
) PARTITION BY RANGE (event_timestamp);

-- Unique constraint: idempotence_key must be unique within a time range
-- (partition key included as required by PostgreSQL partitioned tables)
CREATE UNIQUE INDEX IF NOT EXISTS uq_eqima_events_idempotence
    ON eqima_events (idempotence_key, event_timestamp);

-- Query indexes
CREATE INDEX IF NOT EXISTS idx_eqima_events_type
    ON eqima_events (event_type, event_timestamp DESC);

CREATE INDEX IF NOT EXISTS idx_eqima_events_source_instance
    ON eqima_events (source_instance, event_timestamp DESC);

CREATE INDEX IF NOT EXISTS idx_eqima_events_created_at
    ON eqima_events (created_at DESC);

-- Initial monthly partitions — covers 2026-12 through 2027-06
-- Add more partitions as needed; the application does not auto-create them.
CREATE TABLE IF NOT EXISTS eqima_events_2026_12
    PARTITION OF eqima_events
    FOR VALUES FROM ('2026-12-01') TO ('2027-01-01');

CREATE TABLE IF NOT EXISTS eqima_events_2027_01
    PARTITION OF eqima_events
    FOR VALUES FROM ('2027-01-01') TO ('2027-02-01');

CREATE TABLE IF NOT EXISTS eqima_events_2027_02
    PARTITION OF eqima_events
    FOR VALUES FROM ('2027-02-01') TO ('2027-03-01');

CREATE TABLE IF NOT EXISTS eqima_events_2027_03
    PARTITION OF eqima_events
    FOR VALUES FROM ('2027-03-01') TO ('2027-04-01');

CREATE TABLE IF NOT EXISTS eqima_events_2027_04
    PARTITION OF eqima_events
    FOR VALUES FROM ('2027-04-01') TO ('2027-05-01');

CREATE TABLE IF NOT EXISTS eqima_events_2027_05
    PARTITION OF eqima_events
    FOR VALUES FROM ('2027-05-01') TO ('2027-06-01');

CREATE TABLE IF NOT EXISTS eqima_events_2027_06
    PARTITION OF eqima_events
    FOR VALUES FROM ('2027-06-01') TO ('2027-07-01');

-- Default partition catches anything outside defined ranges
-- (prevents insert failures; monitor and add new monthly partitions in advance)
CREATE TABLE IF NOT EXISTS eqima_events_default
    PARTITION OF eqima_events DEFAULT;