-- Phase 2: Append-only audit log for every payment state transition
CREATE TABLE payment_events (
    id          UUID PRIMARY KEY,
    payment_id  UUID        NOT NULL REFERENCES payments(id),
    from_status VARCHAR(32),
    to_status   VARCHAR(32) NOT NULL,
    reason      VARCHAR(255),
    metadata    TEXT,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- Supports reconstructing the chronological state transition timeline for a payment
CREATE INDEX idx_payment_events_payment_created ON payment_events (payment_id, created_at ASC);
