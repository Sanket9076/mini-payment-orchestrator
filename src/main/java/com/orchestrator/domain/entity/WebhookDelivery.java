package com.orchestrator.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "webhook_deliveries")
public class WebhookDelivery {

    @Id
    private UUID id;

    @Column(name = "outbox_event_id", nullable = false, updatable = false)
    private UUID outboxEventId;

    @Column(name = "webhook_endpoint_id", nullable = false, updatable = false)
    private UUID webhookEndpointId;

    @Column(name = "attempt_number", nullable = false, updatable = false)
    private int attemptNumber;

    @Column(name = "http_status", updatable = false)
    private Integer httpStatus;

    @Column(name = "response_snippet", length = 512, updatable = false)
    private String responseSnippet;

    @Column(name = "latency_ms", nullable = false, updatable = false)
    private long latencyMs;

    @Column(name = "error_message", length = 512, updatable = false)
    private String errorMessage;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected WebhookDelivery() {
    }

    public WebhookDelivery(
            UUID id,
            UUID outboxEventId,
            UUID webhookEndpointId,
            int attemptNumber,
            Integer httpStatus,
            String responseSnippet,
            long latencyMs,
            String errorMessage) {
        this.id = id;
        this.outboxEventId = outboxEventId;
        this.webhookEndpointId = webhookEndpointId;
        this.attemptNumber = attemptNumber;
        this.httpStatus = httpStatus;
        this.responseSnippet = responseSnippet;
        this.latencyMs = latencyMs;
        this.errorMessage = errorMessage;
    }

    @PrePersist
    void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
    }

    public UUID getId() {
        return id;
    }

    public UUID getOutboxEventId() {
        return outboxEventId;
    }

    public UUID getWebhookEndpointId() {
        return webhookEndpointId;
    }

    public int getAttemptNumber() {
        return attemptNumber;
    }

    public Integer getHttpStatus() {
        return httpStatus;
    }

    public String getResponseSnippet() {
        return responseSnippet;
    }

    public long getLatencyMs() {
        return latencyMs;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
