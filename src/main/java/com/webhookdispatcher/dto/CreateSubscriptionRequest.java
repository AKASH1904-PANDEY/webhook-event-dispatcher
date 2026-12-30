package com.webhookdispatcher.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Request body for registering a new webhook subscription.
 */
public record CreateSubscriptionRequest(
        @NotBlank(message = "clientId is required")
        @Size(max = 100, message = "clientId must not exceed 100 characters")
        String clientId,

        @NotBlank(message = "name is required")
        @Size(max = 120, message = "name must not exceed 120 characters")
        String name,

        @NotBlank(message = "targetUrl is required")
        @Size(max = 1024, message = "targetUrl must not exceed 1024 characters")
        @Pattern(
                regexp = "^https?://.+",
                message = "targetUrl must start with http:// or https://"
        )
        String targetUrl,

        @NotBlank(message = "secretKey is required")
        @Size(min = 8, max = 256, message = "secretKey must be between 8 and 256 characters")
        String secretKey,

        @NotBlank(message = "eventTypeFilter is required")
        @Size(max = 255, message = "eventTypeFilter must not exceed 255 characters")
        String eventTypeFilter,

        @Min(value = 1, message = "maxRetries must be at least 1")
        @Max(value = 10, message = "maxRetries must not exceed 10")
        Integer maxRetries
) {
}
