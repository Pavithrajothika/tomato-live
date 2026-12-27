-- Phase 1 baseline migration.
-- Domain tables (users, restaurants, riders, orders, payments, offers, assignments,
-- idempotency_keys, webhook_events, outbox_events) are added in subsequent phases.

CREATE EXTENSION IF NOT EXISTS "pgcrypto";
