package com.orchestrator.routing;

import com.orchestrator.processor.PaymentProcessor;
import com.orchestrator.processor.ProcessorRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class CircuitBreakerRegistry {

    private final Map<String, CircuitBreaker> breakers = new ConcurrentHashMap<>();

    public CircuitBreakerRegistry(
            ProcessorRegistry processorRegistry,
            @Value("${orchestrator.resilience.circuit-breaker.failure-threshold:5}") int failureThreshold,
            @Value("${orchestrator.resilience.circuit-breaker.open-duration-seconds:30}") long openDurationSeconds) {
        Clock clock = Clock.systemUTC();
        Duration openDuration = Duration.ofSeconds(openDurationSeconds);
        for (PaymentProcessor processor : processorRegistry.getAll()) {
            breakers.put(
                    processor.getName(),
                    new CircuitBreaker(processor.getName(), failureThreshold, openDuration, clock));
        }
    }

    public CircuitBreaker get(String processorName) {
        return breakers.computeIfAbsent(
                processorName,
                name -> new CircuitBreaker(name, 5, Duration.ofSeconds(30), Clock.systemUTC()));
    }
}
