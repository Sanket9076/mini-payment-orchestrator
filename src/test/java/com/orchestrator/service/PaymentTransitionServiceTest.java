package com.orchestrator.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.orchestrator.domain.entity.Payment;
import com.orchestrator.domain.entity.PaymentEvent;
import com.orchestrator.domain.enums.PaymentStatus;
import com.orchestrator.domain.exception.InvalidStateTransitionException;
import com.orchestrator.domain.statemachine.PaymentStateMachine;
import com.orchestrator.repository.OutboxEventRepository;
import com.orchestrator.repository.PaymentEventRepository;
import com.orchestrator.repository.PaymentRepository;
import com.orchestrator.repository.WebhookEndpointRepository;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

class PaymentTransitionServiceTest {

    private PaymentRepository paymentRepository;
    private PaymentEventRepository paymentEventRepository;
    private OutboxEventRepository outboxEventRepository;
    private WebhookEndpointRepository webhookEndpointRepository;
    private PaymentTransitionService transitionService;

    @BeforeEach
    void setUp() {
        paymentRepository = mock(PaymentRepository.class);
        paymentEventRepository = mock(PaymentEventRepository.class);
        outboxEventRepository = mock(OutboxEventRepository.class);
        webhookEndpointRepository = mock(WebhookEndpointRepository.class);
        when(webhookEndpointRepository.findByMerchantIdAndActiveTrue(any())).thenReturn(List.of());
        transitionService = new PaymentTransitionService(
                new PaymentStateMachine(),
                paymentRepository,
                paymentEventRepository,
                outboxEventRepository,
                webhookEndpointRepository,
                new ObjectMapper());
    }

    @Test
    void validTransitionSavesPaymentAndAppendsEvent() {
        Payment payment = new Payment(
                UUID.randomUUID(), UUID.randomUUID(), "k1", "h1", 5000L, "USD", "ref", "tok");
        when(paymentRepository.saveAndFlush(payment)).thenReturn(payment);

        Payment updated = transitionService.transition(
                payment, PaymentStatus.PROCESSING, "Routing to ProcessorA", "{\"processor\":\"ProcessorA\"}");

        assertThat(updated.getStatus()).isEqualTo(PaymentStatus.PROCESSING);

        ArgumentCaptor<PaymentEvent> captor = ArgumentCaptor.forClass(PaymentEvent.class);
        verify(paymentEventRepository).save(captor.capture());
        PaymentEvent event = captor.getValue();
        assertThat(event.getPaymentId()).isEqualTo(payment.getId());
        assertThat(event.getFromStatus()).isEqualTo(PaymentStatus.CREATED);
        assertThat(event.getToStatus()).isEqualTo(PaymentStatus.PROCESSING);
        assertThat(event.getReason()).isEqualTo("Routing to ProcessorA");
    }

    @Test
    void invalidTransitionDoesNotSaveOrAppendEvent() {
        Payment payment = new Payment(
                UUID.randomUUID(), UUID.randomUUID(), "k1", "h1", 5000L, "USD", "ref", "tok");

        assertThatThrownBy(() -> transitionService.transition(payment, PaymentStatus.REFUNDED, "bad", null))
                .isInstanceOf(InvalidStateTransitionException.class);

        verifyNoInteractions(paymentRepository);
        verifyNoInteractions(paymentEventRepository);
    }

    @Test
    void optimisticLockConflictPreventsAppendingEvent() {
        Payment payment = new Payment(
                UUID.randomUUID(), UUID.randomUUID(), "k1", "h1", 5000L, "USD", "ref", "tok");
        when(paymentRepository.saveAndFlush(any()))
                .thenThrow(new ObjectOptimisticLockingFailureException(Payment.class, payment.getId()));

        assertThatThrownBy(() -> transitionService.transition(payment, PaymentStatus.PROCESSING, "race", null))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        verifyNoInteractions(paymentEventRepository);
    }
}
