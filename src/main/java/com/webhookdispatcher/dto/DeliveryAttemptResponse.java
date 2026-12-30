package com.webhookdispatcher.dto;

import com.webhookdispatcher.entity.DeliveryAttempt;
import com.webhookdispatcher.entity.DeliveryStatus;
import java.time.Instant;
import java.util.UUID;

/**
 * Public representation of an outbound webhook delivery attempt.
 */
public record DeliveryAttemptResponse(
        UUID id,
        int attemptNumber,
        DeliveryStatus status,
        Integer httpStatusCode,
        String errorMessage,
        long durationMs,
        Instant attemptedAt
) {

    public static DeliveryAttemptResponse from(DeliveryAttempt attempt) {
        return new DeliveryAttemptResponse(
                attempt.getId(),
                attempt.getAttemptNumber(),
                attempt.getStatus(),
                attempt.getHttpStatusCode(),
                attempt.getErrorMessage(),
                attempt.getDurationMs(),
                attempt.getAttemptedAt()
        );
    }
}
