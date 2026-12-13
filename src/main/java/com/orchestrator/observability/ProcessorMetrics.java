package com.orchestrator.observability;

import com.orchestrator.processor.PaymentProcessor;
import com.orchestrator.processor.ProcessorOutcome;
import com.orchestrator.processor.ProcessorRegistry;
import com.orchestrator.routing.CircuitBreaker;
import com.orchestrator.routing.CircuitBreakerRegistry;
import com.orchestrator.routing.SuccessRateRouter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

@Component("orchestratorProcessorMetrics")
public class ProcessorMetrics {

    private final MeterRegistry meterRegistry;

    public ProcessorMetrics(
            MeterRegistry meterRegistry,
            ProcessorRegistry processorRegistry,
            SuccessRateRouter router,
            CircuitBreakerRegistry circuitBreakerRegistry) {
        this.meterRegistry = meterRegistry;

        for (PaymentProcessor processor : processorRegistry.getAll()) {
            String name = processor.getName();
            Gauge.builder("orchestrator.processor.success_rate", router, r -> r.getSuccessRate(name))
                    .tag("processor", name)
                    .description("Sliding-window success rate per processor")
                    .register(meterRegistry);

            Gauge.builder(
                            "orchestrator.processor.circuit_breaker.open",
                            circuitBreakerRegistry,
                            reg -> reg.get(name).getState() == CircuitBreaker.State.OPEN ? 1.0 : 0.0)
                    .tag("processor", name)
                    .description("1 if circuit breaker is OPEN, 0 otherwise")
                    .register(meterRegistry);
        }
    }

    public void recordAttempt(String processorName, ProcessorOutcome outcome, long latencyMs) {
        meterRegistry.counter(
                "orchestrator.processor.attempts",
                "processor", processorName,
                "outcome", outcome.name()).increment();

        Timer.builder("orchestrator.processor.latency")
                .tag("processor", processorName)
                .register(meterRegistry)
                .record(latencyMs, TimeUnit.MILLISECONDS);
    }
}
