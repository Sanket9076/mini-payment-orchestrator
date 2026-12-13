-- Phase 4: Per-processor attempt log for routing, debugging, and crash-safe processor idempotency
CREATE TABLE payment_attempts (
    id                UUID PRIMARY KEY,
    payment_id        UUID        NOT NULL REFERENCES payments(id),
    attempt_number    INT         NOT NULL,
    attempt_reference UUID        NOT NULL UNIQUE,
    processor_name    VARCHAR(64) NOT NULL,
    status            VARCHAR(32) NOT NULL,
    latency_ms        BIGINT      NOT NULL DEFAULT 0,
    error_code        VARCHAR(64),
    error_message     VARCHAR(255),
    created_at        TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT uq_payment_attempts_number UNIQUE (payment_id, attempt_number)
);

-- Supports payment detail view showing all processor attempts in order
CREATE INDEX idx_payment_attempts_payment_num ON payment_attempts (payment_id, attempt_number ASC);

-- Supports sliding-window success rate queries per processor
CREATE INDEX idx_payment_attempts_proc_created ON payment_attempts (processor_name, created_at DESC);
