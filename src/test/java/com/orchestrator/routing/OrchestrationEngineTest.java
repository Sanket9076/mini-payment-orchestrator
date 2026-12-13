package com.orchestrator.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.orchestrator.domain.entity.Payment;
import com.orchestrator.domain.entity.PaymentAttempt;
import com.orchestrator.observability.ProcessorMetrics;
import com.orchestrator.processor.MockProcessor;
import com.orchestrator.processor.ProcessorConfig;
import com.orchestrator.processor.ProcessorOutcome;
import com.orchestrator.processor.ProcessorProperties;
import com.orchestrator.processor.ProcessorRegistry;
import com.orchestrator.repository.PaymentAttemptRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

class OrchestrationEngineTest {

    private PaymentAttemptRepository attemptRepository;
    private TransactionTemplate transactionTemplate;

    @BeforeEach
    void setUp() {
        attemptRepository = mock(PaymentAttemptRepository.class);
        when(attemptRepository.saveAndFlush(any(PaymentAttempt.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(attemptRepository.save(any(PaymentAttempt.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        transactionTemplate = new TransactionTemplate() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(mock(TransactionStatus.class));
            }
        };
    }

    @Test
    void retriesSoftFailureThenFallsBackToNextProcessorAndSucceeds() {
        // ProcessorA always soft-declines (0.0 success, 0.0 timeout, roll=0.1 -> SOFT_DECLINE)
        // ProcessorB always approves (1.0 success, 0.0 timeout)
        ProcessorRegistry registry = new ProcessorRegistry(new ProcessorProperties());
        registry.register(new MockProcessor("ProcessorA", new ProcessorConfig(0.0, 0, 0, 0.0), () -> 0.1));
        registry.register(new MockProcessor("ProcessorB", new ProcessorConfig(1.0, 0, 0, 0.0), () -> 0.1));
        registry.register(new MockProcessor("ProcessorC", new ProcessorConfig(1.0, 0, 0, 0.0), () -> 0.1));

        CircuitBreakerRegistry cbRegistry = new CircuitBreakerRegistry(registry, 5, 30);
        SuccessRateRouter router = new SuccessRateRouter(registry, cbRegistry, 50);
        RetryExecutor retryExecutor = new RetryExecutor(2, 0, 0);
        ProcessorMetrics metrics = new ProcessorMetrics(
                new SimpleMeterRegistry(), registry, router, cbRegistry);

        OrchestrationEngine engine = new OrchestrationEngine(
                router, cbRegistry, retryExecutor, attemptRepository, metrics, transactionTemplate);

        Payment payment = new Payment(
                UUID.randomUUID(), UUID.randomUUID(), "k1", "h1", 1000L, "USD", "ref", "tok");

        OrchestrationEngine.OrchestrationResult result = engine.execute(payment);

        assertThat(result.success()).isTrue();
        assertThat(result.processorName()).isEqualTo("ProcessorB");
        assertThat(result.processorReference()).startsWith("processorb_");
        // 2 attempts on ProcessorA + 1 attempt on ProcessorB = 3 attempts saved
        verify(attemptRepository, times(3)).saveAndFlush(any(PaymentAttempt.class));
    }

    @Test
    void hardDeclineFailsFastWithoutRetriesOrFallback() {
        // roll=0.95 -> no timeout, fail success (0.0), failureKindRoll=0.95 -> HARD_DECLINE
        ProcessorRegistry registry = new ProcessorRegistry(new ProcessorProperties());
        registry.register(new MockProcessor("ProcessorA", new ProcessorConfig(0.0, 0, 0, 0.0), () -> 0.95));
        registry.register(new MockProcessor("ProcessorB", new ProcessorConfig(1.0, 0, 0, 0.0), () -> 0.1));

        CircuitBreakerRegistry cbRegistry = new CircuitBreakerRegistry(registry, 5, 30);
        SuccessRateRouter router = new SuccessRateRouter(registry, cbRegistry, 50);
        RetryExecutor retryExecutor = new RetryExecutor(3, 0, 0);
        ProcessorMetrics metrics = new ProcessorMetrics(
                new SimpleMeterRegistry(), registry, router, cbRegistry);

        OrchestrationEngine engine = new OrchestrationEngine(
                router, cbRegistry, retryExecutor, attemptRepository, metrics, transactionTemplate);

        Payment payment = new Payment(
                UUID.randomUUID(), UUID.randomUUID(), "k2", "h2", 1000L, "USD", "ref", "tok");

        OrchestrationEngine.OrchestrationResult result = engine.execute(payment);

        assertThat(result.success()).isFalse();
        assertThat(result.processorName()).isEqualTo("ProcessorA");
        // Strictly 1 attempt only (fail fast)
        verify(attemptRepository, times(1)).saveAndFlush(any(PaymentAttempt.class));
    }

    @Test
    void returnsUnavailableWhenAllCircuitsAreOpen() {
        ProcessorRegistry registry = new ProcessorRegistry(new ProcessorProperties());
        CircuitBreakerRegistry cbRegistry = new CircuitBreakerRegistry(registry, 1, 60);
        cbRegistry.get("ProcessorA").recordOutcome(ProcessorOutcome.TIMEOUT);
        cbRegistry.get("ProcessorB").recordOutcome(ProcessorOutcome.TIMEOUT);
        cbRegistry.get("ProcessorC").recordOutcome(ProcessorOutcome.TIMEOUT);

        SuccessRateRouter router = new SuccessRateRouter(registry, cbRegistry, 50);
        RetryExecutor retryExecutor = new RetryExecutor(2, 0, 0);
        ProcessorMetrics metrics = new ProcessorMetrics(
                new SimpleMeterRegistry(), registry, router, cbRegistry);

        OrchestrationEngine engine = new OrchestrationEngine(
                router, cbRegistry, retryExecutor, attemptRepository, metrics, transactionTemplate);

        Payment payment = new Payment(
                UUID.randomUUID(), UUID.randomUUID(), "k3", "h3", 1000L, "USD", "ref", "tok");

        OrchestrationEngine.OrchestrationResult result = engine.execute(payment);

        assertThat(result.success()).isFalse();
        assertThat(result.failureCode()).isEqualTo("ALL_PROCESSORS_UNAVAILABLE");
    }
}
