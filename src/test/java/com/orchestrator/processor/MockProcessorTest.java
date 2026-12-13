package com.orchestrator.processor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class MockProcessorTest {

    @Test
    void returnsApprovedWhenSuccessRollPasses() {
        MockProcessor processor = new MockProcessor(
                "ProcessorA",
                new ProcessorConfig(1.0, 0, 0, 0.0),
                () -> 0.5);

        ProcessorResponse resp = processor.charge(
                new ProcessorRequest(UUID.randomUUID(), UUID.randomUUID(), 1000L, "USD", "tok_1"));

        assertThat(resp.outcome()).isEqualTo(ProcessorOutcome.APPROVED);
        assertThat(resp.processorReference()).startsWith("processora_");
        assertThat(resp.errorCode()).isNull();
    }

    @Test
    void returnsTimeoutWhenTimeoutRollHits() {
        MockProcessor processor = new MockProcessor(
                "ProcessorB",
                new ProcessorConfig(1.0, 0, 0, 0.5),
                () -> 0.1);

        ProcessorResponse resp = processor.charge(
                new ProcessorRequest(UUID.randomUUID(), UUID.randomUUID(), 1000L, "USD", "tok_1"));

        assertThat(resp.outcome()).isEqualTo(ProcessorOutcome.TIMEOUT);
        assertThat(resp.outcome().isRetryable()).isTrue();
        assertThat(resp.errorCode()).isEqualTo("gateway_timeout");
    }

    @Test
    void distinguishesSoftDeclineError5xxAndHardDecline() {
        double[] rolls = {0.99, 0.99, 0.10, 0.99, 0.99, 0.55, 0.99, 0.99, 0.85};
        AtomicInteger idx = new AtomicInteger(0);
        MockProcessor processor = new MockProcessor(
                "ProcessorC",
                new ProcessorConfig(0.0, 0, 0, 0.0),
                () -> rolls[idx.getAndIncrement()]);

        ProcessorResponse soft = processor.charge(
                new ProcessorRequest(UUID.randomUUID(), UUID.randomUUID(), 1000L, "USD", "tok_1"));
        assertThat(soft.outcome()).isEqualTo(ProcessorOutcome.SOFT_DECLINE);
        assertThat(soft.outcome().isRetryable()).isTrue();

        ProcessorResponse err5xx = processor.charge(
                new ProcessorRequest(UUID.randomUUID(), UUID.randomUUID(), 1000L, "USD", "tok_1"));
        assertThat(err5xx.outcome()).isEqualTo(ProcessorOutcome.ERROR_5XX);
        assertThat(err5xx.outcome().isRetryable()).isTrue();

        ProcessorResponse hard = processor.charge(
                new ProcessorRequest(UUID.randomUUID(), UUID.randomUUID(), 1000L, "USD", "tok_1"));
        assertThat(hard.outcome()).isEqualTo(ProcessorOutcome.HARD_DECLINE);
        assertThat(hard.outcome().isRetryable()).isFalse();
    }

    @Test
    void sameAttemptReferenceIsIdempotentOnProcessorSide() {
        AtomicInteger calls = new AtomicInteger(0);
        MockProcessor processor = new MockProcessor(
                "ProcessorA",
                new ProcessorConfig(1.0, 0, 0, 0.0),
                () -> {
                    calls.incrementAndGet();
                    return 0.1;
                });

        UUID attemptRef = UUID.randomUUID();
        ProcessorRequest req = new ProcessorRequest(UUID.randomUUID(), attemptRef, 1000L, "USD", "tok_1");

        ProcessorResponse first = processor.charge(req);
        ProcessorResponse second = processor.charge(req);

        assertThat(first).isEqualTo(second);
        assertThat(calls.get()).isEqualTo(2); // evaluated once (timeoutRoll + successRoll), cached on 2nd call
    }

    @Test
    void invalidLatencyRangeThrows() {
        assertThatThrownBy(() -> new ProcessorConfig(0.9, 100, 50, 0.0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
