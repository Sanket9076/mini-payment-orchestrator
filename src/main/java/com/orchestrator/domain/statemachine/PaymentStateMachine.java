package com.orchestrator.domain.statemachine;

import com.orchestrator.domain.entity.Payment;
import com.orchestrator.domain.enums.PaymentStatus;
import com.orchestrator.domain.exception.InvalidStateTransitionException;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Central state machine governing all legal PaymentStatus transitions.
 * Terminal states (FAILED, REFUNDED) have no outgoing transitions.
 */
@Component
public class PaymentStateMachine {

    private static final Map<PaymentStatus, Set<PaymentStatus>> ALLOWED_TRANSITIONS =
            new EnumMap<>(PaymentStatus.class);

    static {
        ALLOWED_TRANSITIONS.put(PaymentStatus.CREATED, EnumSet.of(
                PaymentStatus.PROCESSING));
        ALLOWED_TRANSITIONS.put(PaymentStatus.PROCESSING, EnumSet.of(
                PaymentStatus.SUCCESS,
                PaymentStatus.FAILED));
        ALLOWED_TRANSITIONS.put(PaymentStatus.SUCCESS, EnumSet.of(
                PaymentStatus.PARTIALLY_REFUNDED,
                PaymentStatus.REFUNDED));
        ALLOWED_TRANSITIONS.put(PaymentStatus.PARTIALLY_REFUNDED, EnumSet.of(
                PaymentStatus.PARTIALLY_REFUNDED,
                PaymentStatus.REFUNDED));
        ALLOWED_TRANSITIONS.put(PaymentStatus.FAILED, EnumSet.noneOf(PaymentStatus.class));
        ALLOWED_TRANSITIONS.put(PaymentStatus.REFUNDED, EnumSet.noneOf(PaymentStatus.class));
    }

    public boolean canTransition(PaymentStatus from, PaymentStatus to) {
        if (from == null || to == null) {
            return false;
        }
        return ALLOWED_TRANSITIONS.getOrDefault(from, Set.of()).contains(to);
    }

    public PaymentStatus transition(Payment payment, PaymentStatus targetStatus) {
        PaymentStatus current = payment.getStatus();
        if (!canTransition(current, targetStatus)) {
            throw new InvalidStateTransitionException(current, targetStatus);
        }
        payment.setStatus(targetStatus);
        return current;
    }
}
