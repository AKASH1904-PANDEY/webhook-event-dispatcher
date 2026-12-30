package com.webhookdispatcher.dispatcher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.webhookdispatcher.entity.DeadLetterEvent;
import com.webhookdispatcher.entity.DeliveryAttempt;
import com.webhookdispatcher.entity.DeliveryStatus;
import com.webhookdispatcher.entity.DlqStatus;
import com.webhookdispatcher.entity.EventRecord;
import com.webhookdispatcher.entity.EventStatus;
import com.webhookdispatcher.entity.WebhookSubscription;
import com.webhookdispatcher.repository.DeadLetterEventRepository;
import com.webhookdispatcher.repository.DeliveryAttemptRepository;
import com.webhookdispatcher.repository.EventRecordRepository;
import com.webhookdispatcher.repository.WebhookSubscriptionRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "app.dispatcher.enabled=false",
        "app.dispatcher.initial-backoff=5s",
        "app.dispatcher.backoff-multiplier=2.0",
        "app.dispatcher.max-backoff=60s",
        "app.dispatcher.batch-size=10"
})
class WebhookDispatcherIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private WebhookDispatcherService dispatcherService;

    @Autowired
    private WebhookSubscriptionRepository subscriptionRepository;

    @Autowired
    private EventRecordRepository eventRecordRepository;

    @Autowired
    private DeliveryAttemptRepository deliveryAttemptRepository;

    @Autowired
    private DeadLetterEventRepository deadLetterEventRepository;

    @MockitoBean
    private WebhookHttpClient webhookHttpClient;

    @BeforeEach
    void setUp() {
        deadLetterEventRepository.deleteAll();
        deliveryAttemptRepository.deleteAll();
        eventRecordRepository.deleteAll();
        subscriptionRepository.deleteAll();
    }

    @Test
    void deliversPendingEventOnFirstAttemptAndRecordsSignatureHeader() {
        WebhookSubscription sub = createSubscription(3);
        EventRecord event = createEvent(sub, "idem-ok-1", "sha256=expected-sig", 3);

        when(webhookHttpClient.deliver(anyString(), anyString(), anyString(), anyString(), any(UUID.class), anyInt()))
                .thenReturn(DeliveryResult.success(200, "OK", 42L));

        int processed = dispatcherService.dispatchDueEvents();

        assertThat(processed).isEqualTo(1);
        verify(webhookHttpClient).deliver(
                sub.getTargetUrl(),
                event.getPayload(),
                "sha256=expected-sig",
                event.getEventType(),
                event.getId(),
                1
        );

        EventRecord reloaded = eventRecordRepository.findById(event.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(EventStatus.DELIVERED);
        assertThat(reloaded.getAttemptCount()).isEqualTo(1);
        assertThat(reloaded.getDeliveredAt()).isNotNull();
        assertThat(reloaded.getNextRetryAt()).isNull();

        List<DeliveryAttempt> attempts = deliveryAttemptRepository
                .findByEventIdOrderByAttemptNumberAsc(event.getId());
        assertThat(attempts).hasSize(1);
        assertThat(attempts.get(0).getStatus()).isEqualTo(DeliveryStatus.SUCCESS);
        assertThat(attempts.get(0).getHttpStatusCode()).isEqualTo(200);
    }

    @Test
    void retriesFailedAndTimedOutEventsWithExponentialBackoffThenSucceeds() {
        WebhookSubscription sub = createSubscription(3);
        EventRecord event = createEvent(sub, "idem-retry-1", "sha256=sig", 3);

        // Attempt 1 fails with HTTP 503.
        when(webhookHttpClient.deliver(anyString(), anyString(), anyString(), anyString(), any(UUID.class), anyInt()))
                .thenReturn(DeliveryResult.failure(503, "Unavailable", "HTTP 503", 100L));

        Instant beforeFirst = Instant.now();
        assertThat(dispatcherService.dispatchDueEvents()).isEqualTo(1);

        EventRecord afterFirst = eventRecordRepository.findById(event.getId()).orElseThrow();
        assertThat(afterFirst.getStatus()).isEqualTo(EventStatus.RETRYING);
        assertThat(afterFirst.getAttemptCount()).isEqualTo(1);
        assertThat(afterFirst.getNextRetryAt()).isAfter(beforeFirst.plusSeconds(4));

        // Not due yet -> dispatcher skips it.
        assertThat(dispatcherService.dispatchDueEvents()).isZero();

        // Force retry due; attempt 2 times out -> backoff 10s.
        afterFirst.setNextRetryAt(Instant.now().minusSeconds(1));
        eventRecordRepository.saveAndFlush(afterFirst);

        when(webhookHttpClient.deliver(anyString(), anyString(), anyString(), anyString(), any(UUID.class), anyInt()))
                .thenReturn(DeliveryResult.timeout("Request timed out", 5000L));

        Instant beforeSecond = Instant.now();
        assertThat(dispatcherService.dispatchDueEvents()).isEqualTo(1);

        EventRecord afterSecond = eventRecordRepository.findById(event.getId()).orElseThrow();
        assertThat(afterSecond.getStatus()).isEqualTo(EventStatus.RETRYING);
        assertThat(afterSecond.getAttemptCount()).isEqualTo(2);
        assertThat(afterSecond.getNextRetryAt()).isAfter(beforeSecond.plusSeconds(9));

        // Force retry due; attempt 3 succeeds.
        afterSecond.setNextRetryAt(Instant.now().minusSeconds(1));
        eventRecordRepository.saveAndFlush(afterSecond);

        when(webhookHttpClient.deliver(anyString(), anyString(), anyString(), anyString(), any(UUID.class), anyInt()))
                .thenReturn(DeliveryResult.success(204, "", 30L));

        assertThat(dispatcherService.dispatchDueEvents()).isEqualTo(1);

        EventRecord finalState = eventRecordRepository.findById(event.getId()).orElseThrow();
        assertThat(finalState.getStatus()).isEqualTo(EventStatus.DELIVERED);
        assertThat(finalState.getAttemptCount()).isEqualTo(3);

        List<DeliveryAttempt> attempts = deliveryAttemptRepository
                .findByEventIdOrderByAttemptNumberAsc(event.getId());
        assertThat(attempts)
                .extracting(DeliveryAttempt::getAttemptNumber, DeliveryAttempt::getStatus)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(1, DeliveryStatus.FAILURE),
                        org.assertj.core.groups.Tuple.tuple(2, DeliveryStatus.TIMEOUT),
                        org.assertj.core.groups.Tuple.tuple(3, DeliveryStatus.SUCCESS)
                );
    }

    @Test
    void movesEventToDlqOnMaxRetriesAndReplaysSuccessfullyViaEndpoint() throws Exception {
        WebhookSubscription sub = createSubscription(2);
        EventRecord event = createEvent(sub, "idem-dlq-replay", "sha256=sig", 2);

        when(webhookHttpClient.deliver(anyString(), anyString(), anyString(), anyString(), any(UUID.class), anyInt()))
                .thenReturn(DeliveryResult.failure(500, "Server Error", "HTTP 500", 50L));

        // Attempt 1 -> RETRYING.
        dispatcherService.dispatchDueEvents();
        EventRecord mid = eventRecordRepository.findById(event.getId()).orElseThrow();
        mid.setNextRetryAt(Instant.now().minusSeconds(1));
        eventRecordRepository.saveAndFlush(mid);

        // Attempt 2 -> DEAD_LETTERED + DLQ entry created.
        dispatcherService.dispatchDueEvents();

        EventRecord deadLettered = eventRecordRepository.findById(event.getId()).orElseThrow();
        assertThat(deadLettered.getStatus()).isEqualTo(EventStatus.DEAD_LETTERED);
        assertThat(deadLettered.getAttemptCount()).isEqualTo(2);

        DeadLetterEvent dlq = deadLetterEventRepository.findByEventId(event.getId()).orElseThrow();
        assertThat(dlq.getStatus()).isEqualTo(DlqStatus.UNRESOLVED);
        assertThat(dlq.getTotalAttempts()).isEqualTo(2);

        // Replay via REST API.
        mockMvc.perform(post("/api/v1/dlq/{id}/replay", dlq.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(dlq.getId().toString()))
                .andExpect(jsonPath("$.status").value("REPLAYED"))
                .andExpect(jsonPath("$.replayedAt").isNotEmpty());

        // Double replay returns 409 Conflict.
        mockMvc.perform(post("/api/v1/dlq/{id}/replay", dlq.getId()))
                .andExpect(status().isConflict());

        // Next dispatch uses monotonic attemptNumber=3 and delivers successfully.
        when(webhookHttpClient.deliver(anyString(), anyString(), anyString(), anyString(), any(UUID.class), anyInt()))
                .thenReturn(DeliveryResult.success(200, "OK", 25L));

        assertThat(dispatcherService.dispatchDueEvents()).isEqualTo(1);

        EventRecord recovered = eventRecordRepository.findById(event.getId()).orElseThrow();
        assertThat(recovered.getStatus()).isEqualTo(EventStatus.DELIVERED);
        assertThat(recovered.getAttemptCount()).isEqualTo(3);

        List<DeliveryAttempt> attempts = deliveryAttemptRepository
                .findByEventIdOrderByAttemptNumberAsc(event.getId());
        assertThat(attempts)
                .extracting(DeliveryAttempt::getAttemptNumber, DeliveryAttempt::getStatus)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(1, DeliveryStatus.FAILURE),
                        org.assertj.core.groups.Tuple.tuple(2, DeliveryStatus.FAILURE),
                        org.assertj.core.groups.Tuple.tuple(3, DeliveryStatus.SUCCESS)
                );
    }

    @Test
    void reEntersExistingDlqRowWhenReplayedEventExhaustsRetryBudgetAgain() throws Exception {
        WebhookSubscription sub = createSubscription(1);
        EventRecord event = createEvent(sub, "idem-dlq-repeat", "sha256=sig", 1);

        when(webhookHttpClient.deliver(anyString(), anyString(), anyString(), anyString(), any(UUID.class), anyInt()))
                .thenReturn(DeliveryResult.failure(502, "Bad Gateway", "HTTP 502", 40L));

        dispatcherService.dispatchDueEvents();
        DeadLetterEvent dlq = deadLetterEventRepository.findByEventId(event.getId()).orElseThrow();
        UUID originalDlqId = dlq.getId();

        mockMvc.perform(post("/api/v1/dlq/{id}/replay", originalDlqId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REPLAYED"));

        // Replay also fails -> existing DLQ row updated back to UNRESOLVED without unique violation.
        when(webhookHttpClient.deliver(anyString(), anyString(), anyString(), anyString(), any(UUID.class), anyInt()))
                .thenReturn(DeliveryResult.failure(504, "Gateway Timeout", "HTTP 504", 75L));

        dispatcherService.dispatchDueEvents();

        assertThat(deadLetterEventRepository.count()).isEqualTo(1L);
        DeadLetterEvent updatedDlq = deadLetterEventRepository.findById(originalDlqId).orElseThrow();
        assertThat(updatedDlq.getStatus()).isEqualTo(DlqStatus.UNRESOLVED);
        assertThat(updatedDlq.getTotalAttempts()).isEqualTo(2);
        assertThat(updatedDlq.getFailureReason()).isEqualTo("HTTP 504");
    }

    private WebhookSubscription createSubscription(int maxRetries) {
        WebhookSubscription sub = new WebhookSubscription(
                "client-dispatch",
                "Dispatch Test Hook",
                "https://example.com/webhooks/" + UUID.randomUUID(),
                "dispatch-secret-1234",
                "order.created"
        );
        sub.setMaxRetries(maxRetries);
        return subscriptionRepository.saveAndFlush(sub);
    }

    private EventRecord createEvent(WebhookSubscription sub, String idemKey, String signature, int maxAttempts) {
        EventRecord event = new EventRecord(
                sub,
                sub.getClientId(),
                idemKey,
                "order.created",
                "{\"orderId\":123}",
                signature,
                maxAttempts
        );
        event.setNextRetryAt(Instant.now().minusSeconds(5));
        return eventRecordRepository.saveAndFlush(event);
    }
}
