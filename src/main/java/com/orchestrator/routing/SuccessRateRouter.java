package com.orchestrator.routing;

import com.orchestrator.processor.PaymentProcessor;
import com.orchestrator.processor.ProcessorOutcome;
import com.orchestrator.processor.ProcessorRegistry;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Ranks available processors by their recent sliding-window success rate.
 * Processors with no recorded samples default to 1.0 (optimistic cold start)
 * so all processors receive initial traffic.
 */
@Component
public class SuccessRateRouter {

    private final ProcessorRegistry processorRegistry;
    private final CircuitBreakerRegistry circuitBreakerRegistry;
    private final int windowSize;
    private final Map<String, SlidingWindow> windows = new ConcurrentHashMap<>();

    public SuccessRateRouter(
            ProcessorRegistry processorRegistry,
            CircuitBreakerRegistry circuitBreakerRegistry,
            @Value("${orchestrator.routing.window-size:100}") int windowSize) {
        this.processorRegistry = processorRegistry;
        this.circuitBreakerRegistry = circuitBreakerRegistry;
        this.windowSize = windowSize;
    }

    public List<PaymentProcessor> selectOrderedProcessors() {
        return processorRegistry.getAll().stream()
                .filter(p -> circuitBreakerRegistry.get(p.getName()).allowRequest())
                .sorted(Comparator.comparingDouble(
                        (PaymentProcessor p) -> getSuccessRate(p.getName())).reversed())
                .toList();
    }

    public void recordOutcome(String processorName, ProcessorOutcome outcome) {
        // Hard declines reflect card/user issues, not processor health, so we only
        // penalize processor success rate for approvals vs operational/soft failures.
        if (outcome == ProcessorOutcome.HARD_DECLINE) {
            return;
        }
        boolean success = (outcome == ProcessorOutcome.APPROVED);
        windows.computeIfAbsent(processorName, k -> new SlidingWindow(windowSize)).add(success);
    }

    public double getSuccessRate(String processorName) {
        SlidingWindow window = windows.get(processorName);
        return (window == null) ? 1.0 : window.successRate();
    }

    private static final class SlidingWindow {
        private final int maxSize;
        private final Deque<Boolean> samples = new ArrayDeque<>();
        private int successCount = 0;

        SlidingWindow(int maxSize) {
            this.maxSize = maxSize;
        }

        synchronized void add(boolean success) {
            if (samples.size() >= maxSize) {
                Boolean removed = samples.removeFirst();
                if (Boolean.TRUE.equals(removed)) {
                    successCount--;
                }
            }
            samples.addLast(success);
            if (success) {
                successCount++;
            }
        }

        synchronized double successRate() {
            if (samples.isEmpty()) {
                return 1.0;
            }
            return (double) successCount / samples.size();
        }
    }
}
