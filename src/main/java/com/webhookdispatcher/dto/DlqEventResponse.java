package com.webhookdispatcher.dto;

import com.webhookdispatcher.entity.DeadLetterEvent;
import com.webhookdispatcher.entity.DlqStatus;
import java.time.Instant;
import java.util.UUID;

/**
 * Public API representation of an event in the Dead-Letter Queue (DLQ).
 */
public record DlqEventResponse(
        UUID id,
        UUID eventId,
        UUID subscriptionId,
        String clientId,
        String eventType,
        String payload,
        String failureReason,
        int totalAttempts,
        DlqStatus status,
        Instant failedAt,
        Instant replayedAt,
        Instant updatedAt
) {

    public static DlqEventResponse from(DeadLetterEvent entry) {
        return new DlqEventResponse(
                entry.getId(),
                entry.getEvent().getId(),
                entry.getSubscriptionId(),
                entry.getClientId(),
                entry.getEventType(),
                entry.getPayload(),
                entry.getFailureReason(),
                entry.getTotalAttempts(),
                entry.getStatus(),
                entry.getFailedAt(),
                entry.getReplayedAt(),
                entry.getUpdatedAt()
        );
    }
}
