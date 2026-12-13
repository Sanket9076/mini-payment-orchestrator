package com.orchestrator.domain.statemachine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.orchestrator.domain.entity.Payment;
import com.orchestrator.domain.enums.PaymentStatus;
import com.orchestrator.domain.exception.InvalidStateTransitionException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PaymentStateMachineTest {

    private final PaymentStateMachine stateMachine = new PaymentStateMachine();

    @ParameterizedTest
    @CsvSource({
            "CREATED, PROCESSING",
            "PROCESSING, SUCCESS",
            "PROCESSING, FAILED",
            "SUCCESS, PARTIALLY_REFUNDED",
            "SUCCESS, REFUNDED",
            "PARTIALLY_REFUNDED, PARTIALLY_REFUNDED",
            "PARTIALLY_REFUNDED, REFUNDED"
    })
    void validTransitionsSucceed(PaymentStatus from, PaymentStatus to) {
        Payment payment = newPaymentWithStatus(from);
        PaymentStatus previous = stateMachine.transition(payment, to);

        assertThat(previous).isEqualTo(from);
        assertThat(payment.getStatus()).isEqualTo(to);
    }

    @ParameterizedTest
    @CsvSource({
            "CREATED, SUCCESS",
            "CREATED, FAILED",
            "CREATED, REFUNDED",
            "PROCESSING, CREATED",
            "PROCESSING, REFUNDED",
            "SUCCESS, CREATED",
            "SUCCESS, PROCESSING",
            "SUCCESS, FAILED",
            "FAILED, CREATED",
            "FAILED, PROCESSING",
            "FAILED, SUCCESS",
            "FAILED, REFUNDED",
            "REFUNDED, CREATED",
            "REFUNDED, PROCESSING",
            "REFUNDED, SUCCESS",
            "REFUNDED, PARTIALLY_REFUNDED"
    })
    void invalidTransitionsThrowTypedException(PaymentStatus from, PaymentStatus to) {
        Payment payment = newPaymentWithStatus(from);

        assertThatThrownBy(() -> stateMachine.transition(payment, to))
                .isInstanceOf(InvalidStateTransitionException.class)
                .satisfies(ex -> {
                    InvalidStateTransitionException typed = (InvalidStateTransitionException) ex;
                    assertThat(typed.getFromStatus()).isEqualTo(from);
                    assertThat(typed.getToStatus()).isEqualTo(to);
                    assertThat(typed.getErrorCode()).isEqualTo("INVALID_STATE_TRANSITION");
                });

        // Status must remain unchanged after failed transition
        assertThat(payment.getStatus()).isEqualTo(from);
    }

    @Test
    void nullFromOrToCannotTransition() {
        assertThat(stateMachine.canTransition(null, PaymentStatus.CREATED)).isFalse();
        assertThat(stateMachine.canTransition(PaymentStatus.CREATED, null)).isFalse();
    }

    private Payment newPaymentWithStatus(PaymentStatus status) {
        Payment payment = new Payment(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "key-" + UUID.randomUUID(),
                "hash",
                1000L,
                "USD",
                "ref-1",
                "tok_1");
        payment.setStatus(status);
        return payment;
    }
}
