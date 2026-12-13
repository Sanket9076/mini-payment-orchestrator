package com.orchestrator.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.orchestrator.api.dto.CreatePaymentRequest;
import com.orchestrator.api.dto.PaymentResponse;
import com.orchestrator.domain.entity.Payment;
import com.orchestrator.domain.enums.PaymentStatus;
import com.orchestrator.domain.exception.IdempotencyConflictException;
import com.orchestrator.repository.PaymentAttemptRepository;
import com.orchestrator.repository.PaymentEventRepository;
import com.orchestrator.repository.PaymentRepository;
import com.orchestrator.routing.OrchestrationEngine;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

class PaymentServiceIdempotencyTest {

    private PaymentRepository paymentRepository;
    private PaymentEventRepository paymentEventRepository;
    private PaymentAttemptRepository paymentAttemptRepository;
    private PaymentTransitionService paymentTransitionService;
    private OrchestrationEngine orchestrationEngine;
    private IdempotencyCacheService cacheService;
    private TransactionTemplate transactionTemplate;
    private PaymentService paymentService;

    private final UUID merchantId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        paymentRepository = mock(PaymentRepository.class);
        paymentEventRepository = mock(PaymentEventRepository.class);
        paymentAttemptRepository = mock(PaymentAttemptRepository.class);
        paymentTransitionService = mock(PaymentTransitionService.class);
        orchestrationEngine = mock(OrchestrationEngine.class);
        cacheService = mock(IdempotencyCacheService.class);
        transactionTemplate = mock(TransactionTemplate.class);
        paymentService = new PaymentService(
                paymentRepository,
                paymentEventRepository,
                paymentAttemptRepository,
                paymentTransitionService,
                orchestrationEngine,
                cacheService,
                transactionTemplate);
    }

    @Test
    void cacheHitWithMatchingPayloadReturnsReplayedWithoutTouchingDb() {
        CreatePaymentRequest req = new CreatePaymentRequest(1500L, "USD", "ord-1", "tok_visa_123");
        String hash = PaymentService.computeRequestHash(req);
        PaymentResponse cachedResp = new PaymentResponse(
                UUID.randomUUID(), 1500L, "USD", "ord-1", "tok_visa_123",
                PaymentStatus.CREATED, 0L, null, null, null, null, Instant.now(), Instant.now());

        when(cacheService.getPayment(merchantId, "key-1"))
                .thenReturn(Optional.of(new IdempotencyCacheService.CachedEntry(hash, cachedResp)));

        PaymentService.IdempotencyResult<PaymentResponse> result =
                paymentService.createPayment(merchantId, "key-1", req);

        assertThat(result.replayed()).isTrue();
        assertThat(result.body()).isEqualTo(cachedResp);
        verifyNoInteractions(paymentRepository);
    }

    @Test
    void cacheHitWithDifferentPayloadThrows422Conflict() {
        CreatePaymentRequest req1 = new CreatePaymentRequest(1500L, "USD", "ord-1", "tok_visa_123");
        CreatePaymentRequest req2 = new CreatePaymentRequest(2500L, "USD", "ord-1", "tok_visa_123");
        String hash1 = PaymentService.computeRequestHash(req1);
        PaymentResponse cachedResp = new PaymentResponse(
                UUID.randomUUID(), 1500L, "USD", "ord-1", "tok_visa_123",
                PaymentStatus.CREATED, 0L, null, null, null, null, Instant.now(), Instant.now());

        when(cacheService.getPayment(merchantId, "key-1"))
                .thenReturn(Optional.of(new IdempotencyCacheService.CachedEntry(hash1, cachedResp)));

        assertThatThrownBy(() -> paymentService.createPayment(merchantId, "key-1", req2))
                .isInstanceOf(IdempotencyConflictException.class);
    }

    @Test
    void dbUniqueConstraintRaceFallsBackToExistingPayment() {
        CreatePaymentRequest req = new CreatePaymentRequest(1500L, "USD", "ord-1", "tok_visa_123");
        String hash = PaymentService.computeRequestHash(req);

        when(cacheService.getPayment(merchantId, "key-race")).thenReturn(Optional.empty());
        when(transactionTemplate.execute(any())).thenThrow(new DataIntegrityViolationException("duplicate key"));

        Payment existing = new Payment(
                UUID.randomUUID(), merchantId, "key-race", hash,
                1500L, "USD", "ord-1", "tok_visa_123");
        when(paymentRepository.findByMerchantIdAndIdempotencyKey(merchantId, "key-race"))
                .thenReturn(Optional.of(existing));

        PaymentService.IdempotencyResult<PaymentResponse> result =
                paymentService.createPayment(merchantId, "key-race", req);

        assertThat(result.replayed()).isTrue();
        assertThat(result.body().id()).isEqualTo(existing.getId());
    }

    @Test
    void dbUniqueConstraintRaceWithDifferentPayloadThrows422() {
        CreatePaymentRequest req1 = new CreatePaymentRequest(1500L, "USD", "ord-1", "tok_visa_123");
        CreatePaymentRequest req2 = new CreatePaymentRequest(9999L, "USD", "ord-1", "tok_visa_123");
        String hash1 = PaymentService.computeRequestHash(req1);

        when(cacheService.getPayment(merchantId, "key-race")).thenReturn(Optional.empty());
        when(transactionTemplate.execute(any())).thenThrow(new DataIntegrityViolationException("duplicate key"));

        Payment existing = new Payment(
                UUID.randomUUID(), merchantId, "key-race", hash1,
                1500L, "USD", "ord-1", "tok_visa_123");
        when(paymentRepository.findByMerchantIdAndIdempotencyKey(merchantId, "key-race"))
                .thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> paymentService.createPayment(merchantId, "key-race", req2))
                .isInstanceOf(IdempotencyConflictException.class);
    }
}
