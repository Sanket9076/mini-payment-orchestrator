# Interview Prep Notes (Based on This Codebase)

Concise answers to 5 likely interview questions per phase, grounded in the actual implementation.

---

## Phase 1 – Core Payment API + Idempotency
1. **How do you prevent duplicate payments under concurrent requests with the same `Idempotency-Key`?**
   `payments` has `UNIQUE (merchant_id, idempotency_key)`. In `PaymentService.createPayment`, the insert runs inside an isolated `TransactionTemplate`. If two threads race past the Redis cache, PostgreSQL allows only one insert; the loser catches `DataIntegrityViolationException`, rolls back cleanly, and reads the winning row.
2. **Why use `TransactionTemplate` instead of catching `DataIntegrityViolationException` inside `@Transactional`?**
   In Spring/Hibernate, a constraint violation marks the active transaction rollback-only and leaves the Hibernate session dirty. Querying the winning row in the same transaction throws `UnexpectedRollbackException`. Isolating the insert in `TransactionTemplate` avoids poisoning the outer session.
3. **How do you detect payload tampering with a reused `Idempotency-Key`?**
   `PaymentService.computeRequestHash` hashes canonical fields (`amount|currency|merchantReference|paymentMethodToken`) with SHA-256. Reusing a key with a different hash throws `IdempotencyConflictException` (`422 Unprocessable Entity`).
4. **Why store money as `long` minor units instead of `double` or `BigDecimal`?**
   Binary floating point (`double`) cannot represent `0.10` or `19.99` exactly. `long` minor units (cents/paise) are exact, fast, and match Stripe/Hyperswitch APIs.
5. **What happens if Redis goes down?**
   `IdempotencyCacheService` catches Redis exceptions and fails open to PostgreSQL, which is the source of truth.

## Phase 2 – Transaction State Machine
1. **Why centralize transitions in `PaymentStateMachine`?**
   `PaymentStateMachine` uses an `EnumMap` of allowed transitions so illegal transitions (e.g., `FAILED -> REFUNDED`) throw `InvalidStateTransitionException` (`409`) regardless of which service triggers them.
2. **How do you prevent lost updates if two threads update the same payment?**
   `Payment` has a JPA `@Version` column. `PaymentTransitionService.transition` calls `saveAndFlush` so any concurrent modification throws `OptimisticLockingFailureException` (`409 CONCURRENT_MODIFICATION`).
3. **Why flush `Payment` before saving `PaymentEvent`?**
   Flushing `Payment` first ensures a `@Version` conflict aborts the transaction *before* an audit row is written to `payment_events`.
4. **Why is `payment_events` append-only?**
   Never updating or deleting audit rows gives a complete chronological timeline (`GET /v1/payments/{id}/events`) for reconciliation and dispute debugging.
5. **Why allow `PARTIALLY_REFUNDED -> PARTIALLY_REFUNDED`?**
   A merchant can issue multiple partial refunds on a single payment before the total reaches `amount` (`REFUNDED`).

## Phase 3 – Mock Processors
1. **Why distinguish `SOFT_DECLINE` from `HARD_DECLINE`?**
   Soft declines (`insufficient_funds`, `processor_busy`) are transient and worth retrying or failing over. Hard declines (`stolen_card`, `expired_card`, `invalid_cvv`) are definitive issuer rejections that must fail fast.
2. **How does `MockProcessor` support processor-side idempotency?**
   `MockProcessor` caches `attemptReference -> ProcessorResponse` in memory, simulating real gateways (like Stripe's `Idempotency-Key`) so retrying an ambiguous timeout with the same `attemptReference` never double-charges.
3. **Why keep mock processors behind a `PaymentProcessor` interface?**
   It decouples `OrchestrationEngine` from transport details—swapping in an HTTP `RestClient` processor requires zero changes to routing or payment services.
4. **How are runtime processor configs secured?**
   `/admin/processors/**` requires `ROLE_ADMIN` verified with constant-time `MessageDigest.isEqual` in `ApiKeyAuthFilter`.
5. **Why simulate latency and timeouts explicitly?**
   To exercise `OrchestrationEngine` fallback, `CircuitBreaker` tripping, and HikariCP connection behavior under realistic slow-upstream conditions.

## Phase 4 – Smart Routing + Resilience
1. **How does `SuccessRateRouter` choose a processor?**
   It filters out processors with `OPEN` circuit breakers and sorts the rest by their sliding-window success rate (last 100 samples, optimistic `1.0` cold-start prior).
2. **Why shouldn't `HARD_DECLINE` trip the `CircuitBreaker` or lower routing score?**
   A hard decline means the processor is healthy and correctly rejected a bad card. Tripping the breaker on card errors would cause a self-inflicted outage.
3. **Why run `OrchestrationEngine.execute()` outside a DB transaction?**
   Holding a PostgreSQL connection across network I/O and exponential backoff sleeps would exhaust the HikariCP pool under load.
4. **How do you handle crashing *after* the processor approved but *before* saving `SUCCESS`?**
   `OrchestrationEngine` persists a `PENDING` `PaymentAttempt` with a deterministic `attemptReference` *before* calling `processor.charge()`. A recovery job can re-send that exact `attemptReference` to retrieve the original `APPROVED` result without double-charging.
5. **Why add jitter to exponential backoff?**
   Pure exponential backoff causes synchronized retry storms (thundering herd); full jitter spreads retries evenly over time.

## Phase 5 – Refunds
1. **How do you prevent concurrent refunds from exceeding the captured amount?**
   `RefundService` locks the `Payment` row with `PESSIMISTIC_WRITE` (`SELECT ... FOR UPDATE`), validates `refunded_amount + refundAmount <= amount`, and reserves `refunded_amount` in a short transaction, backed by a DB `CHECK (refunded_amount <= amount)` constraint.
2. **Why not hold the `FOR UPDATE` lock during `processor.refund()`?**
   To avoid blocking other operations on that payment during slow external HTTP calls. If the processor refund fails, a second short locked transaction releases the reserved `refunded_amount`.
3. **How do refunds handle idempotency?**
   `refunds` has `UNIQUE (merchant_id, idempotency_key)` and `request_hash`, matching the exact same `422` conflict and replay semantics as payments.
4. **What happens if you try to refund a `FAILED` or `CREATED` payment?**
   `RefundService` rejects it with `InvalidStateTransitionException` (`409 Conflict`).
5. **How are partial vs. full refunds reflected on the payment?**
   If `refundedAmount == amount`, `PaymentTransitionService` transitions to `REFUNDED`; otherwise `PARTIALLY_REFUNDED`.

## Phase 6 – Webhooks
1. **Why use the Transactional Outbox pattern instead of async `@EventListener`?**
   In-memory async listeners lose events if the app crashes after committing the DB transaction. Writing `outbox_events` in the same ACID transaction as the state change guarantees at-least-once delivery.
2. **How do multiple orchestrator replicas avoid delivering the same webhook twice?**
   `OutboxEventRepository.claimDueEvents` uses PostgreSQL `FOR UPDATE SKIP LOCKED`, so each replica claims a disjoint batch of pending rows.
3. **Why include both `X-Timestamp` and `X-Signature`?**
   Signing `<timestamp>.<payload>` with HMAC-SHA256 lets merchants verify authenticity and reject old replayed requests outside their timestamp tolerance.
4. **How do merchants handle at-least-once duplicate deliveries?**
   Every webhook includes `X-Event-Id` (and `eventId` in the JSON body) so merchants can deduplicate idempotently.
5. **What happens to persistently failing webhook endpoints?**
   `OutboxPoller` retries with exponential backoff and marks the event `DEAD_LETTERED` after `maxAttempts` (default 5), recording every attempt in `webhook_deliveries`.

## Phase 7 – Hardening, Rate Limiting & Testing
1. **How does the Redis rate limiter work?**
   `RateLimitFilter` runs an atomic Lua `INCR` + `EXPIRE` script per `(merchantId, epochSecond)`, returning `429 RATE_LIMIT_EXCEEDED` with `Retry-After: 1` when exceeded, and failing open if Redis is down.
2. **Why use a Lua script instead of separate Redis `INCR` and `EXPIRE` calls?**
   Separate calls aren't atomic—if the client crashes between `INCR` and `EXPIRE`, the key would live forever and permanently rate-limit the merchant.
3. **Why use Testcontainers instead of H2 for integration tests?**
   H2 does not faithfully emulate PostgreSQL `FOR UPDATE SKIP LOCKED`, partial indexes, `JSONB`/`TEXT` semantics, or constraint error behavior.
4. **What does the `k6` load test prove?**
   20 concurrent VUs hammering 5 repeated `Idempotency-Key`s assert `duplicate_payment_errors == 0` and measure throughput and `p95` latency.
5. **What sensitive data protections are in place?**
   API keys are stored as SHA-256 hashes, payment methods are tokens only (no PAN/CVV), logs include `requestId` + `merchantId` via MDC, and `GlobalExceptionHandler` never leaks stack traces.
