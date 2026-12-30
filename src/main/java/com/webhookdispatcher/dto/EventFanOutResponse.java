package com.webhookdispatcher.dto;

import java.util.List;

/**
 * Response returned with HTTP {@code 202 Accepted} for topic-based fan-out publishing.
 */
public record EventFanOutResponse(
        String clientId,
        String eventType,
        String idempotencyKey,
        int matchedSubscriptions,
        List<EventAcceptedResponse> acceptedEvents
) {
}
