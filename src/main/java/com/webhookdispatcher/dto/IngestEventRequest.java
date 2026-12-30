package com.webhookdispatcher.dto;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/**
 * Request body for ingesting a webhook event to be asynchronously delivered.
 */
public record IngestEventRequest(
        @NotNull(message = "subscriptionId is required")
        UUID subscriptionId,

        @NotBlank(message = "eventType is required")
        @Size(max = 120, message = "eventType must not exceed 120 characters")
        String eventType,

        @NotNull(message = "payload is required")
        JsonNode payload
) {
}
