package com.orchestrator.repository;

import com.orchestrator.domain.entity.OutboxEvent;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

    /**
     * Claims due PENDING outbox events using PostgreSQL FOR UPDATE SKIP LOCKED
     * so multiple orchestrator replicas never deliver the same event concurrently.
     */
    @Query(value = """
            SELECT * FROM outbox_events
            WHERE status = 'PENDING' AND next_attempt_at <= :now
            ORDER BY next_attempt_at ASC
            LIMIT :batchSize
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<OutboxEvent> claimDueEvents(@Param("now") Instant now, @Param("batchSize") int batchSize);
}
