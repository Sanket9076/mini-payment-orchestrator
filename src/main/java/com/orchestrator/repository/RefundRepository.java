package com.orchestrator.repository;

import com.orchestrator.domain.entity.Refund;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RefundRepository extends JpaRepository<Refund, UUID> {

    Optional<Refund> findByMerchantIdAndIdempotencyKey(UUID merchantId, String idempotencyKey);

    List<Refund> findByPaymentIdOrderByCreatedAtDesc(UUID paymentId);
}
