package com.orchestrator.api.controller;

import com.orchestrator.api.dto.CreateRefundRequest;
import com.orchestrator.api.dto.RefundResponse;
import com.orchestrator.api.filter.MerchantPrincipal;
import com.orchestrator.service.PaymentService;
import com.orchestrator.service.RefundService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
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
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/payments/{paymentId}/refunds")
@Validated
@Tag(name = "Refunds", description = "Full and partial payment refunds with idempotency")
public class RefundController {

    private final RefundService refundService;

    public RefundController(RefundService refundService) {
        this.refundService = refundService;
    }

    @PostMapping
    @Operation(summary = "Create a full or partial refund for a payment")
    public ResponseEntity<RefundResponse> createRefund(
            @AuthenticationPrincipal MerchantPrincipal merchant,
            @PathVariable UUID paymentId,
            @RequestHeader(PaymentController.IDEMPOTENCY_KEY_HEADER) @NotBlank @Size(max = 128) String idempotencyKey,
            @Valid @RequestBody(required = false) CreateRefundRequest request) {

        CreateRefundRequest effectiveRequest = (request != null) ? request : new CreateRefundRequest(null, null);
        PaymentService.IdempotencyResult<RefundResponse> result = refundService.createRefund(
                merchant.merchantId(), paymentId, idempotencyKey.trim(), effectiveRequest);

        HttpStatus status = result.replayed() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status)
                .header(PaymentController.IDEMPOTENT_REPLAYED_HEADER, String.valueOf(result.replayed()))
                .body(result.body());
    }

    @GetMapping
    @Operation(summary = "List refunds for a payment")
    public ResponseEntity<List<RefundResponse>> listRefunds(
            @AuthenticationPrincipal MerchantPrincipal merchant,
            @PathVariable UUID paymentId) {
        return ResponseEntity.ok(refundService.listRefunds(merchant.merchantId(), paymentId));
    }
}
