package com.webhookdispatcher.dto;

import com.webhookdispatcher.entity.EventRecord;
import com.webhookdispatcher.entity.EventStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Detailed status view of a single webhook event including its delivery attempt history.
 */
public record EventStatusResponse(
        UUID eventId,
        UUID subscriptionId,
        String clientId,
        String eventType,
        String idempotencyKey,
        EventStatus status,
        int attemptCount,
        int maxAttempts,
        Instant nextRetryAt,
        String lastError,
        Instant deliveredAt,
        Instant createdAt,
        Instant updatedAt,
        List<DeliveryAttemptResponse> deliveryAttempts
) {

    public static EventStatusResponse from(EventRecord record, List<DeliveryAttemptResponse> attempts) {
        return new EventStatusResponse(
                record.getId(),
                record.getSubscription().getId(),
                record.getClientId(),
                record.getEventType(),
                record.getIdempotencyKey(),
                record.getStatus(),
                record.getAttemptCount(),
                record.getMaxAttempts(),
                record.getNextRetryAt(),
                record.getLastError(),
                record.getDeliveredAt(),
                record.getCreatedAt(),
                record.getUpdatedAt(),
                attempts
        );
    }
}
