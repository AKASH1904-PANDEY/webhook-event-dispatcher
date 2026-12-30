package com.webhookdispatcher.dispatcher;

import com.webhookdispatcher.config.DispatcherProperties;
import com.webhookdispatcher.service.SignatureService;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * {@link WebhookHttpClient} implementation backed by the JDK {@link HttpClient}.
 */
@Component
public class JdkWebhookHttpClient implements WebhookHttpClient {

    public static final String EVENT_TYPE_HEADER = "X-Webhook-Event-Type";
    public static final String EVENT_ID_HEADER = "X-Webhook-Event-Id";
    public static final String DELIVERY_ATTEMPT_HEADER = "X-Webhook-Delivery-Attempt";
    private static final int MAX_ERROR_MESSAGE_LENGTH = 1024;

    private final HttpClient httpClient;
    private final Duration readTimeout;
    private final int maxResponseBodyLength;

    public JdkWebhookHttpClient(HttpClient httpClient, DispatcherProperties properties) {
        this.httpClient = httpClient;
        this.readTimeout = properties.getReadTimeout();
        this.maxResponseBodyLength = properties.getMaxResponseBodyLength();
    }

    @Override
    public DeliveryResult deliver(
            String targetUrl,
            String payload,
            String signature,
            String eventType,
            UUID eventId,
            int attemptNumber
    ) {
        long startNanos = System.nanoTime();
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(targetUrl))
                    .timeout(readTimeout)
                    .header("Content-Type", "application/json")
                    .header(EVENT_TYPE_HEADER, eventType)
                    .header(EVENT_ID_HEADER, eventId.toString())
                    .header(DELIVERY_ATTEMPT_HEADER, String.valueOf(attemptNumber));

            if (signature != null && !signature.isBlank()) {
                builder.header(SignatureService.SIGNATURE_HEADER, signature);
            }

            HttpRequest request = builder
                    .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                    .build();

            HttpResponse<String> response = httpClient.send(
                    request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
            );
            long durationMs = elapsedMillis(startNanos);
            int statusCode = response.statusCode();
            String body = truncate(response.body(), maxResponseBodyLength);

            if (statusCode >= 200 && statusCode < 300) {
                return DeliveryResult.success(statusCode, body, durationMs);
            }
            return DeliveryResult.failure(statusCode, body, "HTTP " + statusCode, durationMs);
        } catch (HttpTimeoutException ex) {
            return DeliveryResult.timeout(
                    truncate("Request timed out after " + readTimeout.toMillis() + " ms", MAX_ERROR_MESSAGE_LENGTH),
                    elapsedMillis(startNanos)
            );
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return DeliveryResult.failure(null, null, "Delivery interrupted", elapsedMillis(startNanos));
        } catch (IOException | IllegalArgumentException ex) {
            return DeliveryResult.failure(
                    null,
                    null,
                    truncate(ex.getClass().getSimpleName() + ": " + ex.getMessage(), MAX_ERROR_MESSAGE_LENGTH),
                    elapsedMillis(startNanos)
            );
        }
    }

    private static long elapsedMillis(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }

    private static String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }
}
