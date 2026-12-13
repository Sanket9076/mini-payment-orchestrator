-- Phase 6: Webhook endpoints, transactional outbox, and delivery audit log
CREATE TABLE webhook_endpoints (
    id             UUID PRIMARY KEY,
    merchant_id    UUID         NOT NULL REFERENCES merchants(id),
    url            VARCHAR(512) NOT NULL,
    signing_secret VARCHAR(128) NOT NULL,
    active         BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_webhook_endpoints_merchant_active ON webhook_endpoints (merchant_id, active);

CREATE TABLE outbox_events (
    id              UUID PRIMARY KEY,
    aggregate_type  VARCHAR(64)  NOT NULL,
    aggregate_id    UUID         NOT NULL,
    merchant_id     UUID         NOT NULL REFERENCES merchants(id),
    event_type      VARCHAR(64)  NOT NULL,
    payload         TEXT         NOT NULL,
    status          VARCHAR(32)  NOT NULL,
    attempt_count   INT          NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    last_error      VARCHAR(512),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

-- Partial index keeps outbox polling fast regardless of historical DELIVERED/DEAD_LETTERED volume
CREATE INDEX idx_outbox_pending_next_attempt
    ON outbox_events (next_attempt_at ASC)
    WHERE status = 'PENDING';

CREATE TABLE webhook_deliveries (
    id                  UUID PRIMARY KEY,
    outbox_event_id     UUID NOT NULL REFERENCES outbox_events(id),
    webhook_endpoint_id UUID NOT NULL REFERENCES webhook_endpoints(id),
    attempt_number      INT  NOT NULL,
    http_status         INT,
    response_snippet    VARCHAR(512),
    latency_ms          BIGINT NOT NULL DEFAULT 0,
    error_message       VARCHAR(512),
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_webhook_deliveries_event_attempt ON webhook_deliveries (outbox_event_id, attempt_number ASC);
