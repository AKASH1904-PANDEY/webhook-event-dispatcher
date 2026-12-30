package com.webhookdispatcher.dto;

import com.webhookdispatcher.entity.EventRecord;
import com.webhookdispatcher.entity.EventStatus;
import java.time.Instant;
import java.util.UUID;

/**
 * Response body returned with HTTP {@code 202 Accepted} when an event is queued for dispatch.
 */
public record EventAcceptedResponse(
        UUID eventId,
        UUID subscriptionId,
        String clientId,
        String eventType,
        String idempotencyKey,
        EventStatus status,
        String signature,
        Instant createdAt
) {

    public static EventAcceptedResponse from(EventRecord record) {
        return new EventAcceptedResponse(
                record.getId(),
                record.getSubscription().getId(),
                record.getClientId(),
                record.getEventType(),
                record.getIdempotencyKey(),
                record.getStatus(),
                record.getSignature(),
                record.getCreatedAt()
        );
    }
}
