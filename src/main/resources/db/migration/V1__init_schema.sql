-- Phase 1: Core merchants and payments tables
CREATE TABLE merchants (
    id                  UUID PRIMARY KEY,
    name                VARCHAR(100) NOT NULL,
    api_key_hash        VARCHAR(64)  NOT NULL UNIQUE,
    api_key_prefix      VARCHAR(16)  NOT NULL,
    rate_limit_per_sec  INT          NOT NULL DEFAULT 50,
    active              BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE TABLE payments (
    id                    UUID PRIMARY KEY,
    merchant_id           UUID         NOT NULL REFERENCES merchants(id),
    idempotency_key       VARCHAR(128) NOT NULL,
    request_hash          VARCHAR(64)  NOT NULL,
    amount                BIGINT       NOT NULL CHECK (amount > 0),
    currency              VARCHAR(3)   NOT NULL,
    merchant_reference    VARCHAR(128) NOT NULL,
    payment_method_token  VARCHAR(128) NOT NULL,
    status                VARCHAR(32)  NOT NULL,
    refunded_amount       BIGINT       NOT NULL DEFAULT 0 CHECK (refunded_amount >= 0 AND refunded_amount <= amount),
    processor_name        VARCHAR(64),
    processor_reference   VARCHAR(128),
    failure_code          VARCHAR(64),
    failure_reason        VARCHAR(255),
    version               BIGINT       NOT NULL DEFAULT 0,
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at            TIMESTAMPTZ  NOT NULL DEFAULT NOW(),

    -- Enforces race-safe idempotency at the database level: concurrent inserts
    -- with the same (merchant_id, idempotency_key) cannot create a second payment.
    CONSTRAINT uq_payments_merchant_idempotency UNIQUE (merchant_id, idempotency_key)
);

-- Supports paginated merchant transaction listing ordered by most recent
CREATE INDEX idx_payments_merchant_created ON payments (merchant_id, created_at DESC);

-- Supports operational/dashboard queries filtering by payment status
CREATE INDEX idx_payments_status_updated ON payments (status, updated_at DESC);
