package com.orchestrator.api.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.orchestrator.api.dto.ErrorResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Per-merchant fixed-window rate limiter backed by an atomic Redis Lua script.
 * Fails open if Redis is unavailable so cache outages never block payments.
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);

    private static final DefaultRedisScript<Long> INCREMENT_WITH_EXPIRE = new DefaultRedisScript<>(
            """
            local current = redis.call('INCR', KEYS[1])
            if current == 1 then
                redis.call('EXPIRE', KEYS[1], ARGV[1])
            end
            return current
            """,
            Long.class);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public RateLimitFilter(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof MerchantPrincipal merchant) {
            long currentSecond = Instant.now().getEpochSecond();
            String key = "ratelimit:" + merchant.merchantId() + ":" + currentSecond;
            try {
                Long count = redisTemplate.execute(INCREMENT_WITH_EXPIRE, List.of(key), "2");
                if (count != null && count > merchant.rateLimitPerSec()) {
                    response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
                    response.setHeader("Retry-After", "1");
                    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                    ErrorResponse err = new ErrorResponse(
                            "RATE_LIMIT_EXCEEDED",
                            "Rate limit exceeded (" + merchant.rateLimitPerSec() + " req/s)",
                            MDC.get(RequestIdFilter.MDC_REQUEST_ID),
                            Instant.now());
                    objectMapper.writeValue(response.getOutputStream(), err);
                    return;
                }
            } catch (Exception ex) {
                log.warn("Redis rate limiter unavailable, failing open: {}", ex.getMessage());
            }
        }

        filterChain.doFilter(request, response);
    }
}
