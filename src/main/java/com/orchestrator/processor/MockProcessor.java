package com.orchestrator.processor;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * In-process simulator for an external payment processor.
 * Supports runtime configuration of success rate, latency range, and timeout probability,
 * plus processor-side idempotency keyed by attemptReference.
 */
public class MockProcessor implements PaymentProcessor {

    private static final Logger log = LoggerFactory.getLogger(MockProcessor.class);
    private static final int MAX_IDEMPOTENCY_CACHE = 10_000;

    private static final List<String> SOFT_DECLINE_CODES = List.of(
            "insufficient_funds", "processor_busy", "try_again_later");
    private static final List<String> HARD_DECLINE_CODES = List.of(
            "stolen_card", "expired_card", "invalid_cvv", "do_not_honor");
    private static final List<String> ERROR_5XX_CODES = List.of(
            "upstream_502_bad_gateway", "upstream_503_service_unavailable");

    private final String name;
    private final DoubleSupplier randomDouble;
    private volatile ProcessorConfig config;
    private final Map<UUID, ProcessorResponse> idempotencyStore = new ConcurrentHashMap<>();

    public MockProcessor(String name, ProcessorConfig initialConfig) {
        this(name, initialConfig, () -> ThreadLocalRandom.current().nextDouble());
    }

    public MockProcessor(String name, ProcessorConfig initialConfig, DoubleSupplier randomDouble) {
        this.name = name;
        this.config = initialConfig;
        this.randomDouble = randomDouble;
    }

    @Override
    public String getName() {
        return name;
    }

    @Override
    public ProcessorResponse charge(ProcessorRequest request) {
        if (request.attemptReference() != null) {
            ProcessorResponse cached = idempotencyStore.get(request.attemptReference());
            if (cached != null) {
                log.debug("Processor {} returning idempotent cached response for attemptRef={}",
                        name, request.attemptReference());
                return cached;
            }
        }

        ProcessorConfig cfg = this.config;
        long latency = simulateLatency(cfg);
        ProcessorResponse response = evaluateOutcome(cfg, latency);

        if (request.attemptReference() != null) {
            if (idempotencyStore.size() >= MAX_IDEMPOTENCY_CACHE) {
                idempotencyStore.clear();
            }
            idempotencyStore.putIfAbsent(request.attemptReference(), response);
        }
        return response;
    }

    @Override
    public ProcessorResponse refund(
            UUID refundId,
            String originalProcessorReference,
            long amount,
            String currency) {
        ProcessorConfig cfg = this.config;
        long latency = simulateLatency(cfg);
        double roll = randomDouble.getAsDouble();
        if (roll < cfg.timeoutProbability()) {
            return new ProcessorResponse(
                    name, ProcessorOutcome.TIMEOUT, null, "gateway_timeout",
                    "Processor timed out during refund", latency);
        }
        if (roll < cfg.timeoutProbability() + (1.0 - cfg.successRate()) * 0.5) {
            return new ProcessorResponse(
                    name, ProcessorOutcome.ERROR_5XX, null, "upstream_503_service_unavailable",
                    "Processor temporary failure during refund", latency);
        }
        String ref = name.toLowerCase() + "_ref_" + UUID.randomUUID().toString().substring(0, 12);
        return new ProcessorResponse(name, ProcessorOutcome.APPROVED, ref, null, null, latency);
    }

    @Override
    public ProcessorConfig getConfig() {
        return config;
    }

    @Override
    public void updateConfig(ProcessorConfig newConfig) {
        this.config = newConfig;
        log.info("Updated config for {}: {}", name, newConfig);
    }

    private ProcessorResponse evaluateOutcome(ProcessorConfig cfg, long latency) {
        double timeoutRoll = randomDouble.getAsDouble();
        if (timeoutRoll < cfg.timeoutProbability()) {
            return new ProcessorResponse(
                    name,
                    ProcessorOutcome.TIMEOUT,
                    null,
                    "gateway_timeout",
                    name + " timed out after " + latency + "ms",
                    latency);
        }

        double successRoll = randomDouble.getAsDouble();
        if (successRoll < cfg.successRate()) {
            String ref = name.toLowerCase() + "_" + UUID.randomUUID().toString().substring(0, 12);
            return new ProcessorResponse(name, ProcessorOutcome.APPROVED, ref, null, null, latency);
        }

        // Partition non-timeout failures into soft decline (40%), 5xx (30%), hard decline (30%)
        double failureKindRoll = randomDouble.getAsDouble();
        if (failureKindRoll < 0.40) {
            String code = pickCode(SOFT_DECLINE_CODES, failureKindRoll);
            return new ProcessorResponse(
                    name, ProcessorOutcome.SOFT_DECLINE, null, code,
                    "Soft decline from " + name + ": " + code, latency);
        } else if (failureKindRoll < 0.70) {
            String code = pickCode(ERROR_5XX_CODES, failureKindRoll);
            return new ProcessorResponse(
                    name, ProcessorOutcome.ERROR_5XX, null, code,
                    "Upstream 5xx error from " + name + ": " + code, latency);
        } else {
            String code = pickCode(HARD_DECLINE_CODES, failureKindRoll);
            return new ProcessorResponse(
                    name, ProcessorOutcome.HARD_DECLINE, null, code,
                    "Hard decline from " + name + ": " + code, latency);
        }
    }

    private String pickCode(List<String> codes, double roll) {
        int idx = Math.min(codes.size() - 1, (int) Math.floor((roll * 100) % codes.size()));
        return codes.get(Math.abs(idx));
    }

    private long simulateLatency(ProcessorConfig cfg) {
        int min = cfg.minLatencyMs();
        int max = cfg.maxLatencyMs();
        int delay = (max <= min) ? min : ThreadLocalRandom.current().nextInt(min, max + 1);
        if (delay > 0) {
            try {
                Thread.sleep(delay);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        return delay;
    }
}
