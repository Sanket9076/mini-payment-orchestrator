package com.orchestrator.api.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import jakarta.servlet.FilterChain;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class RateLimitFilterTest {

    private StringRedisTemplate redisTemplate;
    private RateLimitFilter filter;

    @BeforeEach
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        filter = new RateLimitFilter(redisTemplate, mapper);

        MerchantPrincipal principal = new MerchantPrincipal(UUID.randomUUID(), "TestMerchant", 2);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        principal, null, List.of(new SimpleGrantedAuthority("ROLE_MERCHANT"))));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void allowsRequestsWithinLimitAndBlocksWhenExceeded() throws Exception {
        FilterChain chain = mock(FilterChain.class);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any())).thenReturn(2L);

        MockHttpServletResponse okResp = new MockHttpServletResponse();
        filter.doFilterInternal(new MockHttpServletRequest(), okResp, chain);
        verify(chain).doFilter(any(), any());

        when(redisTemplate.execute(any(RedisScript.class), anyList(), any())).thenReturn(3L);
        MockHttpServletResponse blockedResp = new MockHttpServletResponse();
        FilterChain blockedChain = mock(FilterChain.class);
        filter.doFilterInternal(new MockHttpServletRequest(), blockedResp, blockedChain);

        assertThat(blockedResp.getStatus()).isEqualTo(429);
        assertThat(blockedResp.getHeader("Retry-After")).isEqualTo("1");
        assertThat(blockedResp.getContentAsString()).contains("RATE_LIMIT_EXCEEDED");
        verifyNoInteractions(blockedChain);
    }

    @Test
    void failsOpenWhenRedisThrows() throws Exception {
        FilterChain chain = mock(FilterChain.class);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any()))
                .thenThrow(new RuntimeException("Redis down"));

        MockHttpServletResponse resp = new MockHttpServletResponse();
        filter.doFilterInternal(new MockHttpServletRequest(), resp, chain);
        verify(chain).doFilter(any(), any());
    }
}
