package com.orchestrator.routing;

import com.orchestrator.domain.entity.Payment;
import com.orchestrator.domain.entity.PaymentAttempt;
import com.orchestrator.domain.enums.AttemptStatus;
import com.orchestrator.observability.ProcessorMetrics;
import com.orchestrator.processor.PaymentProcessor;
import com.orchestrator.processor.ProcessorOutcome;
import com.orchestrator.processor.ProcessorRequest;
import com.orchestrator.processor.ProcessorResponse;
import com.orchestrator.repository.PaymentAttemptRepository;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Executes a payment across ranked processors with:
 * - Smart routing by sliding-window success rate
 * - Per-processor circuit breakers
 * - Exponential backoff + jitter retries on retryable failures only
 * - Fail-fast on HARD_DECLINE
 * - Fallback to next-best processor on retryable failure exhaustion
 * - Pre-call PENDING attempt persistence with stable attemptReference for crash recovery
 */
@Service
public class OrchestrationEngine {

    private static final Logger log = LoggerFactory.getLogger(OrchestrationEngine.class);

    private final SuccessRateRouter router;
    private final CircuitBreakerRegistry circuitBreakerRegistry;
    private final RetryExecutor retryExecutor;
    private final PaymentAttemptRepository attemptRepository;
    private final ProcessorMetrics processorMetrics;
    private final TransactionTemplate transactionTemplate;

    public OrchestrationEngine(
            SuccessRateRouter router,
            CircuitBreakerRegistry circuitBreakerRegistry,
            RetryExecutor retryExecutor,
            PaymentAttemptRepository attemptRepository,
            ProcessorMetrics processorMetrics,
            TransactionTemplate transactionTemplate) {
        this.router = router;
        this.circuitBreakerRegistry = circuitBreakerRegistry;
        this.retryExecutor = retryExecutor;
        this.attemptRepository = attemptRepository;
        this.processorMetrics = processorMetrics;
        this.transactionTemplate = transactionTemplate;
    }

    public record OrchestrationResult(
            boolean success,
            String processorName,
            String processorReference,
            String failureCode,
            String failureReason
    ) {
        public static OrchestrationResult approved(String processorName, String processorReference) {
            return new OrchestrationResult(true, processorName, processorReference, null, null);
        }

        public static OrchestrationResult failed(String processorName, String failureCode, String failureReason) {
            return new OrchestrationResult(false, processorName, null, failureCode, failureReason);
        }
    }

    public OrchestrationResult execute(Payment payment) {
        List<PaymentProcessor> candidates = router.selectOrderedProcessors();
        if (candidates.isEmpty()) {
            log.warn("No processors available for paymentId={} (all circuit breakers OPEN)", payment.getId());
            return OrchestrationResult.failed(
                    null,
                    "ALL_PROCESSORS_UNAVAILABLE",
                    "All payment processors are currently unavailable");
        }

        int globalAttemptNumber = 0;
        String lastProcessor = null;
        String lastErrorCode = "PAYMENT_FAILED";
        String lastErrorMessage = "Payment failed across all attempted processors";

        for (PaymentProcessor processor : candidates) {
            lastProcessor = processor.getName();
            int maxAttempts = retryExecutor.getMaxAttemptsPerProcessor();

            for (int procAttempt = 1; procAttempt <= maxAttempts; procAttempt++) {
                if (procAttempt > 1) {
                    retryExecutor.backoffSleep(procAttempt - 1);
                }

                final int attemptNum = ++globalAttemptNumber;
                UUID attemptRef = deriveAttemptReference(payment.getId(), attemptNum);

                // Persist PENDING attempt BEFORE calling external processor so crash recovery
                // can re-send the exact same attemptReference idempotently.
                PaymentAttempt attempt = transactionTemplate.execute(status -> {
                    PaymentAttempt a = new PaymentAttempt(
                            UUID.randomUUID(),
                            payment.getId(),
                            attemptNum,
                            attemptRef,
                            processor.getName());
                    return attemptRepository.saveAndFlush(a);
                });

                ProcessorRequest procRequest = new ProcessorRequest(
                        payment.getId(),
                        attemptRef,
                        payment.getAmount(),
                        payment.getCurrency(),
                        payment.getPaymentMethodToken());

                ProcessorResponse response = processor.charge(procRequest);

                // Persist attempt outcome in a short transaction
                transactionTemplate.executeWithoutResult(status -> {
                    attempt.recordResult(
                            AttemptStatus.fromOutcome(response.outcome()),
                            response.latencyMs(),
                            response.errorCode(),
                            response.errorMessage());
                    attemptRepository.save(attempt);
                });

                circuitBreakerRegistry.get(processor.getName()).recordOutcome(response.outcome());
                router.recordOutcome(processor.getName(), response.outcome());
                processorMetrics.recordAttempt(processor.getName(), response.outcome(), response.latencyMs());

                if (response.outcome() == ProcessorOutcome.APPROVED) {
                    log.info("Payment id={} approved by {} on attempt #{}",
                            payment.getId(), processor.getName(), globalAttemptNumber);
                    return OrchestrationResult.approved(processor.getName(), response.processorReference());
                }

                lastErrorCode = response.errorCode();
                lastErrorMessage = response.errorMessage();

                if (response.outcome() == ProcessorOutcome.HARD_DECLINE) {
                    // Fail fast: do not retry and do not fail over to another processor
                    log.info("Payment id={} hard-declined by {} ({}), failing fast",
                            payment.getId(), processor.getName(), response.errorCode());
                    return OrchestrationResult.failed(processor.getName(), lastErrorCode, lastErrorMessage);
                }

                log.warn("Retryable failure on payment id={} processor={} attempt={}/{}: {} ({})",
                        payment.getId(), processor.getName(), procAttempt, maxAttempts,
                        response.outcome(), response.errorCode());
            }
            // Exhausted retries on this processor; fall back to next-best processor
        }

        return OrchestrationResult.failed(lastProcessor, lastErrorCode, lastErrorMessage);
    }

    public static UUID deriveAttemptReference(UUID paymentId, int attemptNumber) {
        String seed = paymentId.toString() + ":" + attemptNumber;
        return UUID.nameUUIDFromBytes(seed.getBytes(StandardCharsets.UTF_8));
    }
}
