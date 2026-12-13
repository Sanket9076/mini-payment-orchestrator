package com.orchestrator.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.orchestrator.api.dto.PaymentResponse;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Fast-path Redis cache for idempotent payment responses.
 * PostgreSQL remains the source of truth; Redis failures degrade gracefully to DB lookup.
 */
@Service
public class IdempotencyCacheService {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyCacheService.class);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final Duration ttl;

    public IdempotencyCacheService(
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            @Value("${orchestrator.idempotency.cache-ttl-hours:24}") long ttlHours) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.ttl = Duration.ofHours(ttlHours);
    }

    public record CachedEntry(String requestHash, PaymentResponse response) {
    }

    public Optional<CachedEntry> getPayment(UUID merchantId, String idempotencyKey) {
        String key = buildKey("payment", merchantId, idempotencyKey);
        try {
            String json = redisTemplate.opsForValue().get(key);
            if (json == null) {
                return Optional.empty();
            }
            return Optional.of(objectMapper.readValue(json, CachedEntry.class));
        } catch (Exception e) {
            log.warn("Redis idempotency get failed for key={}, falling back to DB: {}", key, e.getMessage());
            return Optional.empty();
        }
    }

    public void putPayment(UUID merchantId, String idempotencyKey, String requestHash, PaymentResponse response) {
        String key = buildKey("payment", merchantId, idempotencyKey);
        try {
            String json = objectMapper.writeValueAsString(new CachedEntry(requestHash, response));
            redisTemplate.opsForValue().set(key, json, ttl);
        } catch (Exception e) {
            log.warn("Redis idempotency put failed for key={}: {}", key, e.getMessage());
        }
    }

    private String buildKey(String scope, UUID merchantId, String idempotencyKey) {
        return "idemp:" + scope + ":" + merchantId + ":" + idempotencyKey;
    }
}
