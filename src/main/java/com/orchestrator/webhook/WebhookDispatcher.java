package com.orchestrator.webhook;

import com.orchestrator.domain.entity.OutboxEvent;
import com.orchestrator.domain.entity.WebhookDelivery;
import com.orchestrator.domain.entity.WebhookEndpoint;
import com.orchestrator.repository.WebhookDeliveryRepository;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

@Component
public class WebhookDispatcher {

    private static final Logger log = LoggerFactory.getLogger(WebhookDispatcher.class);

    public static final String HEADER_EVENT_ID = "X-Event-Id";
    public static final String HEADER_TIMESTAMP = "X-Timestamp";
    public static final String HEADER_SIGNATURE = "X-Signature";

    private final RestClient restClient;
    private final WebhookDeliveryRepository deliveryRepository;

    public WebhookDispatcher(WebhookDeliveryRepository deliveryRepository) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(2000);
        factory.setReadTimeout(3000);
        this.restClient = RestClient.builder().requestFactory(factory).build();
        this.deliveryRepository = deliveryRepository;
    }

    public boolean dispatch(OutboxEvent event, WebhookEndpoint endpoint, int attemptNumber) {
        long timestamp = Instant.now().getEpochSecond();
        String signature = HmacSigner.sign(endpoint.getSigningSecret(), timestamp, event.getPayload());

        long startMs = System.currentTimeMillis();
        Integer httpStatus = null;
        String snippet = null;
        String errorMessage = null;
        boolean delivered = false;

        try {
            ResponseEntity<String> response = restClient.post()
                    .uri(endpoint.getUrl())
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HEADER_EVENT_ID, event.getId().toString())
                    .header(HEADER_TIMESTAMP, String.valueOf(timestamp))
                    .header(HEADER_SIGNATURE, signature)
                    .body(event.getPayload())
                    .retrieve()
                    .toEntity(String.class);

            httpStatus = response.getStatusCode().value();
            snippet = truncate(response.getBody(), 500);
            delivered = response.getStatusCode().is2xxSuccessful();
        } catch (RestClientResponseException ex) {
            httpStatus = ex.getStatusCode().value();
            snippet = truncate(ex.getResponseBodyAsString(), 500);
            errorMessage = truncate("HTTP " + httpStatus + ": " + ex.getMessage(), 500);
        } catch (Exception ex) {
            errorMessage = truncate(ex.getClass().getSimpleName() + ": " + ex.getMessage(), 500);
        }

        long latencyMs = System.currentTimeMillis() - startMs;
        deliveryRepository.save(new WebhookDelivery(
                UUID.randomUUID(),
                event.getId(),
                endpoint.getId(),
                attemptNumber,
                httpStatus,
                snippet,
                latencyMs,
                errorMessage));

        if (!delivered) {
            log.warn("Webhook delivery failed for eventId={} endpoint={} attempt={} status={} err={}",
                    event.getId(), endpoint.getUrl(), attemptNumber, httpStatus, errorMessage);
        }
        return delivered;
    }

    private String truncate(String s, int maxLen) {
        if (s == null) {
            return null;
        }
        return s.length() <= maxLen ? s : s.substring(0, maxLen);
    }
}
