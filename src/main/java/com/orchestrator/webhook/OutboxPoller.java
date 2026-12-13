package com.orchestrator.webhook;

import com.orchestrator.domain.entity.OutboxEvent;
import com.orchestrator.domain.entity.WebhookEndpoint;
import com.orchestrator.domain.enums.OutboxStatus;
import com.orchestrator.repository.OutboxEventRepository;
import com.orchestrator.repository.WebhookEndpointRepository;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Polls due outbox events using PostgreSQL FOR UPDATE SKIP LOCKED, delivers signed webhooks
 * with exponential backoff, and dead-letters events after maxAttempts.
 */
@Component
public class OutboxPoller {

    private static final Logger log = LoggerFactory.getLogger(OutboxPoller.class);

    private final OutboxEventRepository outboxEventRepository;
    private final WebhookEndpointRepository webhookEndpointRepository;
    private final WebhookDispatcher dispatcher;
    private final int batchSize;
    private final int maxAttempts;
    private final long baseRetryDelaySeconds;

    public OutboxPoller(
            OutboxEventRepository outboxEventRepository,
            WebhookEndpointRepository webhookEndpointRepository,
            WebhookDispatcher dispatcher,
            @Value("${orchestrator.webhooks.batch-size:20}") int batchSize,
            @Value("${orchestrator.webhooks.max-attempts:5}") int maxAttempts,
            @Value("${orchestrator.webhooks.base-retry-delay-seconds:5}") long baseRetryDelaySeconds) {
        this.outboxEventRepository = outboxEventRepository;
        this.webhookEndpointRepository = webhookEndpointRepository;
        this.dispatcher = dispatcher;
        this.batchSize = batchSize;
        this.maxAttempts = maxAttempts;
        this.baseRetryDelaySeconds = baseRetryDelaySeconds;
    }

    @Scheduled(fixedDelayString = "${orchestrator.webhooks.poll-interval-ms:2000}")
    @Transactional
    public void pollAndDeliver() {
        List<OutboxEvent> dueEvents = outboxEventRepository.claimDueEvents(Instant.now(), batchSize);
        for (OutboxEvent event : dueEvents) {
            processEvent(event);
        }
    }

    void processEvent(OutboxEvent event) {
        List<WebhookEndpoint> endpoints = webhookEndpointRepository
                .findByMerchantIdAndActiveTrue(event.getMerchantId());

        if (endpoints.isEmpty()) {
            event.setStatus(OutboxStatus.DELIVERED);
            outboxEventRepository.save(event);
            return;
        }

        int attemptNumber = event.getAttemptCount() + 1;
        boolean allDelivered = true;
        for (WebhookEndpoint endpoint : endpoints) {
            boolean ok = dispatcher.dispatch(event, endpoint, attemptNumber);
            if (!ok) {
                allDelivered = false;
            }
        }

        event.setAttemptCount(attemptNumber);
        if (allDelivered) {
            event.setStatus(OutboxStatus.DELIVERED);
            event.setLastError(null);
            log.info("Outbox event id={} type={} delivered on attempt #{}",
                    event.getId(), event.getEventType(), attemptNumber);
        } else if (attemptNumber >= maxAttempts) {
            event.setStatus(OutboxStatus.DEAD_LETTERED);
            event.setLastError("Exhausted max delivery attempts (" + maxAttempts + ")");
            log.error("Outbox event id={} type={} DEAD_LETTERED after {} attempts",
                    event.getId(), event.getEventType(), attemptNumber);
        } else {
            long delaySeconds = baseRetryDelaySeconds * (1L << Math.min(attemptNumber - 1, 10));
            event.setNextAttemptAt(Instant.now().plusSeconds(delaySeconds));
            event.setLastError("Delivery failed on attempt #" + attemptNumber);
        }
        outboxEventRepository.save(event);
    }
}
