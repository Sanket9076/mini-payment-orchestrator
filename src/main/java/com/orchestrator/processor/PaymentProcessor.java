package com.orchestrator.processor;

import java.util.UUID;

public interface PaymentProcessor {

    String getName();

    ProcessorResponse charge(ProcessorRequest request);

    ProcessorResponse refund(UUID refundId, String originalProcessorReference, long amount, String currency);

    ProcessorConfig getConfig();

    void updateConfig(ProcessorConfig newConfig);
}
