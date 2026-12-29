package com.webhookdispatcher.repository;

import com.webhookdispatcher.entity.EventRecord;
import com.webhookdispatcher.entity.EventStatus;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EventRecordRepository extends JpaRepository<EventRecord, UUID> {

    Optional<EventRecord> findByClientIdAndIdempotencyKey(String clientId, String idempotencyKey);

    boolean existsByClientIdAndIdempotencyKey(String clientId, String idempotencyKey);

    List<EventRecord> findByStatusInAndNextRetryAtLessThanEqualOrderByCreatedAtAsc(
            Collection<EventStatus> statuses,
            Instant now,
            Pageable pageable
    );

    List<EventRecord> findBySubscriptionId(UUID subscriptionId);

    long countByStatus(EventStatus status);
}
