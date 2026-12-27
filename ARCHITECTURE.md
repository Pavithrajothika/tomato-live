# Tomato Live – System Architecture

## 1. Introduction

Tomato Live is designed as a modular monolithic backend application for food order management, asynchronous rider dispatch, and real-time delivery tracking.

The application uses Spring Boot with PostgreSQL, Redis, and RabbitMQ.

The architecture separates business responsibilities into modules while keeping them within one deployable application.

## 2. High-Level Architecture

```mermaid
flowchart TD
    C[Customer]
    R[Restaurant]
    D[Rider]
    API[Spring Boot REST API]

    AUTH[Authentication Module]
    ORDER[Order Module]
    PAY[Payment Module]
    RIDER[Rider Module]
    DISPATCH[Dispatch Module]
    TRACK[Tracking Module]

    DB[(PostgreSQL)]
    REDIS[(Redis)]
    MQ[(RabbitMQ)]

    C --> API
    R --> API
    D --> API

    API --> AUTH
    API --> ORDER
    API --> PAY
    API --> RIDER
    API --> TRACK

    ORDER --> DB
    PAY --> DB
    AUTH --> DB
    RIDER --> DB

    RIDER --> REDIS
    ORDER --> DB

    ORDER --> DISPATCH
    DISPATCH --> MQ
    MQ --> DISPATCH
    DISPATCH --> DB
    DISPATCH --> REDIS

    RIDER --> TRACK
    TRACK --> C
```

## 3. Application Modules

### 3.1 Authentication Module

Package: `com.tomato.auth`

Responsibilities:

- User registration and login.
- JWT token generation and validation.
- Authentication filter.
- Current authenticated user handling.
- Role-based access control.

Supported roles:

- CUSTOMER
- RESTAURANT
- RIDER
- ADMIN

### 3.2 Order Module

Package: `com.tomato.order`

Responsibilities:

- Create orders.
- Retrieve order information.
- Validate order status transitions.
- Handle idempotency keys.
- Persist order-related outbox events.

Order state machine:

```text
PLACED → ACCEPTED → READY → PICKED_UP → DELIVERED
```

The state machine ensures that invalid order transitions are rejected.

#### Idempotency

The order creation API uses an `Idempotency-Key` header.

The system stores the key and request hash to prevent duplicate order creation when a client retries the same request.

### 3.3 Payment Module

Package: `com.tomato.payment`

Responsibilities:

- Receive payment webhooks.
- Verify webhook signatures.
- Validate event timestamps.
- Prevent duplicate webhook processing.
- Update payment and order payment status.

Webhook signature verification uses HMAC-SHA256.

The event ID is stored with a uniqueness constraint to support idempotent webhook processing.

### 3.4 Rider Module

Package: `com.tomato.rider`

Responsibilities:

- Rider profile management.
- Rider availability.
- Rider location updates.
- Rider capacity information.
- Nearby rider lookup.

Redis GEO is used for geospatial rider location operations.

Rider heartbeat information uses a TTL-based Redis key. Riders without a recent heartbeat are treated as offline.

### 3.5 Dispatch Module

Package: `com.tomato.dispatch`

Responsibilities:

- Consume order dispatch messages.
- Find eligible nearby riders.
- Create rider offers.
- Process rider offer acceptance.
- Handle offer expiry.
- Retry dispatch when required.

#### Dispatch workflow

```mermaid
sequenceDiagram
    participant Restaurant
    participant OrderAPI
    participant DB as PostgreSQL
    participant Relay as Outbox Relay
    participant MQ as RabbitMQ
    participant Worker as Dispatch Worker
    participant Redis
    participant Rider

    Restaurant->>OrderAPI: Update order to READY
    OrderAPI->>DB: Save order and outbox event
    Relay->>DB: Read pending outbox events
    Relay->>MQ: Publish dispatch message
    MQ->>Worker: Deliver message
    Worker->>Redis: Find nearby eligible riders
    Worker->>DB: Create rider offer
    Rider->>OrderAPI: Fetch available offers
    Rider->>OrderAPI: Accept offer
    OrderAPI->>DB: Create assignment and update load
```

#### Reliability mechanisms

- RabbitMQ for asynchronous processing.
- Outbox pattern for reliable event publication.
- Offer expiry scheduler.
- Retry scheduler for ready orders.
- Database constraints to protect assignment consistency.
- Rider capacity checks to prevent over-assignment.

### 3.6 Tracking Module

Package: `com.tomato.tracking`

Responsibilities:

- Subscribe customers to order tracking.
- Maintain active SSE connections.
- Publish rider location events.
- Remove completed or failed connections.

Endpoint:

```http
GET /api/orders/{id}/track
```

The endpoint checks order access before allowing a customer to subscribe.

Tracking events are delivered using Server-Sent Events.

## 4. Database Architecture

Database: PostgreSQL

Important tables include:

- users
- orders
- order_items
- idempotency key records
- outbox_events
- payments
- webhook_events
- riders
- rider_offers
- assignments

Database migrations are managed using Flyway.

Migration files:

```text
V1__init_extensions.sql
V2__create_users_table.sql
V3__create_orders_and_support_tables.sql
V4__create_payments_and_webhook_events.sql
V5__create_riders_offers_assignments.sql
V6__allow_rider_reoffers_after_expiry.sql
```

Database constraints and indexes help maintain data integrity and support dispatch queries.

## 5. Redis Architecture

Redis is used for rider location and heartbeat management.

Key:

```text
riders:locations
```

This Redis GEO key stores rider location information.

Heartbeat key pattern:

```text
riders:last_seen:{riderId}
```

The heartbeat key uses a TTL of 60 seconds.

This helps identify riders who are no longer actively sending location updates.

## 6. RabbitMQ Architecture

RabbitMQ handles asynchronous dispatch events.

Configured topology:

- `tomato.dispatch.exchange`
- `tomato.dispatch.queue`
- `tomato.dispatch.retry.queue`
- `tomato.dispatch.dlx`
- `tomato.dispatch.dlq`

The retry queue uses a TTL-based dead-letter flow to return messages to the main dispatch queue.

The dispatch worker processes events outside the HTTP request lifecycle.

## 7. Concurrency and Data Integrity

The dispatch workflow must prevent:

- One order being assigned to multiple riders.
- Rider capacity from being exceeded.
- Duplicate processing of payment webhook events.
- Duplicate order creation for the same idempotency key.

The implementation uses transactional persistence, database uniqueness constraints, and capacity validation.

## 8. Security Architecture

Security is implemented using Spring Security and JWT.

Main security responsibilities:

- Authenticate requests using JWT.
- Enforce role-based access.
- Validate ownership before accessing order information.
- Protect rider and administrative operations.
- Verify payment webhook signatures.

Sensitive configuration values must be supplied through environment variables.

## 9. Deployment Architecture

Docker Compose is used to run the application and infrastructure services.

Main services:

- Spring Boot application
- PostgreSQL
- Redis
- RabbitMQ

The application is designed as one deployable backend with separate internal modules.

## 10. Future Improvements

Potential improvements include:

- Complete automated dispatch concurrency testing.
- Load testing with simulated orders and riders.
- Enhanced ETA calculation.
- Multi-rider batching and route optimization.
- Additional monitoring and observability.
- AI-based customer support integration.

These improvements should be considered future work unless their implementation and verification are completed.