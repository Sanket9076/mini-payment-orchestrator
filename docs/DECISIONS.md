# Architecture & Design Decisions

This document records the reasoning and tradeoffs behind non-obvious architectural decisions in the Mini Payment Orchestrator.

---

## 1. Idempotency & Race-Condition Safety
- **Decision:** Enforce `UNIQUE (merchant_id, idempotency_key)` directly on `payments` and `refunds`, backed by a fail-open Redis cache (`IdempotencyCacheService`) and an isolated `TransactionTemplate` for the initial insert.
- **Why:** A naive check-then-insert (`SELECT` then `INSERT`) has a TOCTOU race condition under concurrent duplicate requests. Catching `DataIntegrityViolationException` inside an outer `@Transactional` method also fails in Hibernate because the exception marks the current transaction rollback-only. Using `TransactionTemplate` isolates the insert so a concurrent loser rolls back cleanly and immediately fetches the winning row.
- **Payload mismatch:** We hash canonical fields (`amount|currency|merchantReference|paymentMethodToken`) with SHA-256 rather than raw JSON bytes so harmless whitespace/key-ordering differences do not trigger false `422 Unprocessable Entity` conflicts.

## 2. State Machine & Optimistic Locking
- **Decision:** Centralize all legal transitions in `PaymentStateMachine` (`EnumMap`), persist every transition in an append-only `payment_events` table, and guard `Payment` with JPA `@Version`.
- **Why:** Ad-hoc status updates scattered across services inevitably allow illegal transitions (e.g., `FAILED -> REFUNDED`) or silent lost updates under concurrency. Flushing the `Payment` update before writing `PaymentEvent` guarantees an optimistic lock conflict aborts before an audit row is written.

## 3. Crash Recovery: Processor Succeeded, Orchestrator Crashed Before Saving
- **The dangerous case:** The orchestrator sends `charge()` to `ProcessorA`, `ProcessorA` approves and debits the card, and the orchestrator process crashes (OOM/SIGKILL/network drop) before committing `SUCCESS` to PostgreSQL.
- **Decision:**
  1. Before calling the processor, `OrchestrationEngine` persists a `payment_attempts` row in `PENDING` status with a deterministic, stable `attempt_reference = UUID.nameUUIDFromBytes(paymentId + ":" + attemptNumber)`.
  2. `attempt_reference` is sent to the processor as its idempotency key (`ProcessorRequest.attemptReference`).
  3. The external processor call executes **outside** any long-running database transaction so HikariCP connections are never held across network I/O or retry backoffs.
- **Recovery approach:** A reconciliation/recovery worker (or manual replay) queries `payments` stuck in `PROCESSING` older than a threshold (e.g., 2 minutes) and inspects their latest `PENDING` `payment_attempts` row. Because `attempt_reference` was persisted *before* the call, re-sending `charge()` with the exact same `attempt_reference` hits the processor's idempotency store and returns the original `APPROVED` response + `processor_reference` without double-charging the customer, allowing the orchestrator to safely transition `PROCESSING -> SUCCESS`.

## 4. Retry vs. Fail-Fast & Circuit Breaker Semantics
- **Decision:** Retry with exponential backoff + full jitter **only** for `TIMEOUT`, `ERROR_5XX`, and `SOFT_DECLINE`. Fail fast on `HARD_DECLINE` (`stolen_card`, `expired_card`, `invalid_cvv`).
- **Why:** A hard decline is a definitive issuer/card rejection; retrying or failing over to another processor wastes latency, annoys the user, and increases fraud-scoring penalties. Similarly, `CircuitBreaker` only trips on infrastructure failures (`TIMEOUT`, `ERROR_5XX`)—a surge of bad cards from a merchant must not trip a healthy processor's circuit breaker.

## 5. Why PostgreSQL over MongoDB
- **Decision:** PostgreSQL 16 is the ACID source of truth.
- **Why:** Payment orchestration requires multi-row ACID transactions (updating `payments` + appending `payment_events` + writing `outbox_events`), strict relational constraints (`CHECK (refunded_amount <= amount)`, `UNIQUE (merchant_id, idempotency_key)`), row-level locks (`FOR UPDATE` / `SKIP LOCKED` for refunds and outbox polling), and optimistic concurrency (`@Version`).

## 6. Concurrency-Safe Refunds (Two-Phase Reservation)
- **Decision:** `RefundService` acquires a `PESSIMISTIC_WRITE` (`SELECT ... FOR UPDATE`) lock on the `payments` row in a short transaction to validate `refunded_amount + refundAmount <= amount`, increments `refunded_amount`, and inserts a `PROCESSING` `Refund` row. It then calls `processor.refund(...)` **outside** any DB lock, and finalizes (or releases the reservation on failure) in a second short locked transaction.
- **Why:** Holding a row lock across an external HTTP call would block concurrent operations on that payment. Reserving `refunded_amount` upfront—backed by `CHECK (refunded_amount >= 0 AND refunded_amount <= amount)`—guarantees zero over-refunds even under concurrent requests while keeping DB lock hold times sub-millisecond.

## 7. Transactional Outbox & Timestamped HMAC Webhooks
- **Decision:** `PaymentTransitionService` writes `outbox_events` in the **exact same ACID transaction** as the `Payment` update and `PaymentEvent` append. `OutboxPoller` claims due rows with `SELECT ... FOR UPDATE SKIP LOCKED`, signs `<timestamp>.<payload>` with HMAC-SHA256 (`X-Signature`, `X-Timestamp`, `X-Event-Id`), retries with exponential backoff, and dead-letters after `maxAttempts`.
- **Why:** Firing webhooks asynchronously in-memory after commit loses events on process crash. The transactional outbox guarantees at-least-once delivery, `SKIP LOCKED` prevents duplicate delivery across multiple replicas, and timestamped signatures + `X-Event-Id` let merchants prevent replay attacks and deduplicate deliveries.

