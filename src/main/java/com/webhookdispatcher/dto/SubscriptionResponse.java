package com.webhookdispatcher.dto;

import com.webhookdispatcher.entity.WebhookSubscription;
import java.time.Instant;
import java.util.UUID;

/**
 * Public API representation of a {@link WebhookSubscription} (signing secret omitted).
 */
public record SubscriptionResponse(
        UUID id,
        String clientId,
        String name,
        String targetUrl,
        String eventTypeFilter,
        boolean active,
        int maxRetries,
        Instant createdAt,
        Instant updatedAt
) {

    public static SubscriptionResponse from(WebhookSubscription subscription) {
        return new SubscriptionResponse(
                subscription.getId(),
                subscription.getClientId(),
                subscription.getName(),
                subscription.getTargetUrl(),
                subscription.getEventTypeFilter(),
                subscription.isActive(),
                subscription.getMaxRetries(),
                subscription.getCreatedAt(),
                subscription.getUpdatedAt()
        );
    }
}
