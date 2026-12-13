package com.orchestrator.webhook;

import com.orchestrator.domain.entity.WebhookEndpoint;
import com.orchestrator.repository.WebhookEndpointRepository;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WebhookService {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final WebhookEndpointRepository repository;

    public WebhookService(WebhookEndpointRepository repository) {
        this.repository = repository;
    }

    public record WebhookEndpointResponse(
            UUID id,
            String url,
            String signingSecret,
            boolean active,
            Instant createdAt
    ) {
    }

    @Transactional
    public WebhookEndpointResponse registerEndpoint(UUID merchantId, String url) {
        byte[] secretBytes = new byte[24];
        SECURE_RANDOM.nextBytes(secretBytes);
        String secret = "whsec_" + HexFormat.of().formatHex(secretBytes);

        WebhookEndpoint endpoint = new WebhookEndpoint(UUID.randomUUID(), merchantId, url, secret);
        WebhookEndpoint saved = repository.save(endpoint);
        return new WebhookEndpointResponse(
                saved.getId(), saved.getUrl(), saved.getSigningSecret(), saved.isActive(), saved.getCreatedAt());
    }

    @Transactional(readOnly = true)
    public List<WebhookEndpointResponse> listEndpoints(UUID merchantId) {
        return repository.findByMerchantIdOrderByCreatedAtDesc(merchantId).stream()
                .map(ep -> new WebhookEndpointResponse(
                        ep.getId(), ep.getUrl(), maskSecret(ep.getSigningSecret()), ep.isActive(), ep.getCreatedAt()))
                .toList();
    }

    private String maskSecret(String secret) {
        if (secret == null || secret.length() <= 10) {
            return "****";
        }
        return secret.substring(0, 10) + "****";
    }
}
