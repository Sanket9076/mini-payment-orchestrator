package com.orchestrator.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.orchestrator.domain.entity.OutboxEvent;
import com.orchestrator.domain.entity.WebhookEndpoint;
import com.orchestrator.domain.enums.OutboxStatus;
import com.orchestrator.repository.OutboxEventRepository;
import com.orchestrator.repository.WebhookEndpointRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OutboxPollerTest {

    private OutboxEventRepository outboxRepo;
    private WebhookEndpointRepository endpointRepo;
    private WebhookDispatcher dispatcher;
    private OutboxPoller poller;

    private final UUID merchantId = UUID.randomUUID();
    private WebhookEndpoint endpoint;

    @BeforeEach
    void setUp() {
        outboxRepo = mock(OutboxEventRepository.class);
        endpointRepo = mock(WebhookEndpointRepository.class);
        dispatcher = mock(WebhookDispatcher.class);
        poller = new OutboxPoller(outboxRepo, endpointRepo, dispatcher, 10, 3, 5);

        endpoint = new WebhookEndpoint(UUID.randomUUID(), merchantId, "https://example.com/hook", "whsec_123");
        when(endpointRepo.findByMerchantIdAndActiveTrue(merchantId)).thenReturn(List.of(endpoint));
    }

    @Test
    void marksEventDeliveredWhenAllEndpointsSucceed() {
        OutboxEvent event = new OutboxEvent(
                UUID.randomUUID(), "PAYMENT", UUID.randomUUID(), merchantId, "payment.success", "{}");
        when(dispatcher.dispatch(event, endpoint, 1)).thenReturn(true);

        poller.processEvent(event);

        assertThat(event.getStatus()).isEqualTo(OutboxStatus.DELIVERED);
        assertThat(event.getAttemptCount()).isEqualTo(1);
        verify(outboxRepo).save(event);
    }

    @Test
    void schedulesExponentialBackoffAndDeadLettersAfterMaxAttempts() {
        OutboxEvent event = new OutboxEvent(
                UUID.randomUUID(), "PAYMENT", UUID.randomUUID(), merchantId, "payment.failed", "{}");
        when(dispatcher.dispatch(any(), any(), anyInt())).thenReturn(false);

        Instant beforeAttempt1 = Instant.now();
        poller.processEvent(event);
        assertThat(event.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(event.getAttemptCount()).isEqualTo(1);
        assertThat(event.getNextAttemptAt()).isAfterOrEqualTo(beforeAttempt1.plusSeconds(4));

        poller.processEvent(event);
        assertThat(event.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(event.getAttemptCount()).isEqualTo(2);

        poller.processEvent(event);
        assertThat(event.getStatus()).isEqualTo(OutboxStatus.DEAD_LETTERED);
        assertThat(event.getAttemptCount()).isEqualTo(3);
    }
}
