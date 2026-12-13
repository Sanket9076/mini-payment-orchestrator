package com.orchestrator.domain.exception;

import org.springframework.http.HttpStatus;

public class IdempotencyConflictException extends OrchestratorException {

    public IdempotencyConflictException(String message) {
        super(HttpStatus.UNPROCESSABLE_ENTITY, "IDEMPOTENCY_CONFLICT", message);
    }
}
