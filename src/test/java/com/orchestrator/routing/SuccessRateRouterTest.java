package com.orchestrator.routing;

import static org.assertj.core.api.Assertions.assertThat;

import com.orchestrator.processor.PaymentProcessor;
import com.orchestrator.processor.ProcessorConfig;
import com.orchestrator.processor.ProcessorOutcome;
import com.orchestrator.processor.ProcessorProperties;
import com.orchestrator.processor.ProcessorRegistry;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SuccessRateRouterTest {

    @Test
    void ranksProcessorsBySlidingWindowSuccessRateAndSkipsOpenCircuits() {
        ProcessorProperties props = new ProcessorProperties();
        props.setConfigs(Map.of(
                "ProcessorA", new ProcessorConfig(0.9, 0, 0, 0.0),
                "ProcessorB", new ProcessorConfig(0.9, 0, 0, 0.0),
                "ProcessorC", new ProcessorConfig(0.9, 0, 0, 0.0)
        ));
        ProcessorRegistry registry = new ProcessorRegistry(props);
        CircuitBreakerRegistry cbRegistry = new CircuitBreakerRegistry(registry, 2, 30);
        SuccessRateRouter router = new SuccessRateRouter(registry, cbRegistry, 10);

        // ProcessorB: 100% (2/2), ProcessorC: 50% (1/2), ProcessorA: 0% (0/2)
        router.recordOutcome("ProcessorB", ProcessorOutcome.APPROVED);
        router.recordOutcome("ProcessorB", ProcessorOutcome.APPROVED);

        router.recordOutcome("ProcessorC", ProcessorOutcome.APPROVED);
        router.recordOutcome("ProcessorC", ProcessorOutcome.SOFT_DECLINE);

        router.recordOutcome("ProcessorA", ProcessorOutcome.TIMEOUT);
        router.recordOutcome("ProcessorA", ProcessorOutcome.ERROR_5XX);

        List<PaymentProcessor> ranked = router.selectOrderedProcessors();
        assertThat(ranked).extracting(PaymentProcessor::getName)
                .containsExactly("ProcessorB", "ProcessorC", "ProcessorA");

        // Trip ProcessorB circuit breaker -> excluded from candidates
        cbRegistry.get("ProcessorB").recordOutcome(ProcessorOutcome.TIMEOUT);
        cbRegistry.get("ProcessorB").recordOutcome(ProcessorOutcome.TIMEOUT);

        List<PaymentProcessor> afterTrip = router.selectOrderedProcessors();
        assertThat(afterTrip).extracting(PaymentProcessor::getName)
                .containsExactly("ProcessorC", "ProcessorA");
    }

    @Test
    void hardDeclineDoesNotPenalizeProcessorSuccessRate() {
        ProcessorProperties props = new ProcessorProperties();
        ProcessorRegistry registry = new ProcessorRegistry(props);
        CircuitBreakerRegistry cbRegistry = new CircuitBreakerRegistry(registry, 5, 30);
        SuccessRateRouter router = new SuccessRateRouter(registry, cbRegistry, 10);

        router.recordOutcome("ProcessorA", ProcessorOutcome.APPROVED);
        router.recordOutcome("ProcessorA", ProcessorOutcome.HARD_DECLINE);
        router.recordOutcome("ProcessorA", ProcessorOutcome.HARD_DECLINE);

        assertThat(router.getSuccessRate("ProcessorA")).isEqualTo(1.0);
    }
}
