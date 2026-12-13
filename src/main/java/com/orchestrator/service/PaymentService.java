package com.orchestrator.service;

import com.orchestrator.api.dto.CreatePaymentRequest;
import com.orchestrator.api.dto.PaymentAttemptResponse;
import com.orchestrator.api.dto.PaymentEventResponse;
import com.orchestrator.api.dto.PaymentResponse;
import com.orchestrator.domain.entity.Payment;
import com.orchestrator.domain.enums.PaymentStatus;
import com.orchestrator.domain.exception.IdempotencyConflictException;
import com.orchestrator.domain.exception.ResourceNotFoundException;
import com.orchestrator.repository.PaymentAttemptRepository;
import com.orchestrator.repository.PaymentEventRepository;
import com.orchestrator.repository.PaymentRepository;
import com.orchestrator.routing.OrchestrationEngine;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private final PaymentRepository paymentRepository;
    private final PaymentEventRepository paymentEventRepository;
    private final PaymentAttemptRepository paymentAttemptRepository;
    private final PaymentTransitionService paymentTransitionService;
    private final OrchestrationEngine orchestrationEngine;
    private final IdempotencyCacheService idempotencyCacheService;
    private final TransactionTemplate transactionTemplate;

    public PaymentService(
            PaymentRepository paymentRepository,
            PaymentEventRepository paymentEventRepository,
            PaymentAttemptRepository paymentAttemptRepository,
            PaymentTransitionService paymentTransitionService,
            OrchestrationEngine orchestrationEngine,
            IdempotencyCacheService idempotencyCacheService,
            TransactionTemplate transactionTemplate) {
        this.paymentRepository = paymentRepository;
        this.paymentEventRepository = paymentEventRepository;
        this.paymentAttemptRepository = paymentAttemptRepository;
        this.paymentTransitionService = paymentTransitionService;
        this.orchestrationEngine = orchestrationEngine;
        this.idempotencyCacheService = idempotencyCacheService;
        this.transactionTemplate = transactionTemplate;
    }

    public record IdempotencyResult<T>(T body, boolean replayed) {
    }

    public IdempotencyResult<PaymentResponse> createPayment(
            UUID merchantId,
            String idempotencyKey,
            CreatePaymentRequest request) {

        String requestHash = computeRequestHash(request);

        // 1. Fast path: check Redis cache first
        Optional<IdempotencyCacheService.CachedEntry> cachedOpt =
                idempotencyCacheService.getPayment(merchantId, idempotencyKey);
        if (cachedOpt.isPresent()) {
            IdempotencyCacheService.CachedEntry cached = cachedOpt.get();
            if (!cached.requestHash().equals(requestHash)) {
                throw new IdempotencyConflictException(
                        "Idempotency-Key was already used with a different request payload");
            }
            log.info("Idempotency cache hit for key={}", idempotencyKey);
            return new IdempotencyResult<>(cached.response(), true);
        }

        // 2. DB path: insert inside an isolated transaction so a unique constraint violation
        //    rolls back cleanly without poisoning the outer Hibernate session.
        try {
            Payment created = transactionTemplate.execute(status -> {
                Payment payment = new Payment(
                        UUID.randomUUID(),
                        merchantId,
                        idempotencyKey,
                        requestHash,
                        request.amount(),
                        request.currency(),
                        request.merchantReference(),
                        request.paymentMethodToken());
                Payment saved = paymentRepository.saveAndFlush(payment);
                paymentTransitionService.recordCreated(saved, "Payment created");
                return saved;
            });

            // Transition CREATED -> PROCESSING before calling external processors
            Payment processing = paymentTransitionService.transition(
                    created, PaymentStatus.PROCESSING, "Starting processor orchestration", null);

            // Execute orchestration OUTSIDE any long-running DB transaction
            OrchestrationEngine.OrchestrationResult result = orchestrationEngine.execute(processing);

            Payment finalized = transactionTemplate.execute(status -> {
                Payment current = paymentRepository.findById(processing.getId())
                        .orElseThrow(() -> new ResourceNotFoundException("Payment not found: " + processing.getId()));
                if (result.success()) {
                    current.setProcessorName(result.processorName());
                    current.setProcessorReference(result.processorReference());
                    return paymentTransitionService.transition(
                            current,
                            PaymentStatus.SUCCESS,
                            "Approved by " + result.processorName(),
                            "{\"processor\":\"" + result.processorName() + "\"}");
                } else {
                    current.setProcessorName(result.processorName());
                    current.setFailureCode(result.failureCode());
                    current.setFailureReason(result.failureReason());
                    return paymentTransitionService.transition(
                            current,
                            PaymentStatus.FAILED,
                            result.failureReason(),
                            "{\"failureCode\":\"" + result.failureCode() + "\"}");
                }
            });

            PaymentResponse response = PaymentResponse.from(finalized);
            idempotencyCacheService.putPayment(merchantId, idempotencyKey, requestHash, response);
            log.info("Finalized payment id={} status={} processor={}",
                    finalized.getId(), finalized.getStatus(), finalized.getProcessorName());
            return new IdempotencyResult<>(response, false);

        } catch (DataIntegrityViolationException ex) {
            // Lost the concurrent race on uq_payments_merchant_idempotency; fetch the winning row.
            log.info("Concurrent idempotency race detected for key={}, fetching existing payment", idempotencyKey);
            Payment existing = paymentRepository.findByMerchantIdAndIdempotencyKey(merchantId, idempotencyKey)
                    .orElseThrow(() -> ex);

            if (!existing.getRequestHash().equals(requestHash)) {
                throw new IdempotencyConflictException(
                        "Idempotency-Key was already used with a different request payload");
            }

            PaymentResponse response = PaymentResponse.from(existing);
            idempotencyCacheService.putPayment(merchantId, idempotencyKey, requestHash, response);
            return new IdempotencyResult<>(response, true);
        }
    }

    @Transactional(readOnly = true)
    public PaymentResponse getPayment(UUID merchantId, UUID paymentId) {
        Payment payment = paymentRepository.findByIdAndMerchantId(paymentId, merchantId)
                .orElseThrow(() -> new ResourceNotFoundException("Payment not found: " + paymentId));
        return PaymentResponse.from(payment);
    }

    @Transactional(readOnly = true)
    public Page<PaymentResponse> listPayments(UUID merchantId, PaymentStatus status, Pageable pageable) {
        Page<Payment> page = (status != null)
                ? paymentRepository.findByMerchantIdAndStatus(merchantId, status, pageable)
                : paymentRepository.findByMerchantId(merchantId, pageable);
        return page.map(PaymentResponse::from);
    }

    @Transactional(readOnly = true)
    public List<PaymentEventResponse> getPaymentEvents(UUID merchantId, UUID paymentId) {
        paymentRepository.findByIdAndMerchantId(paymentId, merchantId)
                .orElseThrow(() -> new ResourceNotFoundException("Payment not found: " + paymentId));
        return paymentEventRepository.findByPaymentIdOrderByCreatedAtAsc(paymentId).stream()
                .map(PaymentEventResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<PaymentAttemptResponse> getPaymentAttempts(UUID merchantId, UUID paymentId) {
        paymentRepository.findByIdAndMerchantId(paymentId, merchantId)
                .orElseThrow(() -> new ResourceNotFoundException("Payment not found: " + paymentId));
        return paymentAttemptRepository.findByPaymentIdOrderByAttemptNumberAsc(paymentId).stream()
                .map(PaymentAttemptResponse::from)
                .toList();
    }

    static String computeRequestHash(CreatePaymentRequest request) {
        String canonical = request.amount()
                + "|" + request.currency()
                + "|" + request.merchantReference()
                + "|" + request.paymentMethodToken();
        return HashingUtil.sha256Hex(canonical);
    }
}
