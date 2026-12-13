package com.orchestrator.repository;

import com.orchestrator.domain.entity.WebhookDelivery;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WebhookDeliveryRepository extends JpaRepository<WebhookDelivery, UUID> {

    List<WebhookDelivery> findByOutboxEventIdOrderByAttemptNumberAsc(UUID outboxEventId);
}
