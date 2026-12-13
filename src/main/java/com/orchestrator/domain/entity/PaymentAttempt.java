package com.orchestrator.domain.entity;

import com.orchestrator.domain.enums.AttemptStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "payment_attempts")
public class PaymentAttempt {

    @Id
    private UUID id;

    @Column(name = "payment_id", nullable = false, updatable = false)
    private UUID paymentId;

    @Column(name = "attempt_number", nullable = false, updatable = false)
    private int attemptNumber;

    /**
     * Stable reference sent to the processor for processor-side idempotency.
     * Persisted as PENDING before calling the processor so crash recovery can safely retry.
     */
    @Column(name = "attempt_reference", nullable = false, unique = true, updatable = false)
    private UUID attemptReference;

    @Column(name = "processor_name", nullable = false, length = 64, updatable = false)
    private String processorName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private AttemptStatus status;

    @Column(name = "latency_ms", nullable = false)
    private long latencyMs;

    @Column(name = "error_code", length = 64)
    private String errorCode;

    @Column(name = "error_message", length = 255)
    private String errorMessage;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected PaymentAttempt() {
    }

    public PaymentAttempt(
            UUID id,
            UUID paymentId,
            int attemptNumber,
            UUID attemptReference,
            String processorName) {
        this.id = id;
        this.paymentId = paymentId;
        this.attemptNumber = attemptNumber;
        this.attemptReference = attemptReference;
        this.processorName = processorName;
        this.status = AttemptStatus.PENDING;
        this.latencyMs = 0L;
    }

    @PrePersist
    void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
    }

    public void recordResult(AttemptStatus status, long latencyMs, String errorCode, String errorMessage) {
        this.status = status;
        this.latencyMs = latencyMs;
        this.errorCode = errorCode;
        this.errorMessage = errorMessage;
    }

    public UUID getId() {
        return id;
    }

    public UUID getPaymentId() {
        return paymentId;
    }

    public int getAttemptNumber() {
        return attemptNumber;
    }

    public UUID getAttemptReference() {
        return attemptReference;
    }

    public String getProcessorName() {
        return processorName;
    }

    public AttemptStatus getStatus() {
        return status;
    }

    public long getLatencyMs() {
        return latencyMs;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
