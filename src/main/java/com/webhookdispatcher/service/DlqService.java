package com.webhookdispatcher.service;

import com.webhookdispatcher.dto.DlqEventResponse;
import com.webhookdispatcher.entity.DeadLetterEvent;
import com.webhookdispatcher.entity.DlqStatus;
import com.webhookdispatcher.entity.EventRecord;
import com.webhookdispatcher.entity.EventStatus;
import com.webhookdispatcher.exception.ConflictException;
import com.webhookdispatcher.exception.ResourceNotFoundException;
import com.webhookdispatcher.repository.DeadLetterEventRepository;
import com.webhookdispatcher.repository.EventRecordRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Provides query and resolution operations for Dead-Letter Queue (DLQ) events.
 */
@Service
public class DlqService {

    private final DeadLetterEventRepository deadLetterEventRepository;
    private final EventRecordRepository eventRecordRepository;
    private final Clock clock;

    public DlqService(
            DeadLetterEventRepository deadLetterEventRepository,
            EventRecordRepository eventRecordRepository,
            Clock clock
    ) {
        this.deadLetterEventRepository = deadLetterEventRepository;
        this.eventRecordRepository = eventRecordRepository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Page<DlqEventResponse> list(DlqStatus status, String clientId, Pageable pageable) {
        Page<DeadLetterEvent> page;
        if (status != null) {
            page = deadLetterEventRepository.findByStatusOrderByFailedAtDesc(status, pageable);
        } else if (clientId != null && !clientId.isBlank()) {
            page = deadLetterEventRepository.findByClientIdOrderByFailedAtDesc(clientId.trim(), pageable);
        } else {
            page = deadLetterEventRepository.findAll(pageable);
        }
        return page.map(DlqEventResponse::from);
    }

    @Transactional(readOnly = true)
    public DlqEventResponse getById(UUID id) {
        DeadLetterEvent entry = deadLetterEventRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("DeadLetterEvent", id));
        return DlqEventResponse.from(entry);
    }

    @Transactional
    public DlqEventResponse replay(UUID id) {
        DeadLetterEvent entry = deadLetterEventRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("DeadLetterEvent", id));
        if (entry.getStatus() != DlqStatus.UNRESOLVED) {
            throw new ConflictException(
                    "DeadLetterEvent '" + id + "' cannot be replayed from status " + entry.getStatus()
            );
        }

        Instant now = clock.instant();
        EventRecord event = entry.getEvent();
        int replayBudget = Math.max(1, event.getSubscription().getMaxRetries());

        // Preserve monotonic attemptCount so DeliveryAttempt.attemptNumber remains unique.
        event.setStatus(EventStatus.PENDING);
        event.setNextRetryAt(now);
        event.setLastError(null);
        event.setMaxAttempts(event.getAttemptCount() + replayBudget);
        eventRecordRepository.save(event);

        entry.setStatus(DlqStatus.REPLAYED);
        entry.setReplayedAt(now);
        return DlqEventResponse.from(deadLetterEventRepository.save(entry));
    }

    @Transactional
    public DlqEventResponse discard(UUID id) {
        DeadLetterEvent entry = deadLetterEventRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("DeadLetterEvent", id));
        if (entry.getStatus() != DlqStatus.UNRESOLVED) {
            throw new ConflictException(
                    "DeadLetterEvent '" + id + "' cannot be discarded from status " + entry.getStatus()
            );
        }
        entry.setStatus(DlqStatus.DISCARDED);
        return DlqEventResponse.from(deadLetterEventRepository.save(entry));
    }
}
