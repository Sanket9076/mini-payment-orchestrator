package com.orchestrator.api.controller;

import com.orchestrator.api.dto.CreatePaymentRequest;
import com.orchestrator.api.dto.PaymentAttemptResponse;
import com.orchestrator.api.dto.PaymentEventResponse;
import com.orchestrator.api.dto.PaymentResponse;
import java.util.List;
import com.orchestrator.api.filter.MerchantPrincipal;
import com.orchestrator.domain.enums.PaymentStatus;
import com.orchestrator.service.PaymentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/payments")
@Validated
@Tag(name = "Payments", description = "Create and query payments with idempotency guarantees")
public class PaymentController {

    public static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    public static final String IDEMPOTENT_REPLAYED_HEADER = "X-Idempotent-Replayed";

    private final PaymentService paymentService;

    public PaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    @PostMapping
    @Operation(summary = "Create a payment (idempotent)")
    public ResponseEntity<PaymentResponse> createPayment(
            @AuthenticationPrincipal MerchantPrincipal merchant,
            @Parameter(description = "Unique idempotency key per logical payment", required = true)
            @RequestHeader(IDEMPOTENCY_KEY_HEADER) @NotBlank @Size(max = 128) String idempotencyKey,
            @Valid @RequestBody CreatePaymentRequest request) {

        PaymentService.IdempotencyResult<PaymentResponse> result =
                paymentService.createPayment(merchant.merchantId(), idempotencyKey.trim(), request);

        HttpStatus status = result.replayed() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status)
                .header(IDEMPOTENT_REPLAYED_HEADER, String.valueOf(result.replayed()))
                .body(result.body());
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get payment by ID")
    public ResponseEntity<PaymentResponse> getPayment(
            @AuthenticationPrincipal MerchantPrincipal merchant,
            @PathVariable UUID id) {
        return ResponseEntity.ok(paymentService.getPayment(merchant.merchantId(), id));
    }

    @GetMapping("/{id}/events")
    @Operation(summary = "Get append-only state transition audit events for a payment")
    public ResponseEntity<List<PaymentEventResponse>> getPaymentEvents(
            @AuthenticationPrincipal MerchantPrincipal merchant,
            @PathVariable UUID id) {
        return ResponseEntity.ok(paymentService.getPaymentEvents(merchant.merchantId(), id));
    }

    @GetMapping("/{id}/attempts")
    @Operation(summary = "Get all processor attempts for a payment")
    public ResponseEntity<List<PaymentAttemptResponse>> getPaymentAttempts(
            @AuthenticationPrincipal MerchantPrincipal merchant,
            @PathVariable UUID id) {
        return ResponseEntity.ok(paymentService.getPaymentAttempts(merchant.merchantId(), id));
    }

    @GetMapping
    @Operation(summary = "List payments for the authenticated merchant")
    public ResponseEntity<Page<PaymentResponse>> listPayments(
            @AuthenticationPrincipal MerchantPrincipal merchant,
            @RequestParam(required = false) PaymentStatus status,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return ResponseEntity.ok(paymentService.listPayments(merchant.merchantId(), status, pageable));
    }
}
