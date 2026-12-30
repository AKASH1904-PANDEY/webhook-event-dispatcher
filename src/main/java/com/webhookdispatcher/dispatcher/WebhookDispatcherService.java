package com.webhookdispatcher.dispatcher;

import com.webhookdispatcher.config.DispatcherProperties;
import com.webhookdispatcher.entity.DeadLetterEvent;
import com.webhookdispatcher.entity.DeliveryAttempt;
import com.webhookdispatcher.entity.DlqStatus;
import com.webhookdispatcher.entity.EventRecord;
import com.webhookdispatcher.entity.EventStatus;
import com.webhookdispatcher.repository.DeadLetterEventRepository;
import com.webhookdispatcher.repository.DeliveryAttemptRepository;
import com.webhookdispatcher.repository.EventRecordRepository;
import com.webhookdispatcher.service.WebhookMetrics;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Asynchronous webhook dispatcher with bounded worker pool, exponential backoff retries,
 * and Dead-Letter Queue (DLQ) transition when retry budgets are exhausted.
 * <p>
 * Outbound HTTP calls run outside database transactions so slow downstream endpoints
 * never hold JDBC connections.
 */
@Service
public class WebhookDispatcherService {

    private static final Logger log = LoggerFactory.getLogger(WebhookDispatcherService.class);
    private static final List<EventStatus> DISPATCHABLE_STATUSES =
            List.of(EventStatus.PENDING, EventStatus.RETRYING);
    private static final int MAX_ERROR_LENGTH = 1024;

    private record DispatchTask(
            UUID eventId,
            String targetUrl,
            String payload,
            String signature,
            String eventType,
            int attemptNumber,
            int maxAttempts
    ) {
    }

    private final EventRecordRepository eventRecordRepository;
    private final DeliveryAttemptRepository deliveryAttemptRepository;
    private final DeadLetterEventRepository deadLetterEventRepository;
    private final WebhookHttpClient webhookHttpClient;
    private final BackoffCalculator backoffCalculator;
    private final DispatcherProperties properties;
    private final Clock clock;
    private final ExecutorService executor;
    private final TransactionTemplate transactionTemplate;
    private final WebhookMetrics metrics;

    public WebhookDispatcherService(
            EventRecordRepository eventRecordRepository,
            DeliveryAttemptRepository deliveryAttemptRepository,
            DeadLetterEventRepository deadLetterEventRepository,
            WebhookHttpClient webhookHttpClient,
            BackoffCalculator backoffCalculator,
            DispatcherProperties properties,
            Clock clock,
            @Qualifier("dispatcherExecutor") ExecutorService executor,
            TransactionTemplate transactionTemplate,
            WebhookMetrics metrics
    ) {
        this.eventRecordRepository = eventRecordRepository;
        this.deliveryAttemptRepository = deliveryAttemptRepository;
        this.deadLetterEventRepository = deadLetterEventRepository;
        this.webhookHttpClient = webhookHttpClient;
        this.backoffCalculator = backoffCalculator;
        this.properties = properties;
        this.clock = clock;
        this.executor = executor;
        this.transactionTemplate = transactionTemplate;
        this.metrics = metrics;
    }

    /**
     * Periodically polls for due events and dispatches them asynchronously.
     */
    @Scheduled(fixedDelayString = "${app.dispatcher.poll-interval-ms:5000}")
    public void pollAndDispatch() {
        if (!properties.isEnabled()) {
            return;
        }
        int processed = dispatchDueEvents();
        if (processed > 0) {
            log.debug("Processed {} due webhook event(s)", processed);
        }
    }

    /**
     * Claims up to {@code batchSize} due events, executes delivery on the worker pool,
     * waits for batch completion, and returns the count of claimed events processed.
     */
    public int dispatchDueEvents() {
        Instant now = clock.instant();
        List<UUID> candidateIds = eventRecordRepository
                .findByStatusInAndNextRetryAtLessThanEqualOrderByCreatedAtAsc(
                        DISPATCHABLE_STATUSES,
                        now,
                        PageRequest.of(0, properties.getBatchSize())
                )
                .stream()
                .map(EventRecord::getId)
                .toList();

        if (candidateIds.isEmpty()) {
            return 0;
        }

        List<CompletableFuture<Void>> futures = new ArrayList<>();
        for (UUID eventId : candidateIds) {
            Optional<DispatchTask> claimed = claimEvent(eventId);
            if (claimed.isPresent()) {
                DispatchTask task = claimed.get();
                futures.add(CompletableFuture.runAsync(() -> executeAndRecord(task), executor));
            }
        }

        CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();
        return futures.size();
    }

    private Optional<DispatchTask> claimEvent(UUID eventId) {
        return transactionTemplate.execute(status -> {
            Optional<EventRecord> found = eventRecordRepository.findById(eventId);
            if (found.isEmpty()) {
                return Optional.empty();
            }
            EventRecord event = found.get();
            if (!DISPATCHABLE_STATUSES.contains(event.getStatus())) {
                return Optional.empty();
            }
            event.setStatus(EventStatus.PROCESSING);
            int nextAttemptNumber = (int) deliveryAttemptRepository.countByEventId(event.getId()) + 1;
            String targetUrl = event.getSubscription().getTargetUrl();
            eventRecordRepository.save(event);

            return Optional.of(new DispatchTask(
                    event.getId(),
                    targetUrl,
                    event.getPayload(),
                    event.getSignature(),
                    event.getEventType(),
                    nextAttemptNumber,
                    event.getMaxAttempts()
            ));
        });
    }

    private void executeAndRecord(DispatchTask task) {
        DeliveryResult result = webhookHttpClient.deliver(
                task.targetUrl(),
                task.payload(),
                task.signature(),
                task.eventType(),
                task.eventId(),
                task.attemptNumber()
        );
        transactionTemplate.executeWithoutResult(status -> recordOutcome(task, result));
    }

    private void recordOutcome(DispatchTask task, DeliveryResult result) {
        EventRecord event = eventRecordRepository.findById(task.eventId()).orElse(null);
        if (event == null) {
            log.warn("Event {} disappeared before delivery outcome could be recorded", task.eventId());
            return;
        }

        String truncatedError = truncate(result.errorMessage(), MAX_ERROR_LENGTH);
        deliveryAttemptRepository.save(new DeliveryAttempt(
                event,
                task.attemptNumber(),
                result.status(),
                result.httpStatusCode(),
                result.responseBody(),
                truncatedError,
                result.durationMs()
        ));
        metrics.recordDeliveryAttempt(result.status(), result.durationMs());

        Instant now = clock.instant();
        event.setAttemptCount(task.attemptNumber());

        if (result.isSuccess()) {
            event.setStatus(EventStatus.DELIVERED);
            event.setDeliveredAt(now);
            event.setNextRetryAt(null);
            event.setLastError(null);
            eventRecordRepository.save(event);
            return;
        }

        String failureReason = truncatedError != null ? truncatedError : "Delivery failed";
        event.setLastError(failureReason);

        if (task.attemptNumber() >= event.getMaxAttempts()) {
            event.setStatus(EventStatus.DEAD_LETTERED);
            event.setNextRetryAt(null);
            eventRecordRepository.save(event);
            upsertDeadLetterEvent(event, failureReason, task.attemptNumber());
            metrics.recordMovedToDlq();
            log.warn(
                    "Event {} exhausted {} attempt(s) and moved to DLQ: {}",
                    event.getId(), task.attemptNumber(), failureReason
            );
        } else {
            Duration delay = backoffCalculator.delayForAttempt(task.attemptNumber());
            event.setStatus(EventStatus.RETRYING);
            event.setNextRetryAt(now.plus(delay));
            eventRecordRepository.save(event);
            log.info(
                    "Event {} attempt {} failed ({}); retrying in {} ms",
                    event.getId(), task.attemptNumber(), failureReason, delay.toMillis()
            );
        }
    }

    private void upsertDeadLetterEvent(EventRecord event, String failureReason, int totalAttempts) {
        DeadLetterEvent dlqEntry = deadLetterEventRepository.findByEventId(event.getId())
                .map(existing -> {
                    existing.setFailureReason(failureReason);
                    existing.setTotalAttempts(totalAttempts);
                    existing.setStatus(DlqStatus.UNRESOLVED);
                    return existing;
                })
                .orElseGet(() -> new DeadLetterEvent(
                        event,
                        event.getSubscription().getId(),
                        event.getClientId(),
                        event.getEventType(),
                        event.getPayload(),
                        failureReason,
                        totalAttempts
                ));
        deadLetterEventRepository.save(dlqEntry);
    }

    private static String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }
}
