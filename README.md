# Mini Payment Orchestrator

A portfolio-grade payment orchestration service inspired by platforms like Juspay's Hyperswitch, built with **Java 21, Spring Boot 3.4, PostgreSQL 16, Flyway, and Redis**.

Merchants integrate with **one** idempotent payment API while the orchestrator handles state transitions, smart routing by sliding-window success rate, circuit breakers, exponential-backoff retries, fallbacks, concurrency-safe refunds, and signed transactional-outbox webhooks.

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

## Quickstart

### Prerequisites
- Docker & Docker Compose
- (Optional for local builds without Docker) Java 21+

### Start Everything
```bash
docker-compose up --build
```

The API will be available at `http://localhost:8080`:
- Swagger UI: `http://localhost:8080/swagger-ui.html`
- Health & Metrics: `http://localhost:8080/actuator/health`, `http://localhost:8080/actuator/prometheus`
- Dev Merchant API Key (seeded by Flyway `V2`): `orch_test_merchant_1`
- Dev Admin API Key: `admin_dev_key_change_in_prod`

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
./mvnw test -Dtest="*Test"   # Run specific test classes
```

### k6 Concurrent Idempotency Load Test
With the stack running via `docker-compose up`:
```bash
k6 run loadtest/k6-idempotency.js
```
The script drives 20 concurrent VUs against 5 shared `Idempotency-Key` buckets for 20 seconds and asserts `duplicate_payment_errors == 0` and `p(95) < 500ms`.
*(Run `k6 run loadtest/k6-idempotency.js` against a live `docker-compose up` stack to record environment-specific RPS and p95 latency.)*

---

## Design Decisions and Tradeoffs

- **PostgreSQL as ACID source of truth + Redis as fail-open cache/rate-limiter:** Idempotency uniqueness (`UNIQUE(merchant_id, idempotency_key)`), state transitions, refund reservations, and outbox events all commit in PostgreSQL. Redis accelerates idempotency replays and enforces per-merchant rate limits via atomic Lua scripts, failing open if unavailable.
- **Short DB transactions around external processor calls:** `OrchestrationEngine.execute()` runs outside any open PostgreSQL transaction so slow processors or retry backoffs never exhaust HikariCP connections.
- **Crash-safe processor calls:** Every attempt is persisted as `PENDING` with a deterministic `attempt_reference` before calling the processor, enabling idempotent crash recovery.
- **Two-phase refund reservation:** `PESSIMISTIC_WRITE` (`SELECT ... FOR UPDATE`) reserves `refunded_amount` in <1ms before calling the processor, preventing concurrent over-refunds without holding DB locks across network I/O.
- **Transactional Outbox with `FOR UPDATE SKIP LOCKED`:** Guarantees at-least-once, multi-replica-safe webhook delivery with HMAC-SHA256 (`<timestamp>.<payload>`) signatures and dead-lettering.

See [docs/DECISIONS.md](docs/DECISIONS.md) for deep dives and [docs/INTERVIEW_NOTES.md](docs/INTERVIEW_NOTES.md) for 35 phase-by-phase interview Q&As.
