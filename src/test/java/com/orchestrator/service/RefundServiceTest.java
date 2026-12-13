package com.orchestrator.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.orchestrator.api.dto.CreateRefundRequest;
import com.orchestrator.api.dto.RefundResponse;
import com.orchestrator.domain.entity.Payment;
import com.orchestrator.domain.entity.Refund;
import com.orchestrator.domain.enums.PaymentStatus;
import com.orchestrator.domain.enums.RefundStatus;
import com.orchestrator.domain.exception.IdempotencyConflictException;
import com.orchestrator.domain.exception.InvalidStateTransitionException;
import com.orchestrator.domain.exception.RefundAmountExceededException;
import com.orchestrator.domain.statemachine.PaymentStateMachine;
import com.orchestrator.processor.MockProcessor;
import com.orchestrator.processor.ProcessorConfig;
import com.orchestrator.processor.ProcessorProperties;
import com.orchestrator.processor.ProcessorRegistry;
import com.orchestrator.repository.OutboxEventRepository;
import com.orchestrator.repository.PaymentEventRepository;
import com.orchestrator.repository.PaymentRepository;
import com.orchestrator.repository.RefundRepository;
import com.orchestrator.repository.WebhookEndpointRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

class RefundServiceTest {

    private PaymentRepository paymentRepository;
    private RefundRepository refundRepository;
    private PaymentEventRepository eventRepository;
    private ProcessorRegistry processorRegistry;
    private RefundService refundService;

    private final UUID merchantId = UUID.randomUUID();
    private Payment payment;

    @BeforeEach
    void setUp() {
        paymentRepository = mock(PaymentRepository.class);
        refundRepository = mock(RefundRepository.class);
        eventRepository = mock(PaymentEventRepository.class);
        processorRegistry = new ProcessorRegistry(new ProcessorProperties());
        processorRegistry.register(new MockProcessor("ProcessorA", new ProcessorConfig(1.0, 0, 0, 0.0), () -> 0.5));

        when(paymentRepository.saveAndFlush(any(Payment.class))).thenAnswer(inv -> inv.getArgument(0));
        when(refundRepository.saveAndFlush(any(Refund.class))).thenAnswer(inv -> inv.getArgument(0));

        OutboxEventRepository outboxRepo = mock(OutboxEventRepository.class);
        WebhookEndpointRepository webhookRepo = mock(WebhookEndpointRepository.class);
        when(webhookRepo.findByMerchantIdAndActiveTrue(any())).thenReturn(List.of());
        PaymentTransitionService transitionService = new PaymentTransitionService(
                new PaymentStateMachine(), paymentRepository, eventRepository, outboxRepo, webhookRepo, new ObjectMapper());

        TransactionTemplate txTemplate = new TransactionTemplate() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(mock(TransactionStatus.class));
            }
        };

        refundService = new RefundService(
                paymentRepository, refundRepository, transitionService, processorRegistry, txTemplate);

        payment = new Payment(
                UUID.randomUUID(), merchantId, "pay-key", "hash", 1000L, "USD", "ord-1", "tok_1");
        payment.setStatus(PaymentStatus.SUCCESS);
        payment.setProcessorName("ProcessorA");
        payment.setProcessorReference("processora_123");

        when(paymentRepository.findByIdAndMerchantIdForUpdate(payment.getId(), merchantId))
                .thenReturn(Optional.of(payment));
    }

    @Test
    void partialThenRemainingRefundTransitionsToPartiallyRefundedThenRefunded() {
        when(refundRepository.findByMerchantIdAndIdempotencyKey(any(), any())).thenReturn(Optional.empty());
        when(refundRepository.findById(any())).thenAnswer(inv -> {
            Refund r = new Refund(inv.getArgument(0), payment.getId(), merchantId, "rk1", "h", 400L, "USD", "part");
            return Optional.of(r);
        });

        PaymentService.IdempotencyResult<RefundResponse> first = refundService.createRefund(
                merchantId, payment.getId(), "rk1", new CreateRefundRequest(400L, "part"));

        assertThat(first.replayed()).isFalse();
        assertThat(first.body().status()).isEqualTo(RefundStatus.SUCCESS);
        assertThat(payment.getRefundedAmount()).isEqualTo(400L);
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.PARTIALLY_REFUNDED);

        when(refundRepository.findById(any())).thenAnswer(inv -> {
            Refund r = new Refund(inv.getArgument(0), payment.getId(), merchantId, "rk2", "h", 600L, "USD", "rest");
            return Optional.of(r);
        });

        PaymentService.IdempotencyResult<RefundResponse> second = refundService.createRefund(
                merchantId, payment.getId(), "rk2", new CreateRefundRequest(null, "rest"));

        assertThat(second.body().amount()).isEqualTo(600L);
        assertThat(payment.getRefundedAmount()).isEqualTo(1000L);
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.REFUNDED);
    }

    @Test
    void overRefundThrowsRefundAmountExceeded() {
        payment.setRefundedAmount(700L);
        payment.setStatus(PaymentStatus.PARTIALLY_REFUNDED);
        when(refundRepository.findByMerchantIdAndIdempotencyKey(any(), any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> refundService.createRefund(
                merchantId, payment.getId(), "rk-over", new CreateRefundRequest(400L, "too much")))
                .isInstanceOf(RefundAmountExceededException.class);
        assertThat(payment.getRefundedAmount()).isEqualTo(700L);
    }

    @Test
    void refundOnFailedPaymentThrowsInvalidStateTransition() {
        payment.setStatus(PaymentStatus.FAILED);
        when(refundRepository.findByMerchantIdAndIdempotencyKey(any(), any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> refundService.createRefund(
                merchantId, payment.getId(), "rk-fail", new CreateRefundRequest(100L, "nope")))
                .isInstanceOf(InvalidStateTransitionException.class);
    }

    @Test
    void idempotencyReplayAndPayloadConflict() {
        CreateRefundRequest req1 = new CreateRefundRequest(300L, "reason");
        String hash1 = RefundService.computeRequestHash(payment.getId(), req1);
        Refund existing = new Refund(
                UUID.randomUUID(), payment.getId(), merchantId, "rk-dup", hash1, 300L, "USD", "reason");
        when(refundRepository.findByMerchantIdAndIdempotencyKey(merchantId, "rk-dup"))
                .thenReturn(Optional.of(existing));

        PaymentService.IdempotencyResult<RefundResponse> replay = refundService.createRefund(
                merchantId, payment.getId(), "rk-dup", req1);
        assertThat(replay.replayed()).isTrue();
        assertThat(replay.body().id()).isEqualTo(existing.getId());

        CreateRefundRequest req2 = new CreateRefundRequest(500L, "reason");
        assertThatThrownBy(() -> refundService.createRefund(merchantId, payment.getId(), "rk-dup", req2))
                .isInstanceOf(IdempotencyConflictException.class);
    }

    @Test
    void processorRefundFailureReleasesReservedAmount() {
        processorRegistry.register(new MockProcessor("ProcessorA", new ProcessorConfig(0.0, 0, 0, 1.0), () -> 0.1));
        when(refundRepository.findByMerchantIdAndIdempotencyKey(any(), any())).thenReturn(Optional.empty());
        when(refundRepository.findById(any())).thenAnswer(inv -> {
            Refund r = new Refund(inv.getArgument(0), payment.getId(), merchantId, "rk-err", "h", 500L, "USD", "err");
            return Optional.of(r);
        });

        PaymentService.IdempotencyResult<RefundResponse> result = refundService.createRefund(
                merchantId, payment.getId(), "rk-err", new CreateRefundRequest(500L, "err"));

        assertThat(result.body().status()).isEqualTo(RefundStatus.FAILED);
        assertThat(payment.getRefundedAmount()).isEqualTo(0L);
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.SUCCESS);
    }
}
