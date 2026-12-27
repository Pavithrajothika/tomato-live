-- Phase 4: Payments and Webhook Event replay-protection records

CREATE TABLE payments (
    id         UUID           PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id   UUID           NOT NULL REFERENCES orders (id),
    event_id   VARCHAR(128)   NOT NULL,
    amount     NUMERIC(12, 2) NOT NULL,
    status     VARCHAR(32)    NOT NULL,
    created_at TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_payments_event_id UNIQUE (event_id),
    CONSTRAINT chk_payments_amount_positive CHECK (amount > 0),
    CONSTRAINT chk_payments_status CHECK (status IN ('PENDING', 'SUCCEEDED', 'FAILED', 'REFUNDED'))
);

CREATE INDEX idx_payments_order_id ON payments (order_id);

CREATE TABLE webhook_events (
    id           UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    event_id     VARCHAR(128) NOT NULL,
    event_type   VARCHAR(100) NOT NULL,
    payload      TEXT         NOT NULL,
    received_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    processed_at TIMESTAMPTZ,
    CONSTRAINT uk_webhook_events_event_id UNIQUE (event_id)
);

CREATE INDEX idx_webhook_events_event_type ON webhook_events (event_type);
