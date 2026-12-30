package com.webhookdispatcher.dto;

import jakarta.validation.constraints.NotNull;

/**
 * Request body for activating or pausing a webhook subscription.
 */
public record UpdateSubscriptionStatusRequest(
        @NotNull(message = "active flag is required")
        Boolean active
) {
}
