package com.webhookdispatcher.entity;

/**
 * Resolution state of an event stored in the Dead-Letter Queue (DLQ).
 */
public enum DlqStatus {
    UNRESOLVED,
    REPLAYED,
    DISCARDED
}
