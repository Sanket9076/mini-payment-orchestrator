# Mini Payment Orchestrator

[![CI](https://github.com/Sanket9076/mini-payment-orchestrator/actions/workflows/ci.yml/badge.svg)](https://github.com/Sanket9076/mini-payment-orchestrator/actions/workflows/ci.yml)
![Java](https://img.shields.io/badge/Java-21-orange)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.4.1-brightgreen)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-blue)
![Redis](https://img.shields.io/badge/Redis-7-red)
![React](https://img.shields.io/badge/Dashboard-React%20%2B%20Vite-61dafb)
![License](https://img.shields.io/badge/License-MIT-lightgrey)

A portfolio-grade payment orchestration engine inspired by platforms like **Juspay's Hyperswitch**.  
Merchants integrate with **one** idempotent payment API while the orchestrator handles state machines, smart routing by sliding-window success rate, circuit breakers, exponential-backoff retries, fallbacks, concurrency-safe refunds, signed transactional-outbox webhooks, and per-merchant rate limiting.

---

## Key Engineering Highlights

- **Race-Safe Idempotency:** `UNIQUE (merchant_id, idempotency_key)` in PostgreSQL + isolated `TransactionTemplate` + canonical SHA-256 payload hashing (`422 IDEMPOTENCY_CONFLICT` on mismatch) + fail-open Redis read cache.
- **Explicit State Machine & Audit Log:** Centralized `PaymentStateMachine` (`CREATED → PROCESSING → SUCCESS/FAILED → PARTIALLY_REFUNDED → REFUNDED`), `@Version` optimistic locking, and an immutable `payment_events` table.
- **Smart Routing & Resilience:** Sliding-window success-rate ranking, per-processor `CircuitBreaker` (`CLOSED → OPEN → HALF_OPEN`), exponential backoff + full jitter for retryable failures (`TIMEOUT`, `ERROR_5XX`, `SOFT_DECLINE`), and fail-fast on `HARD_DECLINE`.
- **Crash-Safe Processor Calls:** Persists `PENDING` `payment_attempts` with a deterministic `attempt_reference` *before* calling external processors outside any long DB transaction.
- **Concurrency-Safe Refunds:** Two-phase `refunded_amount` reservation under `SELECT ... FOR UPDATE` (`PESSIMISTIC_WRITE`) + DB `CHECK (refunded_amount <= amount)` prevents over-refunds under concurrent requests.
- **Transactional Outbox Webhooks:** Writes `outbox_events` in the same ACID transaction as state changes; background worker claims due rows via `FOR UPDATE SKIP LOCKED`, signs `<timestamp>.<payload>` with HMAC-SHA256, retries with backoff, and dead-letters after max attempts.
- **Per-Merchant Rate Limiting:** Atomic Redis Lua `INCR` + `EXPIRE` returning `429 RATE_LIMIT_EXCEEDED` with `Retry-After: 1` (fails open on Redis outage).

---

## Architecture

```mermaid
flowchart LR
    M["Merchant Client"] -->|"X-API-Key + Idempotency-Key"| API["API Layer<br/>(RequestId, Auth, RateLimit)"]
    API -->|"Cache & Rate Limit"| REDIS[("Redis 7")]
    API -->|"Orchestrate"| SVC["Payment & Refund Services"]
    SVC -->|"ACID State + Outbox"| PG[("PostgreSQL 16")]
    SVC -->|"Best Success Rate"| RT["Smart Router &<br/>Circuit Breaker"]
    RT -->|"Attempt + Idempotency Ref"| PA["ProcessorA"]
    RT -->|"Fallback"| PB["ProcessorB"]
    RT -->|"Fallback"| PC["ProcessorC"]
    PG -->|"FOR UPDATE SKIP LOCKED"| WH["Outbox Webhook Worker<br/>(HMAC-SHA256)"]
    WH -->|"At-least-once POST"| MWH["Merchant Webhook URL"]
```

---

## API Reference

| Method | Endpoint | Auth | Description |
| :--- | :--- | :--- | :--- |
| `POST` | `/v1/payments` | Merchant `X-API-Key` | Create & orchestrate payment (`Idempotency-Key` required) |
| `GET` | `/v1/payments/{id}` | Merchant `X-API-Key` | Fetch payment details & status |
| `GET` | `/v1/payments` | Merchant `X-API-Key` | Paginated merchant transactions |
| `GET` | `/v1/payments/{id}/events` | Merchant `X-API-Key` | Append-only state transition timeline |
| `GET` | `/v1/payments/{id}/attempts` | Merchant `X-API-Key` | Per-processor attempt history |
| `POST` | `/v1/payments/{id}/refunds` | Merchant `X-API-Key` | Full or partial refund (`Idempotency-Key` required) |
| `POST` | `/v1/webhooks` | Merchant `X-API-Key` | Register webhook URL (returns HMAC secret) |
| `GET` | `/v1/webhooks` | Merchant `X-API-Key` | List registered webhooks (masked secret) |
| `GET` | `/admin/processors` | Admin `X-API-Key` | View processor configs, success rates & circuit breakers |
| `PUT` | `/admin/processors/{name}/config` | Admin `X-API-Key` | Reconfigure mock processor behavior at runtime |
| `GET` | `/actuator/health`, `/actuator/prometheus` | Public | Health & Micrometer metrics |

---

## Quickstart

### Prerequisites
- Docker & Docker Compose
- (Optional for local builds without Docker) Java 21+ & Node 20+

### Start Full Stack
```bash
docker-compose up --build
```

- **React Dashboard:** http://localhost:3000
- **Swagger UI:** http://localhost:8080/swagger-ui.html
- **Actuator Health / Prometheus:** http://localhost:8080/actuator/health
- **Dev Merchant API Key (seeded via Flyway `V2`):** `orch_test_merchant_1`
- **Dev Admin API Key:** `admin_dev_key_change_in_prod`

---

## Example `curl` Requests

### 1. Create a Payment (Idempotent)
```bash
curl -s -X POST http://localhost:8080/v1/payments \
  -H "Content-Type: application/json" \
  -H "X-API-Key: orch_test_merchant_1" \
  -H "Idempotency-Key: order-1001-attempt-1" \
  -d '{
    "amount": 2599,
    "currency": "USD",
    "merchantReference": "order-1001",
    "paymentMethodToken": "tok_visa_4242"
  }' | jq
```

Re-sending the exact same request returns `200 OK` with `X-Idempotent-Replayed: true` and the original payment ID. Sending a different payload with the same `Idempotency-Key` returns `422 Unprocessable Entity` (`IDEMPOTENCY_CONFLICT`).

### 2. Inspect Payment, Audit Events, and Processor Attempts
```bash
curl -s http://localhost:8080/v1/payments/<PAYMENT_ID> -H "X-API-Key: orch_test_merchant_1" | jq
curl -s http://localhost:8080/v1/payments/<PAYMENT_ID>/events -H "X-API-Key: orch_test_merchant_1" | jq
curl -s http://localhost:8080/v1/payments/<PAYMENT_ID>/attempts -H "X-API-Key: orch_test_merchant_1" | jq
```

### 3. Partial / Full Refund
```bash
curl -s -X POST http://localhost:8080/v1/payments/<PAYMENT_ID>/refunds \
  -H "Content-Type: application/json" \
  -H "X-API-Key: orch_test_merchant_1" \
  -H "Idempotency-Key: refund-1001-part-1" \
  -d '{"amount": 1000, "reason": "Partial item return"}' | jq
```

### 4. Register a Webhook Endpoint
```bash
curl -s -X POST http://localhost:8080/v1/webhooks \
  -H "Content-Type: application/json" \
  -H "X-API-Key: orch_test_merchant_1" \
  -d '{"url": "https://webhook.site/your-uuid"}' | jq
```

### 5. Inspect & Reconfigure Mock Processors (Admin)
```bash
curl -s http://localhost:8080/admin/processors -H "X-API-Key: admin_dev_key_change_in_prod" | jq

curl -s -X PUT http://localhost:8080/admin/processors/ProcessorA/config \
  -H "Content-Type: application/json" \
  -H "X-API-Key: admin_dev_key_change_in_prod" \
  -d '{"successRate": 0.0, "minLatencyMs": 10, "maxLatencyMs": 20, "timeoutProbability": 1.0}' | jq
```

---

## Testing & Load Testing

### Unit & Testcontainers Integration Tests
```bash
./mvnw test                  # Unit tests + Testcontainers integration tests (requires Docker)
```
GitHub Actions CI ([`.github/workflows/ci.yml`](.github/workflows/ci.yml)) runs the full unit + Testcontainers integration suite and React dashboard build on every push to `main`.

### k6 Concurrent Idempotency Load Test
With the stack running via `docker-compose up`:
```bash
k6 run loadtest/k6-idempotency.js
```
Drives 20 concurrent VUs against 5 shared `Idempotency-Key` buckets for 20 seconds and asserts `duplicate_payment_errors == 0` and `p(95) < 500ms`.

---

## Design Decisions and Tradeoffs

- **PostgreSQL as ACID source of truth + Redis as fail-open cache/rate-limiter:** Idempotency uniqueness (`UNIQUE(merchant_id, idempotency_key)`), state transitions, refund reservations, and outbox events all commit in PostgreSQL.
- **Short DB transactions around external processor calls:** `OrchestrationEngine.execute()` runs outside any open PostgreSQL transaction so slow processors or retry backoffs never exhaust HikariCP connections.
- **Crash-safe processor calls:** Every attempt is persisted as `PENDING` with a deterministic `attempt_reference` before calling the processor, enabling idempotent crash recovery.
- **Two-phase refund reservation:** `PESSIMISTIC_WRITE` (`SELECT ... FOR UPDATE`) reserves `refunded_amount` in <1ms before calling the processor, preventing concurrent over-refunds without holding DB locks across network I/O.
- **Transactional Outbox with `FOR UPDATE SKIP LOCKED`:** Guarantees at-least-once, multi-replica-safe webhook delivery with HMAC-SHA256 (`<timestamp>.<payload>`) signatures and dead-lettering.

See [docs/DECISIONS.md](docs/DECISIONS.md) for deep dives and [docs/INTERVIEW_NOTES.md](docs/INTERVIEW_NOTES.md) for 35 phase-by-phase interview Q&As.
