package com.webhookdispatcher.repository;

import com.webhookdispatcher.entity.DeadLetterEvent;
import com.webhookdispatcher.entity.DlqStatus;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeadLetterEventRepository extends JpaRepository<DeadLetterEvent, UUID> {

    Optional<DeadLetterEvent> findByEventId(UUID eventId);

    Page<DeadLetterEvent> findByStatusOrderByFailedAtDesc(DlqStatus status, Pageable pageable);

    Page<DeadLetterEvent> findByClientIdOrderByFailedAtDesc(String clientId, Pageable pageable);

    long countByStatus(DlqStatus status);
}
