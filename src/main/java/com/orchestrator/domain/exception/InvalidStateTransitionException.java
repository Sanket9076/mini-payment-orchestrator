package com.orchestrator.domain.exception;

import com.orchestrator.domain.enums.PaymentStatus;
import org.springframework.http.HttpStatus;

public class InvalidStateTransitionException extends OrchestratorException {

    private final PaymentStatus fromStatus;
    private final PaymentStatus toStatus;

    public InvalidStateTransitionException(PaymentStatus fromStatus, PaymentStatus toStatus) {
        super(
                HttpStatus.CONFLICT,
                "INVALID_STATE_TRANSITION",
                "Invalid payment state transition from " + fromStatus + " to " + toStatus);
        this.fromStatus = fromStatus;
        this.toStatus = toStatus;
    }

    public PaymentStatus getFromStatus() {
        return fromStatus;
    }

    public PaymentStatus getToStatus() {
        return toStatus;
    }
}
