package com.webhookdispatcher.entity;

/**
 * Outcome of a single outbound webhook HTTP delivery attempt.
 */
public enum DeliveryStatus {
    SUCCESS,
    FAILURE,
    TIMEOUT
}
