package com.webhookdispatcher.dispatcher;

import com.webhookdispatcher.entity.DeliveryStatus;

/**
 * Outcome of a single outbound webhook HTTP delivery attempt.
 */
public record DeliveryResult(
        DeliveryStatus status,
        Integer httpStatusCode,
        String responseBody,
        String errorMessage,
        long durationMs
) {

    public boolean isSuccess() {
        return status == DeliveryStatus.SUCCESS;
    }

    public static DeliveryResult success(int httpStatusCode, String responseBody, long durationMs) {
        return new DeliveryResult(DeliveryStatus.SUCCESS, httpStatusCode, responseBody, null, durationMs);
    }

    public static DeliveryResult failure(
            Integer httpStatusCode,
            String responseBody,
            String errorMessage,
            long durationMs
    ) {
        return new DeliveryResult(DeliveryStatus.FAILURE, httpStatusCode, responseBody, errorMessage, durationMs);
    }

    public static DeliveryResult timeout(String errorMessage, long durationMs) {
        return new DeliveryResult(DeliveryStatus.TIMEOUT, null, null, errorMessage, durationMs);
    }
}
