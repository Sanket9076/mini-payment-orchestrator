package com.orchestrator.api.controller;

import com.orchestrator.api.filter.MerchantPrincipal;
import com.orchestrator.webhook.WebhookService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/webhooks")
@Tag(name = "Webhooks", description = "Register and inspect merchant webhook endpoints")
public class WebhookController {

    private final WebhookService webhookService;

    public WebhookController(WebhookService webhookService) {
        this.webhookService = webhookService;
    }

    public record RegisterWebhookRequest(
            @NotBlank(message = "url is required")
            @Size(max = 512)
            @Pattern(regexp = "^https?://.+", message = "url must start with http:// or https://")
            String url
    ) {
    }

    @PostMapping
    @Operation(summary = "Register a webhook endpoint (returns HMAC signing secret once)")
    public ResponseEntity<WebhookService.WebhookEndpointResponse> register(
            @AuthenticationPrincipal MerchantPrincipal merchant,
            @Valid @RequestBody RegisterWebhookRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(webhookService.registerEndpoint(merchant.merchantId(), request.url()));
    }

    @GetMapping
    @Operation(summary = "List registered webhook endpoints")
    public ResponseEntity<List<WebhookService.WebhookEndpointResponse>> list(
            @AuthenticationPrincipal MerchantPrincipal merchant) {
        return ResponseEntity.ok(webhookService.listEndpoints(merchant.merchantId()));
    }
}
