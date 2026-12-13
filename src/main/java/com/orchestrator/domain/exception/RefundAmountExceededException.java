package com.orchestrator.domain.exception;

import org.springframework.http.HttpStatus;

public class RefundAmountExceededException extends OrchestratorException {

    public RefundAmountExceededException(String message) {
        super(HttpStatus.UNPROCESSABLE_ENTITY, "REFUND_AMOUNT_EXCEEDED", message);
    }
}
