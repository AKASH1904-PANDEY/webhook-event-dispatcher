package com.webhookdispatcher.dispatcher;

import java.util.UUID;

/**
 * Abstraction over outbound HTTP delivery of signed webhook payloads.
 */
public interface WebhookHttpClient {

    DeliveryResult deliver(
            String targetUrl,
            String payload,
            String signature,
            String eventType,
            UUID eventId,
            int attemptNumber
    );
}
