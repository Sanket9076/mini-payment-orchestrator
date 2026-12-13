package com.orchestrator.api.filter;

import com.orchestrator.domain.entity.Merchant;
import com.orchestrator.repository.MerchantRepository;
import com.orchestrator.service.HashingUtil;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Optional;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class ApiKeyAuthFilter extends OncePerRequestFilter {

    public static final String API_KEY_HEADER = "X-API-Key";

    private final MerchantRepository merchantRepository;
    private final byte[] adminApiKeyBytes;

    public ApiKeyAuthFilter(
            MerchantRepository merchantRepository,
            @Value("${orchestrator.admin.api-key}") String adminApiKey) {
        this.merchantRepository = merchantRepository;
        this.adminApiKeyBytes = adminApiKey.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        String apiKey = request.getHeader(API_KEY_HEADER);
        if (apiKey != null && !apiKey.isBlank()) {
            if (request.getRequestURI().startsWith("/admin/")) {
                byte[] provided = apiKey.getBytes(StandardCharsets.UTF_8);
                if (MessageDigest.isEqual(provided, adminApiKeyBytes)) {
                    var auth = new UsernamePasswordAuthenticationToken(
                            "admin",
                            null,
                            List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
                    SecurityContextHolder.getContext().setAuthentication(auth);
                }
            } else {
                String hash = HashingUtil.sha256Hex(apiKey);
                Optional<Merchant> merchantOpt = merchantRepository.findByApiKeyHashAndActiveTrue(hash);
                if (merchantOpt.isPresent()) {
                    Merchant merchant = merchantOpt.get();
                    MerchantPrincipal principal = new MerchantPrincipal(
                            merchant.getId(),
                            merchant.getName(),
                            merchant.getRateLimitPerSec());
                    var auth = new UsernamePasswordAuthenticationToken(
                            principal,
                            null,
                            List.of(new SimpleGrantedAuthority("ROLE_MERCHANT")));
                    SecurityContextHolder.getContext().setAuthentication(auth);
                    MDC.put(RequestIdFilter.MDC_MERCHANT_ID, merchant.getId().toString());
                }
            }
        }

        filterChain.doFilter(request, response);
    }
}
