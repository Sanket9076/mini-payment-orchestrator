package com.orchestrator.api.filter;

import java.util.UUID;

public record MerchantPrincipal(
        UUID merchantId,
        String merchantName,
        int rateLimitPerSec
) {
}
