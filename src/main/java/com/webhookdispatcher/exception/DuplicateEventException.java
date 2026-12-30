package com.webhookdispatcher.exception;

import java.util.UUID;

/**
 * Thrown when an event is submitted with an {@code Idempotency-Key} already used by the same client.
 */
public class DuplicateEventException extends ConflictException {

    private final UUID existingEventId;

    public DuplicateEventException(String clientId, String idempotencyKey, UUID existingEventId) {
        super(buildMessage(clientId, idempotencyKey, existingEventId));
        this.existingEventId = existingEventId;
    }

    public UUID getExistingEventId() {
        return existingEventId;
    }

    private static String buildMessage(String clientId, String idempotencyKey, UUID existingEventId) {
        String base = "Duplicate event for client '" + clientId
                + "' with Idempotency-Key '" + idempotencyKey + "'";
        return existingEventId != null ? base + " (existing eventId: " + existingEventId + ")" : base;
    }
}
