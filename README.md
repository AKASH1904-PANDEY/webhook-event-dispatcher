# Rate-Limited Webhook & Event Dispatcher Service

[![CI](https://github.com/AKASH1904-PANDEY/webhook-event-dispatcher/actions/workflows/ci.yml/badge.svg)](https://github.com/AKASH1904-PANDEY/webhook-event-dispatcher/actions/workflows/ci.yml)

A local-first, zero-cost Spring Boot 3.4 service in Java 17 that accepts webhook events with per-client rate limiting, durable idempotency deduplication, HMAC-SHA256 payload signing, asynchronous exponential-backoff delivery retries, and a Dead-Letter Queue (DLQ) with replay support.

## Architecture

```mermaid
flowchart LR
    Client["Client / Producer"] -->|"POST /api/v1/events<br/>X-Client-Id + Idempotency-Key"| Ingest["EventIngestionController"]
    Ingest --> RateLimit["RateLimiterService<br/>(Per-Client Token Bucket)"]
    RateLimit -->|"Exhausted"| Http429["429 Too Many Requests<br/>Retry-After"]
    RateLimit -->|"Allowed"| Idem["IdempotencyService<br/>(DB Unique Constraint)"]
    Idem -->|"Duplicate"| Http409["409 Conflict"]
    Idem -->|"New Event"| Sign["SignatureService<br/>(HMAC-SHA256)"]
    Sign --> DB[("H2 (PostgreSQL Mode)<br/>or PostgreSQL")]
    Ingest -->|"202 Accepted"| Client

    Worker["WebhookDispatcherService<br/>(@Scheduled + ExecutorService)"] -->|"Claim PENDING / RETRYING"| DB
    Worker -->|"POST + X-Webhook-Signature<br/>(Outside DB Transaction)"| Target["Subscriber Webhook Endpoint"]
    Target -->|"2xx"| Delivered["Mark DELIVERED<br/>+ Record DeliveryAttempt"]
    Target -->|"Non-2xx / Timeout"| Retry{"Attempt < maxAttempts?"}
    Retry -->|"Yes"| Backoff["BackoffCalculator<br/>Schedule RETRYING"]
    Retry -->|"No"| DLQ["Move to Dead-Letter Queue<br/>(UNRESOLVED)"]
    DLQ -->|"POST /api/v1/dlq/{id}/replay"| DB
    Actuator["/actuator/health & /actuator/metrics"] -.-> DB
```

## Key Engineering Highlights

- **Per-Client Token Bucket Rate Limiter** — Pure Java, thread-safe (`ConcurrentHashMap` with per-bucket synchronization), fractional refill math using an injectable `Clock`, returns `429 Too Many Requests` with `Retry-After`, `X-RateLimit-Limit`, and `X-RateLimit-Remaining` headers.
- **Durable Idempotency** — `Idempotency-Key` scoped per `X-Client-Id`, backed by the database unique constraint `uk_event_records_client_idempotency` so concurrent duplicate requests safely resolve to `409 Conflict`.
- **HMAC-SHA256 Signing** — Canonical JSON payloads signed with `sha256=<64-char-lowercase-hex>` in `X-Webhook-Signature` and verified in constant time via `MessageDigest.isEqual`.
- **Safe Async Dispatching** — `@Scheduled` poller claims due events in a short transaction, executes outbound HTTP delivery via Java 17 `HttpClient` on a bounded `ExecutorService` **outside** database transactions, and records every attempt outcome.
- **Exponential Backoff & DLQ Replay** — Failed/timed-out events retry with capped exponential backoff until `maxAttempts` is reached, then transition to `dead_letter_events`. Replaying a DLQ entry preserves monotonic `attemptNumber` values and cleanly updates the existing DLQ row if retries exhaust again.
- **PostgreSQL-Portable Schema** — `UUID` primary keys, `TEXT` payload columns, UTC `Instant` timestamps, explicit foreign keys, unique constraints, and indexes running on H2 in `MODE=PostgreSQL`.
- **Structured Error Responses** — `@RestControllerAdvice` returns consistent JSON error payloads (including field-level validation errors) without leaking stack traces or signing secrets.

## Tech Stack

- **Language & Build:** Java 17, Apache Maven
- **Framework:** Spring Boot `3.4.5` (Web, Validation, Data JPA, Actuator)
- **Database:** H2 file-backed (local default, `MODE=PostgreSQL`; portable to PostgreSQL)
- **Testing:** JUnit 5, Spring Boot Test, MockMvc, `@DataJpaTest`, `@MockitoBean`

## Package Structure

```text
src/main/java/com/webhookdispatcher/
├── WebhookDispatcherApplication.java
├── config/          # AppConfig, RateLimitProperties, DispatcherProperties, DispatcherConfig
├── controller/      # SubscriptionController, EventIngestionController, DlqController
├── dispatcher/      # WebhookDispatcherService, BackoffCalculator, JdkWebhookHttpClient
├── dto/             # Request/Response Java records with Jakarta Validation
├── entity/          # WebhookSubscription, EventRecord, DeliveryAttempt, DeadLetterEvent + enums
├── exception/       # GlobalExceptionHandler, ErrorResponse, domain exceptions
├── ratelimit/       # RateLimiterService, RateLimitResult
├── repository/      # Spring Data JPA repositories
└── service/         # SubscriptionService, EventIngestionService, IdempotencyService, SignatureService, DlqService
```

## API Reference

| Method | Endpoint | Description | Success / Key Status Codes |
|---|---|---|---|
| `POST` | `/api/v1/subscriptions` | Register a webhook subscription (`secretKey` omitted in response) | `201`, `400`, `409` |
| `GET` | `/api/v1/subscriptions` | List subscriptions (`?clientId=&activeOnly=`) | `200` |
| `GET` | `/api/v1/subscriptions/{id}` | Fetch a subscription by ID | `200`, `404` |
| `PATCH` | `/api/v1/subscriptions/{id}/status` | Activate or pause a subscription (`{"active": false}`) | `200`, `400`, `404` |
| `DELETE` | `/api/v1/subscriptions/{id}` | Delete a subscription (if unreferenced) | `204`, `404`, `409` |
| `POST` | `/api/v1/events` | Ingest event (requires `X-Client-Id` and `Idempotency-Key` headers) | `202`, `400`, `404`, `409`, `429` |
| `POST` | `/api/v1/events/publish` | Fan-out publish to all matching active subscriptions (exact + `"*"`) of caller | `202`, `400`, `409`, `429` |
| `GET` | `/api/v1/events/{id}` | Get event status and ordered delivery attempt history | `200`, `404` |
| `GET` | `/api/v1/dlq` | List DLQ entries (`?status=&clientId=&page=&size=`) | `200` |
| `GET` | `/api/v1/dlq/{id}` | Inspect a single DLQ entry | `200`, `404` |
| `POST` | `/api/v1/dlq/{id}/replay` | Re-queue an `UNRESOLVED` DLQ event with a fresh retry budget | `200`, `404`, `409` |
| `POST` | `/api/v1/dlq/{id}/discard` | Mark an `UNRESOLVED` DLQ event as `DISCARDED` | `200`, `404`, `409` |
| `GET` | `/actuator/health` | Service and database health status | `200` |
| `GET` | `/actuator/metrics` | Available Micrometer metrics (`/actuator/metrics/{name}` for details) | `200` |

### Custom Micrometer Metrics

- `webhook.events.ingested` — Total events queued for delivery
- `webhook.events.fanout` — Total topic-based fan-out publishes accepted
- `webhook.events.rate_limited` — Total requests rejected with HTTP `429`
- `webhook.events.duplicate` — Total duplicate `Idempotency-Key` rejections (`409`)
- `webhook.dispatch.success` / `webhook.dispatch.failure` / `webhook.dispatch.timeout` — Outbound attempt outcomes
- `webhook.dispatch.duration` — Outbound HTTP delivery latency timer
- `webhook.dispatch.dlq` — Total events transitioned to the DLQ
- `webhook.dlq.unresolved` — Live gauge of `UNRESOLVED` DLQ entries

### Outbound Delivery Headers

Every outbound webhook `POST` includes:

- `Content-Type: application/json`
- `X-Webhook-Signature: sha256=<hmac-sha256-hex>`
- `X-Webhook-Event-Type: <eventType>`
- `X-Webhook-Event-Id: <uuid>`
- `X-Webhook-Delivery-Attempt: <attemptNumber>`

## Quickstart (Windows PowerShell)

### Prerequisites
- Java 17+ (`java -version`)
- Apache Maven 3.9+ (`mvn -version`)

### Run Locally

```powershell
# Start the service on http://localhost:8080
mvn spring-boot:run
```

> **H2 Console:** `http://localhost:8080/h2-console`  
> JDBC URL: `jdbc:h2:file:./data/webhookdb` | Username: `sa` | Password: *(empty)*

### Run Automated Tests

```powershell
mvn test
```

### Run Live Smoke Test

With the service running on port `8080`:

```powershell
.\scripts\smoke-test.ps1
```

You can also target a custom URL or burst count:

```powershell
.\scripts\smoke-test.ps1 -BaseUrl "http://localhost:8080" -BurstCount 12
```

## Configuration (`src/main/resources/application.yml`)

| Property | Default | Description |
|---|---|---|
| `app.ratelimit.capacity` | `10` | Maximum burst tokens per client |
| `app.ratelimit.refill-tokens` | `10` | Tokens refilled per `refill-period` |
| `app.ratelimit.refill-period` | `1m` | Token bucket refill window |
| `app.dispatcher.enabled` | `true` | Enables `@Scheduled` background polling |
| `app.dispatcher.poll-interval-ms` | `5000` | Delay between dispatch polling cycles |
| `app.dispatcher.batch-size` | `20` | Max due events claimed per poll cycle |
| `app.dispatcher.worker-threads` | `4` | Fixed thread pool size for outbound HTTP calls |
| `app.dispatcher.connect-timeout` | `3s` | HTTP connection timeout |
| `app.dispatcher.read-timeout` | `5s` | Per-request HTTP read timeout |
| `app.dispatcher.initial-backoff` | `5s` | Delay after the first failed attempt |
| `app.dispatcher.backoff-multiplier` | `2.0` | Exponential backoff multiplier |
| `app.dispatcher.max-backoff` | `5m` | Upper bound on retry delay |
| `app.dispatcher.max-response-body-length` | `1000` | Max stored response body chars per attempt |

## Switching to PostgreSQL

The schema is portable to PostgreSQL. Add the PostgreSQL JDBC driver dependency to `pom.xml` and override the datasource:

```yaml
spring:
  datasource:
    url: jdbc:postgresql://localhost:5432/webhookdb
    driver-class-name: org.postgresql.Driver
    username: postgres
    password: ${DB_PASSWORD}
```

## Production Hardening Roadmap

- Add random jitter to `BackoffCalculator` to prevent retry storms across many failing subscribers.
- Move token-bucket state to Redis when running multiple dispatcher replicas horizontally.
- Use `SELECT ... FOR UPDATE SKIP LOCKED` (PostgreSQL) or optimistic `@Version` locking for multi-instance event claiming.
- Add timestamped signing (`t=<unix>,v1=<hmac>`) for outbound webhook replay-window protection.
- Encrypt `webhook_subscriptions.secret_key` at rest using KMS/envelope encryption.
