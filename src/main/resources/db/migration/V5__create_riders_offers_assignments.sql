-- Phase 5: Riders, Rider Offers, and Assignments with database-level concurrency guards

CREATE TABLE riders (
    id           UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id      UUID        NOT NULL REFERENCES users (id),
    available    BOOLEAN     NOT NULL DEFAULT TRUE,
    capacity     INTEGER     NOT NULL,
    current_load INTEGER     NOT NULL DEFAULT 0,
    version      BIGINT      NOT NULL DEFAULT 0,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_riders_user_id UNIQUE (user_id),
    CONSTRAINT chk_riders_capacity_positive CHECK (capacity > 0),
    CONSTRAINT chk_riders_current_load_bounds CHECK (current_load >= 0 AND current_load <= capacity)
);

CREATE INDEX idx_riders_available ON riders (available);

CREATE TABLE rider_offers (
    id           UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id     UUID        NOT NULL REFERENCES orders (id),
    rider_id     UUID        NOT NULL REFERENCES riders (id),
    status       VARCHAR(32) NOT NULL,
    expires_at   TIMESTAMPTZ NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    responded_at TIMESTAMPTZ,
    CONSTRAINT uk_rider_offers_order_rider UNIQUE (order_id, rider_id),
    CONSTRAINT chk_rider_offers_status CHECK (
        status IN ('PENDING', 'ACCEPTED', 'EXPIRED', 'REJECTED', 'CANCELLED')
    )
);

-- At most one active PENDING offer per order at any time.
CREATE UNIQUE INDEX uk_rider_offers_pending_order
    ON rider_offers (order_id)
    WHERE status = 'PENDING';

CREATE INDEX idx_rider_offers_rider_status ON rider_offers (rider_id, status);
CREATE INDEX idx_rider_offers_status_expires_at ON rider_offers (status, expires_at);

CREATE TABLE assignments (
    id           UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id     UUID        NOT NULL REFERENCES orders (id),
    rider_id     UUID        NOT NULL REFERENCES riders (id),
    offer_id     UUID REFERENCES rider_offers (id),
    status       VARCHAR(32) NOT NULL,
    assigned_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    completed_at TIMESTAMPTZ,
    CONSTRAINT chk_assignments_status CHECK (status IN ('ACTIVE', 'COMPLETED', 'CANCELLED'))
);

-- Hard database guarantee: an order can never have more than one ACTIVE assignment.
CREATE UNIQUE INDEX uk_assignments_active_order
    ON assignments (order_id)
    WHERE status = 'ACTIVE';

CREATE INDEX idx_assignments_rider_status ON assignments (rider_id, status);
