
-- Phase 6: Allow expired rider offers to be created again

-- Step 1: Remove the old unique constraint.
-- This constraint prevented the same rider from receiving
-- another offer for the same order after expiry.

ALTER TABLE rider_offers
DROP CONSTRAINT IF EXISTS uk_rider_offers_order_rider;


-- Step 2: Allow only one PENDING offer for the same
-- order and rider combination.

CREATE UNIQUE INDEX IF NOT EXISTS uk_rider_offers_order_rider_pending
ON rider_offers (order_id, rider_id)
WHERE status = 'PENDING';


-- Step 3: Keep the existing database guarantee:
-- At most one PENDING offer per order.
-- Existing index: uk_rider_offers_pending_order
