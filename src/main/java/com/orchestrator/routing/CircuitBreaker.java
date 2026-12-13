package com.orchestrator.routing;

import com.orchestrator.processor.ProcessorOutcome;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Per-processor circuit breaker (CLOSED -> OPEN -> HALF_OPEN -> CLOSED).
 * Only infrastructure/availability failures (TIMEOUT, ERROR_5XX) trip the breaker;
 * business declines (HARD_DECLINE, SOFT_DECLINE) do not indicate processor downtime.
 */
public class CircuitBreaker {

    public enum State {
        CLOSED,
        OPEN,
        HALF_OPEN
    }

    private final String processorName;
    private final int failureThreshold;
    private final Duration openDuration;
    private final Clock clock;

    private State state = State.CLOSED;
    private int consecutiveFailures = 0;
    private Instant openedAt;
    private boolean halfOpenProbeInFlight = false;

    public CircuitBreaker(String processorName, int failureThreshold, Duration openDuration, Clock clock) {
        this.processorName = processorName;
        this.failureThreshold = failureThreshold;
        this.openDuration = openDuration;
        this.clock = clock;
    }

    public synchronized boolean allowRequest() {
        if (state == State.CLOSED) {
            return true;
        }
        if (state == State.OPEN) {
            if (!clock.instant().isBefore(openedAt.plus(openDuration))) {
                state = State.HALF_OPEN;
                halfOpenProbeInFlight = true;
                return true;
            }
            return false;
        }
        // HALF_OPEN: allow one probe at a time
        if (!halfOpenProbeInFlight) {
            halfOpenProbeInFlight = true;
            return true;
        }
        return false;
    }

    public synchronized void recordOutcome(ProcessorOutcome outcome) {
        if (outcome == ProcessorOutcome.APPROVED
                || outcome == ProcessorOutcome.HARD_DECLINE
                || outcome == ProcessorOutcome.SOFT_DECLINE) {
            consecutiveFailures = 0;
            halfOpenProbeInFlight = false;
            state = State.CLOSED;
            return;
        }

        // TIMEOUT or ERROR_5XX
        consecutiveFailures++;
        halfOpenProbeInFlight = false;
        if (state == State.HALF_OPEN || consecutiveFailures >= failureThreshold) {
            state = State.OPEN;
            openedAt = clock.instant();
        }
    }

    public synchronized State getState() {
        if (state == State.OPEN && !clock.instant().isBefore(openedAt.plus(openDuration))) {
            return State.HALF_OPEN;
        }
        return state;
    }

    public String getProcessorName() {
        return processorName;
    }
}
