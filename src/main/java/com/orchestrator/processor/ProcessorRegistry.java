package com.orchestrator.processor;

import com.orchestrator.domain.exception.ResourceNotFoundException;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class ProcessorRegistry {

    private final Map<String, PaymentProcessor> processors = new LinkedHashMap<>();

    public ProcessorRegistry(ProcessorProperties properties) {
        Map<String, ProcessorConfig> configured = properties.getConfigs();
        if (configured.isEmpty()) {
            register(new MockProcessor("ProcessorA", new ProcessorConfig(0.90, 20, 80, 0.02)));
            register(new MockProcessor("ProcessorB", new ProcessorConfig(0.85, 30, 120, 0.03)));
            register(new MockProcessor("ProcessorC", new ProcessorConfig(0.80, 40, 150, 0.05)));
        } else {
            configured.forEach((name, cfg) -> register(new MockProcessor(name, cfg)));
        }
    }

    public final void register(PaymentProcessor processor) {
        processors.put(processor.getName(), processor);
    }

    public PaymentProcessor get(String name) {
        PaymentProcessor processor = processors.get(name);
        if (processor == null) {
            throw new ResourceNotFoundException("Unknown processor: " + name);
        }
        return processor;
    }

    public Collection<PaymentProcessor> getAll() {
        return Collections.unmodifiableCollection(processors.values());
    }
}
