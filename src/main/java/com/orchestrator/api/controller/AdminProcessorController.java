package com.orchestrator.api.controller;

import com.orchestrator.processor.PaymentProcessor;
import com.orchestrator.processor.ProcessorConfig;
import com.orchestrator.processor.ProcessorRegistry;
import com.orchestrator.routing.CircuitBreaker;
import com.orchestrator.routing.CircuitBreakerRegistry;
import com.orchestrator.routing.SuccessRateRouter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/admin/processors")
@Tag(name = "Admin - Processors", description = "Inspect and configure mock payment processors at runtime")
public class AdminProcessorController {

    private final ProcessorRegistry processorRegistry;
    private final SuccessRateRouter router;
    private final CircuitBreakerRegistry circuitBreakerRegistry;

    public AdminProcessorController(
            ProcessorRegistry processorRegistry,
            SuccessRateRouter router,
            CircuitBreakerRegistry circuitBreakerRegistry) {
        this.processorRegistry = processorRegistry;
        this.router = router;
        this.circuitBreakerRegistry = circuitBreakerRegistry;
    }

    public record ProcessorStatusView(
            String name,
            ProcessorConfig config,
            double slidingWindowSuccessRate,
            CircuitBreaker.State circuitBreakerState
    ) {
    }

    @GetMapping
    @Operation(summary = "List all registered processors and their runtime configurations")
    public ResponseEntity<List<ProcessorStatusView>> listProcessors() {
        List<ProcessorStatusView> views = processorRegistry.getAll().stream()
                .map(this::toView)
                .toList();
        return ResponseEntity.ok(views);
    }

    @PutMapping("/{name}/config")
    @Operation(summary = "Update a processor's runtime configuration")
    public ResponseEntity<ProcessorStatusView> updateConfig(
            @PathVariable String name,
            @Valid @RequestBody ProcessorConfig config) {
        PaymentProcessor processor = processorRegistry.get(name);
        processor.updateConfig(config);
        return ResponseEntity.ok(toView(processor));
    }

    private ProcessorStatusView toView(PaymentProcessor processor) {
        String name = processor.getName();
        return new ProcessorStatusView(
                name,
                processor.getConfig(),
                router.getSuccessRate(name),
                circuitBreakerRegistry.get(name).getState());
    }
}
