package com.orchestrator.routing;

import static org.assertj.core.api.Assertions.assertThat;

import com.orchestrator.processor.ProcessorOutcome;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

class CircuitBreakerTest {

    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-01-01T00:00:00Z");

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @Test
    void opensAfterConsecutiveInfraFailuresAndRecoversViaHalfOpen() {
        MutableClock clock = new MutableClock();
        CircuitBreaker cb = new CircuitBreaker("ProcessorA", 3, Duration.ofSeconds(30), clock);

        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(cb.allowRequest()).isTrue();

        cb.recordOutcome(ProcessorOutcome.TIMEOUT);
        cb.recordOutcome(ProcessorOutcome.ERROR_5XX);
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.CLOSED);

        cb.recordOutcome(ProcessorOutcome.TIMEOUT);
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(cb.allowRequest()).isFalse();

        // Advance past open duration -> HALF_OPEN allows 1 probe
        clock.advance(Duration.ofSeconds(31));
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);
        assertThat(cb.allowRequest()).isTrue();
        assertThat(cb.allowRequest()).isFalse(); // second concurrent probe blocked

        // Probe succeeds -> CLOSED
        cb.recordOutcome(ProcessorOutcome.APPROVED);
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(cb.allowRequest()).isTrue();
    }

    @Test
    void failedHalfOpenProbeReopensCircuit() {
        MutableClock clock = new MutableClock();
        CircuitBreaker cb = new CircuitBreaker("ProcessorB", 2, Duration.ofSeconds(10), clock);

        cb.recordOutcome(ProcessorOutcome.ERROR_5XX);
        cb.recordOutcome(ProcessorOutcome.ERROR_5XX);
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.OPEN);

        clock.advance(Duration.ofSeconds(11));
        assertThat(cb.allowRequest()).isTrue(); // probe
        cb.recordOutcome(ProcessorOutcome.TIMEOUT);
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(cb.allowRequest()).isFalse();
    }

    @Test
    void businessDeclinesDoNotTripCircuitBreaker() {
        MutableClock clock = new MutableClock();
        CircuitBreaker cb = new CircuitBreaker("ProcessorC", 2, Duration.ofSeconds(10), clock);

        cb.recordOutcome(ProcessorOutcome.HARD_DECLINE);
        cb.recordOutcome(ProcessorOutcome.HARD_DECLINE);
        cb.recordOutcome(ProcessorOutcome.SOFT_DECLINE);
        cb.recordOutcome(ProcessorOutcome.SOFT_DECLINE);

        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(cb.allowRequest()).isTrue();
    }
}
