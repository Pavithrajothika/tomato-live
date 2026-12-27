# Tomato Live – Real-Time Food Order Dispatch & Tracking

## Overview

Tomato Live is a backend application designed to manage food orders, process rider assignments asynchronously, and provide real-time delivery tracking.

The system is built using Java 21 and Spring Boot. It uses PostgreSQL for persistent storage, Redis for rider location management, and RabbitMQ for asynchronous dispatch processing.

## Key Features

- JWT-based authentication and role-based access control.
- Customer, restaurant, rider, and admin roles.
- Order creation with idempotency support.
- Order lifecycle and status validation.
- Payment webhook integration with HMAC-SHA256 signature verification.
- Asynchronous order dispatch using RabbitMQ.
- Rider location updates using Redis GEO.
- Nearest available rider selection.
- Rider offer expiration and retry handling.
- Rider capacity and assignment management.
- Real-time order tracking using Server-Sent Events (SSE).
- Centralized exception handling.
- API documentation using OpenAPI/Swagger.

## Technology Stack

| Component | Technology |
|---|---|
| Language | Java 21 |
| Backend | Spring Boot |
| Build Tool | Maven |
| Database | PostgreSQL |
| Cache and Geolocation | Redis |
| Message Broker | RabbitMQ |
| Authentication | JWT |
| API Documentation | OpenAPI / Swagger |
| Real-time Tracking | Server-Sent Events |
| Containerization | Docker & Docker Compose |

## System Architecture

The application follows a modular monolithic architecture.

Main modules:

- Authentication and User Management
- Order Management
- Payment Processing
- Rider Management
- Dispatch Management
- Live Tracking

See [ARCHITECTURE.md](ARCHITECTURE.md) for detailed architecture and workflows.

## Prerequisites

- Java 21
- Maven
- Docker Desktop
- Git

## Getting Started

### 1. Clone the repository

```bash
git clone <YOUR_GITHUB_REPOSITORY_URL>
cd intern
```

### 2. Configure environment variables

Copy `.env.example` to `.env` and configure the required values.

Do not commit `.env` or production secrets to GitHub.

### 3. Start infrastructure and application

```bash
docker compose up -d --build
```

Check running containers:

```bash
docker compose ps
```

### 4. Access the application

Application:

```text
http://localhost:8080
```

Swagger UI:

```text
http://localhost:8080/swagger-ui/index.html
```

## API Overview

| Method | Endpoint | Purpose |
|---|---|---|
| POST | `/api/auth/register` | Register a user |
| POST | `/api/auth/login` | Authenticate a user |
| GET | `/api/users/me` | Get current user |
| GET | `/api/admin/users` | Admin user management |
| POST | `/api/orders` | Create an order |
| GET | `/api/orders/{id}` | Get order details |
| POST | `/api/orders/{id}/status` | Update order status |
| POST | `/api/payments/webhook` | Process payment webhook |
| GET | `/api/riders/{id}` | Get rider profile |
| POST | `/api/riders/{id}/location` | Update rider location |
| GET | `/api/riders/{id}/offers` | Get rider offers |
| POST | `/api/riders/{id}/offers/{offerId}/accept` | Accept an offer |
| GET | `/api/orders/{id}/track` | Subscribe to live tracking |

For request and response details, refer to Swagger UI.

## Order Lifecycle

```text
PLACED
   |
   v
ACCEPTED
   |
   v
READY
   |
   v
PICKED_UP
   |
   v
DELIVERED
```

Order status transitions are validated by the order state machine.

## Asynchronous Dispatch

When an order becomes READY, an outbox event is created. The outbox relay publishes the dispatch event to RabbitMQ.

The dispatch worker processes the event and searches for an eligible nearby rider. An offer is created for the selected rider. If the offer expires, the system can retry with another rider.

## Real-Time Tracking

Riders submit location updates through the rider location API. The tracking service publishes location events to connected customers using Server-Sent Events (SSE).

## Testing

Run unit and integration tests:

```bash
mvn test
```

Build without running tests:

```bash
mvn clean package -DskipTests
```

Note: The complete test suite should be run successfully before considering the project fully verified.

## Project Structure

```text
src/
├── main/
│   ├── java/com/tomato/
│   │   ├── auth/
│   │   ├── common/
│   │   ├── config/
│   │   ├── dispatch/
│   │   ├── order/
│   │   ├── payment/
│   │   ├── restaurant/
│   │   ├── rider/
│   │   ├── tracking/
│   │   └── user/
│   └── resources/
│       └── db/migration/
└── test/
    └── java/com/tomato/
```

## Current Development Status

Core authentication, order management, payment webhook, rider management, asynchronous dispatch, and SSE tracking modules have been implemented.

Further work includes completing test verification, additional reliability checks, documentation review, and deployment validation.

## License

Add an appropriate license before distributing this project publicly.