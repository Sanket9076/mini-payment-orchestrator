package com.orchestrator.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orchestrator.domain.entity.OutboxEvent;
import com.orchestrator.domain.entity.Payment;
import com.orchestrator.domain.entity.PaymentEvent;
import com.orchestrator.domain.enums.PaymentStatus;
import com.orchestrator.domain.statemachine.PaymentStateMachine;
import com.orchestrator.repository.OutboxEventRepository;
import com.orchestrator.repository.PaymentEventRepository;
import com.orchestrator.repository.PaymentRepository;
import com.orchestrator.repository.WebhookEndpointRepository;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Atomically transitions a Payment through PaymentStateMachine, persists the updated Payment
 * (enforcing @Version optimistic locking), appends an immutable PaymentEvent audit row,
 * and writes a transactional OutboxEvent for webhook delivery.
 */
@Service
public class PaymentTransitionService {

    private final PaymentStateMachine stateMachine;
    private final PaymentRepository paymentRepository;
    private final PaymentEventRepository paymentEventRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final WebhookEndpointRepository webhookEndpointRepository;
    private final ObjectMapper objectMapper;

    public PaymentTransitionService(
            PaymentStateMachine stateMachine,
            PaymentRepository paymentRepository,
            PaymentEventRepository paymentEventRepository,
            OutboxEventRepository outboxEventRepository,
            WebhookEndpointRepository webhookEndpointRepository,
            ObjectMapper objectMapper) {
        this.stateMachine = stateMachine;
        this.paymentRepository = paymentRepository;
        this.paymentEventRepository = paymentEventRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.webhookEndpointRepository = webhookEndpointRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public void recordCreated(Payment payment, String reason) {
        PaymentEvent event = new PaymentEvent(
                UUID.randomUUID(),
                payment.getId(),
                null,
                payment.getStatus(),
                reason,
                null);
        paymentEventRepository.save(event);
        enqueueOutboxIfSubscribed(payment);
    }

    @Transactional
    public Payment transition(Payment payment, PaymentStatus targetStatus, String reason, String metadata) {
        PaymentStatus previous = stateMachine.transition(payment, targetStatus);
        Payment saved = paymentRepository.saveAndFlush(payment);
        PaymentEvent event = new PaymentEvent(
                UUID.randomUUID(),
                saved.getId(),
                previous,
                targetStatus,
                reason,
                metadata);
        paymentEventRepository.save(event);
        enqueueOutboxIfSubscribed(saved);
        return saved;
    }

    private void enqueueOutboxIfSubscribed(Payment payment) {
        if (webhookEndpointRepository.findByMerchantIdAndActiveTrue(payment.getMerchantId()).isEmpty()) {
            return;
        }
        UUID eventId = UUID.randomUUID();
        String eventType = "payment." + payment.getStatus().name().toLowerCase();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("eventId", eventId);
        body.put("eventType", eventType);
        body.put("occurredAt", Instant.now().toString());
        body.put("paymentId", payment.getId());
        body.put("merchantReference", payment.getMerchantReference());
        body.put("amount", payment.getAmount());
        body.put("currency", payment.getCurrency());
        body.put("status", payment.getStatus().name());
        body.put("refundedAmount", payment.getRefundedAmount());
        body.put("processorName", payment.getProcessorName());
        body.put("failureCode", payment.getFailureCode());

        try {
            String json = objectMapper.writeValueAsString(body);
            OutboxEvent outbox = new OutboxEvent(
                    eventId,
                    "PAYMENT",
                    payment.getId(),
                    payment.getMerchantId(),
                    eventType,
                    json);
            outboxEventRepository.save(outbox);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize outbox payload", e);
        }
    }
}
