package com.orchestrator.repository;

import com.orchestrator.domain.entity.WebhookEndpoint;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WebhookEndpointRepository extends JpaRepository<WebhookEndpoint, UUID> {

    List<WebhookEndpoint> findByMerchantIdAndActiveTrue(UUID merchantId);

    List<WebhookEndpoint> findByMerchantIdOrderByCreatedAtDesc(UUID merchantId);
}
