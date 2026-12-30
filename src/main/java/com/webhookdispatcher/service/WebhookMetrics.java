package com.webhookdispatcher.service;

import com.webhookdispatcher.entity.DeliveryStatus;
import com.webhookdispatcher.entity.DlqStatus;
import com.webhookdispatcher.repository.DeadLetterEventRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/**
 * Registers and updates domain-specific Micrometer metrics exposed via {@code /actuator/metrics}.
 */
@Component
public class WebhookMetrics {

    public static final String EVENTS_INGESTED = "webhook.events.ingested";
    public static final String EVENTS_FANOUT = "webhook.events.fanout";
    public static final String EVENTS_RATE_LIMITED = "webhook.events.rate_limited";
    public static final String EVENTS_DUPLICATE = "webhook.events.duplicate";
    public static final String DISPATCH_SUCCESS = "webhook.dispatch.success";
    public static final String DISPATCH_FAILURE = "webhook.dispatch.failure";
    public static final String DISPATCH_TIMEOUT = "webhook.dispatch.timeout";
    public static final String DISPATCH_DLQ = "webhook.dispatch.dlq";
    public static final String DISPATCH_DURATION = "webhook.dispatch.duration";
    public static final String DLQ_UNRESOLVED = "webhook.dlq.unresolved";

    private final Counter ingestedCounter;
    private final Counter fanOutCounter;
    private final Counter rateLimitedCounter;
    private final Counter duplicateCounter;
    private final Counter dispatchSuccessCounter;
    private final Counter dispatchFailureCounter;
    private final Counter dispatchTimeoutCounter;
    private final Counter dispatchDlqCounter;
    private final Timer dispatchDurationTimer;

    public WebhookMetrics(MeterRegistry meterRegistry, DeadLetterEventRepository deadLetterEventRepository) {
        this.ingestedCounter = Counter.builder(EVENTS_INGESTED)
                .description("Total webhook events accepted and queued for delivery")
                .register(meterRegistry);
        this.fanOutCounter = Counter.builder(EVENTS_FANOUT)
                .description("Total topic-based fan-out publish requests accepted")
                .register(meterRegistry);
        this.rateLimitedCounter = Counter.builder(EVENTS_RATE_LIMITED)
                .description("Total ingestion requests rejected with HTTP 429")
                .register(meterRegistry);
        this.duplicateCounter = Counter.builder(EVENTS_DUPLICATE)
                .description("Total ingestion requests rejected due to duplicate Idempotency-Key")
                .register(meterRegistry);
        this.dispatchSuccessCounter = Counter.builder(DISPATCH_SUCCESS)
                .description("Total successful outbound webhook delivery attempts")
                .register(meterRegistry);
        this.dispatchFailureCounter = Counter.builder(DISPATCH_FAILURE)
                .description("Total failed outbound webhook delivery attempts (non-2xx or I/O error)")
                .register(meterRegistry);
        this.dispatchTimeoutCounter = Counter.builder(DISPATCH_TIMEOUT)
                .description("Total timed-out outbound webhook delivery attempts")
                .register(meterRegistry);
        this.dispatchDlqCounter = Counter.builder(DISPATCH_DLQ)
                .description("Total webhook events transitioned to the Dead-Letter Queue")
                .register(meterRegistry);
        this.dispatchDurationTimer = Timer.builder(DISPATCH_DURATION)
                .description("Outbound webhook HTTP delivery attempt latency")
                .register(meterRegistry);

        Gauge.builder(DLQ_UNRESOLVED, deadLetterEventRepository,
                        repo -> repo.countByStatus(DlqStatus.UNRESOLVED))
                .description("Current count of UNRESOLVED events in the Dead-Letter Queue")
                .register(meterRegistry);
    }

    public void recordEventIngested() {
        ingestedCounter.increment();
    }

    public void recordFanOutPublish() {
        fanOutCounter.increment();
    }

    public void recordRateLimited() {
        rateLimitedCounter.increment();
    }

    public void recordDuplicate() {
        duplicateCounter.increment();
    }

    public void recordDeliveryAttempt(DeliveryStatus status, long durationMs) {
        dispatchDurationTimer.record(Math.max(0L, durationMs), TimeUnit.MILLISECONDS);
        switch (status) {
            case SUCCESS -> dispatchSuccessCounter.increment();
            case FAILURE -> dispatchFailureCounter.increment();
            case TIMEOUT -> dispatchTimeoutCounter.increment();
        }
    }

    public void recordMovedToDlq() {
        dispatchDlqCounter.increment();
    }
}
