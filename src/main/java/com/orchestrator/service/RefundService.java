package com.orchestrator.service;

import com.orchestrator.api.dto.CreateRefundRequest;
import com.orchestrator.api.dto.RefundResponse;
import com.orchestrator.domain.entity.Payment;
import com.orchestrator.domain.entity.Refund;
import com.orchestrator.domain.enums.PaymentStatus;
import com.orchestrator.domain.enums.RefundStatus;
import com.orchestrator.domain.exception.IdempotencyConflictException;
import com.orchestrator.domain.exception.InvalidStateTransitionException;
import com.orchestrator.domain.exception.RefundAmountExceededException;
import com.orchestrator.domain.exception.ResourceNotFoundException;
import com.orchestrator.processor.PaymentProcessor;
import com.orchestrator.processor.ProcessorOutcome;
import com.orchestrator.processor.ProcessorRegistry;
import com.orchestrator.processor.ProcessorResponse;
import com.orchestrator.repository.PaymentRepository;
import com.orchestrator.repository.RefundRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class RefundService {

    private static final Logger log = LoggerFactory.getLogger(RefundService.class);

    private final PaymentRepository paymentRepository;
    private final RefundRepository refundRepository;
    private final PaymentTransitionService paymentTransitionService;
    private final ProcessorRegistry processorRegistry;
    private final TransactionTemplate transactionTemplate;

    public RefundService(
            PaymentRepository paymentRepository,
            RefundRepository refundRepository,
            PaymentTransitionService paymentTransitionService,
            ProcessorRegistry processorRegistry,
            TransactionTemplate transactionTemplate) {
        this.paymentRepository = paymentRepository;
        this.refundRepository = refundRepository;
        this.paymentTransitionService = paymentTransitionService;
        this.processorRegistry = processorRegistry;
        this.transactionTemplate = transactionTemplate;
    }

    private record ReservedRefund(Refund refund, String processorName, String originalProcessorReference) {
    }

    public PaymentService.IdempotencyResult<RefundResponse> createRefund(
            UUID merchantId,
            UUID paymentId,
            String idempotencyKey,
            CreateRefundRequest request) {

        String requestHash = computeRequestHash(paymentId, request);

        // 1. Fast check for existing refund with same idempotency key
        Optional<Refund> existingOpt = refundRepository.findByMerchantIdAndIdempotencyKey(merchantId, idempotencyKey);
        if (existingOpt.isPresent()) {
            Refund existing = existingOpt.get();
            if (!existing.getRequestHash().equals(requestHash)) {
                throw new IdempotencyConflictException(
                        "Idempotency-Key was already used with a different refund payload");
            }
            return new PaymentService.IdempotencyResult<>(RefundResponse.from(existing), true);
        }

        // 2. Reserve refundable amount under PESSIMISTIC_WRITE lock on Payment row
        ReservedRefund reserved;
        try {
            reserved = transactionTemplate.execute(status -> {
                Payment payment = paymentRepository.findByIdAndMerchantIdForUpdate(paymentId, merchantId)
                        .orElseThrow(() -> new ResourceNotFoundException("Payment not found: " + paymentId));

                if (payment.getStatus() != PaymentStatus.SUCCESS
                        && payment.getStatus() != PaymentStatus.PARTIALLY_REFUNDED) {
                    throw new InvalidStateTransitionException(payment.getStatus(), PaymentStatus.REFUNDED);
                }

                long remaining = payment.getAmount() - payment.getRefundedAmount();
                long refundAmount = (request.amount() != null) ? request.amount() : remaining;

                if (refundAmount <= 0 || refundAmount > remaining) {
                    throw new RefundAmountExceededException(
                            "Requested refund " + refundAmount + " exceeds remaining refundable amount " + remaining);
                }

                payment.setRefundedAmount(payment.getRefundedAmount() + refundAmount);
                paymentRepository.saveAndFlush(payment);

                Refund refund = new Refund(
                        UUID.randomUUID(),
                        payment.getId(),
                        merchantId,
                        idempotencyKey,
                        requestHash,
                        refundAmount,
                        payment.getCurrency(),
                        request.reason());
                Refund savedRefund = refundRepository.saveAndFlush(refund);
                return new ReservedRefund(savedRefund, payment.getProcessorName(), payment.getProcessorReference());
            });
        } catch (DataIntegrityViolationException ex) {
            Refund existing = refundRepository.findByMerchantIdAndIdempotencyKey(merchantId, idempotencyKey)
                    .orElseThrow(() -> ex);
            if (!existing.getRequestHash().equals(requestHash)) {
                throw new IdempotencyConflictException(
                        "Idempotency-Key was already used with a different refund payload");
            }
            return new PaymentService.IdempotencyResult<>(RefundResponse.from(existing), true);
        }

        // 3. Execute external processor refund OUTSIDE any DB lock/transaction
        PaymentProcessor processor = processorRegistry.get(reserved.processorName());
        ProcessorResponse procResponse = processor.refund(
                reserved.refund().getId(),
                reserved.originalProcessorReference(),
                reserved.refund().getAmount(),
                reserved.refund().getCurrency());

        // 4. Finalize refund & transition payment state under lock
        Refund finalized = transactionTemplate.execute(status -> {
            Payment lockedPayment = paymentRepository.findByIdAndMerchantIdForUpdate(paymentId, merchantId)
                    .orElseThrow(() -> new ResourceNotFoundException("Payment not found: " + paymentId));
            Refund lockedRefund = refundRepository.findById(reserved.refund().getId())
                    .orElseThrow(() -> new ResourceNotFoundException("Refund not found"));

            if (procResponse.outcome() == ProcessorOutcome.APPROVED) {
                lockedRefund.setStatus(RefundStatus.SUCCESS);
                lockedRefund.setProcessorReference(procResponse.processorReference());
                refundRepository.saveAndFlush(lockedRefund);

                PaymentStatus targetStatus = (lockedPayment.getRefundedAmount() == lockedPayment.getAmount())
                        ? PaymentStatus.REFUNDED
                        : PaymentStatus.PARTIALLY_REFUNDED;
                paymentTransitionService.transition(
                        lockedPayment,
                        targetStatus,
                        "Refund " + lockedRefund.getId() + " approved (" + lockedRefund.getAmount() + ")",
                        "{\"refundId\":\"" + lockedRefund.getId() + "\"}");
                log.info("Refund id={} succeeded for paymentId={} amount={} newStatus={}",
                        lockedRefund.getId(), paymentId, lockedRefund.getAmount(), targetStatus);
            } else {
                lockedRefund.setStatus(RefundStatus.FAILED);
                lockedRefund.setFailureCode(procResponse.errorCode());
                lockedRefund.setFailureReason(procResponse.errorMessage());
                refundRepository.saveAndFlush(lockedRefund);

                // Release reserved amount so merchant can retry with a new idempotency key
                lockedPayment.setRefundedAmount(lockedPayment.getRefundedAmount() - lockedRefund.getAmount());
                paymentRepository.saveAndFlush(lockedPayment);
                log.warn("Refund id={} failed for paymentId={}: {}",
                        lockedRefund.getId(), paymentId, procResponse.errorCode());
            }
            return lockedRefund;
        });

        return new PaymentService.IdempotencyResult<>(RefundResponse.from(finalized), false);
    }

    @Transactional(readOnly = true)
    public List<RefundResponse> listRefunds(UUID merchantId, UUID paymentId) {
        paymentRepository.findByIdAndMerchantId(paymentId, merchantId)
                .orElseThrow(() -> new ResourceNotFoundException("Payment not found: " + paymentId));
        return refundRepository.findByPaymentIdOrderByCreatedAtDesc(paymentId).stream()
                .map(RefundResponse::from)
                .toList();
    }

    static String computeRequestHash(UUID paymentId, CreateRefundRequest request) {
        String amtPart = (request.amount() == null) ? "FULL" : String.valueOf(request.amount());
        String reasonPart = (request.reason() == null) ? "" : request.reason();
        return HashingUtil.sha256Hex(paymentId + "|" + amtPart + "|" + reasonPart);
    }
}
