package com.webhookdispatcher.entity;

/**
 * Lifecycle state of an ingested webhook event.
 */
public enum EventStatus {
    PENDING,
    PROCESSING,
    RETRYING,
    DELIVERED,
    DEAD_LETTERED
}
