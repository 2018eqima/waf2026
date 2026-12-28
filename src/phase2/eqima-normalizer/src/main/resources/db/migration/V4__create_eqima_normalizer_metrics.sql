-- EQIMA AI Shield - Phase 2
-- Daily event-count metrics per source and event type.
-- Complements Micrometer/Prometheus with persistent historical data.

CREATE TABLE IF NOT EXISTS eqima_normalizer_metrics (
    metric_date     DATE         NOT NULL,
    source_instance VARCHAR(100) NOT NULL,
    event_type      VARCHAR(50)  NOT NULL,
    event_count     BIGINT       NOT NULL DEFAULT 0,
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW(),

    PRIMARY KEY (metric_date, source_instance, event_type)
);