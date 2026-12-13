-- Phase 5: Refunds table with per-merchant idempotency
CREATE TABLE refunds (
    id                  UUID PRIMARY KEY,
    payment_id          UUID         NOT NULL REFERENCES payments(id),
    merchant_id         UUID         NOT NULL REFERENCES merchants(id),
    idempotency_key     VARCHAR(128) NOT NULL,
    request_hash        VARCHAR(64)  NOT NULL,
    amount              BIGINT       NOT NULL CHECK (amount > 0),
    currency            VARCHAR(3)   NOT NULL,
    status              VARCHAR(32)  NOT NULL,
    reason              VARCHAR(255),
    processor_reference VARCHAR(128),
    failure_code        VARCHAR(64),
    failure_reason      VARCHAR(255),
    version             BIGINT       NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT NOW(),

    CONSTRAINT uq_refunds_merchant_idempotency UNIQUE (merchant_id, idempotency_key)
);

-- Supports listing all refunds for a payment ordered by most recent
CREATE INDEX idx_refunds_payment_created ON refunds (payment_id, created_at DESC);
