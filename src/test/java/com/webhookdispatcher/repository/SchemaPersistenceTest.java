package com.webhookdispatcher.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.webhookdispatcher.entity.DeadLetterEvent;
import com.webhookdispatcher.entity.DeliveryAttempt;
import com.webhookdispatcher.entity.DeliveryStatus;
import com.webhookdispatcher.entity.DlqStatus;
import com.webhookdispatcher.entity.EventRecord;
import com.webhookdispatcher.entity.EventStatus;
import com.webhookdispatcher.entity.WebhookSubscription;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class SchemaPersistenceTest {

    @Autowired
    private WebhookSubscriptionRepository subscriptionRepository;

    @Autowired
    private EventRecordRepository eventRecordRepository;

    @Autowired
    private DeliveryAttemptRepository deliveryAttemptRepository;

    @Autowired
    private DeadLetterEventRepository deadLetterEventRepository;

    @Autowired
    private EntityManager entityManager;

    @Test
    void persistsWebhookSubscriptionWithDefaultsAndRedactsSecretInToString() {
        WebhookSubscription saved = subscriptionRepository.saveAndFlush(new WebhookSubscription(
                "client-alpha",
                "Orders Hook",
                "https://example.com/webhooks/orders",
                "super-secret-hmac-key",
                "order.created"
        ));

        assertThat(saved.getId()).isNotNull();
        assertThat(saved.isActive()).isTrue();
        assertThat(saved.getMaxRetries()).isEqualTo(WebhookSubscription.DEFAULT_MAX_RETRIES);
        assertThat(saved.getCreatedAt()).isNotNull();
        assertThat(saved.getUpdatedAt()).isNotNull();
        assertThat(saved.toString())
                .doesNotContain("super-secret-hmac-key")
                .contains("[REDACTED]");
    }

    @Test
    void enforcesUniqueSubscriptionPerClientUrlAndFilter() {
        subscriptionRepository.saveAndFlush(new WebhookSubscription(
                "client-alpha",
                "Orders Hook",
                "https://example.com/hook",
                "secret-1",
                "order.created"
        ));

        assertThatThrownBy(() -> subscriptionRepository.saveAndFlush(new WebhookSubscription(
                "client-alpha",
                "Duplicate Hook",
                "https://example.com/hook",
                "secret-2",
                "order.created"
        ))).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void findsActiveSubscriptionsMatchingExactEventTypeOrWildcard() {
        WebhookSubscription exact = subscriptionRepository.saveAndFlush(new WebhookSubscription(
                "client-a", "Exact", "https://a.example/hook", "sec-1", "order.created"
        ));
        WebhookSubscription wildcard = subscriptionRepository.saveAndFlush(new WebhookSubscription(
                "client-b", "Wildcard", "https://b.example/hook", "sec-2", "*"
        ));
        WebhookSubscription inactive = new WebhookSubscription(
                "client-c", "Inactive", "https://c.example/hook", "sec-3", "order.created"
        );
        inactive.setActive(false);
        subscriptionRepository.saveAndFlush(inactive);
        subscriptionRepository.saveAndFlush(new WebhookSubscription(
                "client-d", "Other", "https://d.example/hook", "sec-4", "payment.failed"
        ));

        List<WebhookSubscription> matches = subscriptionRepository
                .findByActiveTrueAndEventTypeFilterIn(List.of("order.created", "*"));

        assertThat(matches)
                .extracting(WebhookSubscription::getId)
                .containsExactlyInAnyOrder(exact.getId(), wildcard.getId());
    }

    @Test
    void enforcesIdempotencyKeyUniquenessPerClientOnly() {
        WebhookSubscription subA = createSubscription("client-a", "https://a.example/hook");
        WebhookSubscription subB = createSubscription("client-b", "https://b.example/hook");

        EventRecord first = eventRecordRepository.saveAndFlush(new EventRecord(
                subA,
                "client-a",
                "idem-123",
                "order.created",
                "{\"orderId\":1}",
                "sha256=abc",
                5
        ));

        // Same idempotency key for a different client is allowed.
        EventRecord otherClient = eventRecordRepository.saveAndFlush(new EventRecord(
                subB,
                "client-b",
                "idem-123",
                "order.created",
                "{\"orderId\":2}",
                "sha256=def",
                5
        ));

        assertThat(first.getId()).isNotNull();
        assertThat(otherClient.getId()).isNotNull();

        Optional<EventRecord> found = eventRecordRepository
                .findByClientIdAndIdempotencyKey("client-a", "idem-123");
        assertThat(found).isPresent();
        assertThat(found.get().getId()).isEqualTo(first.getId());

        // Duplicate idempotency key for the same client fails at DB constraint level.
        assertThatThrownBy(() -> eventRecordRepository.saveAndFlush(new EventRecord(
                subA,
                "client-a",
                "idem-123",
                "order.created",
                "{\"orderId\":3}",
                "sha256=ghi",
                5
        ))).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void findsOnlyDuePendingOrRetryingEventsInCreationOrder() {
        WebhookSubscription sub = createSubscription("client-a", "https://a.example/hook");
        Instant now = Instant.now();

        EventRecord duePending = new EventRecord(
                sub, "client-a", "k1", "order.created", "{}", "sig", 5
        );
        duePending.setNextRetryAt(now.minusSeconds(10));
        duePending = eventRecordRepository.saveAndFlush(duePending);

        EventRecord dueRetrying = new EventRecord(
                sub, "client-a", "k2", "order.created", "{}", "sig", 5
        );
        dueRetrying.setStatus(EventStatus.RETRYING);
        dueRetrying.setNextRetryAt(now.minusSeconds(1));
        dueRetrying = eventRecordRepository.saveAndFlush(dueRetrying);

        EventRecord futureRetry = new EventRecord(
                sub, "client-a", "k3", "order.created", "{}", "sig", 5
        );
        futureRetry.setStatus(EventStatus.RETRYING);
        futureRetry.setNextRetryAt(now.plusSeconds(300));
        eventRecordRepository.saveAndFlush(futureRetry);

        EventRecord delivered = new EventRecord(
                sub, "client-a", "k4", "order.created", "{}", "sig", 5
        );
        delivered.setStatus(EventStatus.DELIVERED);
        delivered.setDeliveredAt(now);
        eventRecordRepository.saveAndFlush(delivered);

        List<EventRecord> due = eventRecordRepository
                .findByStatusInAndNextRetryAtLessThanEqualOrderByCreatedAtAsc(
                        List.of(EventStatus.PENDING, EventStatus.RETRYING),
                        now,
                        PageRequest.of(0, 10)
                );

        assertThat(due)
                .extracting(EventRecord::getId)
                .containsExactly(duePending.getId(), dueRetrying.getId());
    }

    @Test
    void persistsOrderedDeliveryAttemptsAndEnforcesAttemptNumberUniqueness() {
        WebhookSubscription sub = createSubscription("client-a", "https://a.example/hook");
        EventRecord event = eventRecordRepository.saveAndFlush(new EventRecord(
                sub, "client-a", "k-attempt", "order.created", "{\"ok\":true}", "sig", 3
        ));

        deliveryAttemptRepository.saveAndFlush(new DeliveryAttempt(
                event, 1, DeliveryStatus.FAILURE, 503, "Service Unavailable", "HTTP 503", 120L
        ));
        deliveryAttemptRepository.saveAndFlush(new DeliveryAttempt(
                event, 2, DeliveryStatus.SUCCESS, 200, "OK", null, 85L
        ));

        List<DeliveryAttempt> attempts = deliveryAttemptRepository
                .findByEventIdOrderByAttemptNumberAsc(event.getId());
        assertThat(attempts).hasSize(2);
        assertThat(attempts)
                .extracting(DeliveryAttempt::getAttemptNumber, DeliveryAttempt::getStatus)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(1, DeliveryStatus.FAILURE),
                        org.assertj.core.groups.Tuple.tuple(2, DeliveryStatus.SUCCESS)
                );
        assertThat(attempts.get(0).getAttemptedAt()).isNotNull();

        assertThatThrownBy(() -> deliveryAttemptRepository.saveAndFlush(new DeliveryAttempt(
                event, 1, DeliveryStatus.TIMEOUT, null, null, "Read timeout", 5000L
        ))).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void persistsDeadLetterEventAndEnforcesSingleDlqEntryPerEvent() {
        WebhookSubscription sub = createSubscription("client-a", "https://a.example/hook");
        EventRecord event = eventRecordRepository.saveAndFlush(new EventRecord(
                sub, "client-a", "k-dlq", "payment.failed", "{\"amount\":99}", "sig", 3
        ));
        event.setStatus(EventStatus.DEAD_LETTERED);
        event.setAttemptCount(3);
        eventRecordRepository.saveAndFlush(event);

        DeadLetterEvent dlq = deadLetterEventRepository.saveAndFlush(new DeadLetterEvent(
                event,
                sub.getId(),
                event.getClientId(),
                event.getEventType(),
                event.getPayload(),
                "Exhausted 3 attempts: HTTP 500",
                3
        ));

        assertThat(dlq.getId()).isNotNull();
        assertThat(dlq.getStatus()).isEqualTo(DlqStatus.UNRESOLVED);
        assertThat(dlq.getFailedAt()).isNotNull();
        assertThat(dlq.getUpdatedAt()).isNotNull();

        Page<DeadLetterEvent> unresolved = deadLetterEventRepository
                .findByStatusOrderByFailedAtDesc(DlqStatus.UNRESOLVED, PageRequest.of(0, 10));
        assertThat(unresolved.getContent())
                .extracting(DeadLetterEvent::getId)
                .containsExactly(dlq.getId());

        assertThat(deadLetterEventRepository.findByEventId(event.getId())).isPresent();
        assertThat(deadLetterEventRepository.countByStatus(DlqStatus.UNRESOLVED)).isEqualTo(1L);

        assertThatThrownBy(() -> deadLetterEventRepository.saveAndFlush(new DeadLetterEvent(
                event,
                sub.getId(),
                event.getClientId(),
                event.getEventType(),
                event.getPayload(),
                "Duplicate DLQ entry",
                3
        ))).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void updatesTimestampOnEventModification() throws InterruptedException {
        WebhookSubscription sub = createSubscription("client-a", "https://a.example/hook");
        EventRecord event = eventRecordRepository.saveAndFlush(new EventRecord(
                sub, "client-a", "k-ts", "order.created", "{}", "sig", 5
        ));
        Instant initialUpdatedAt = event.getUpdatedAt();

        Thread.sleep(20L);
        event.setAttemptCount(1);
        event.setStatus(EventStatus.RETRYING);
        EventRecord updated = eventRecordRepository.saveAndFlush(event);
        entityManager.clear();

        EventRecord reloaded = eventRecordRepository.findById(updated.getId()).orElseThrow();
        assertThat(reloaded.getUpdatedAt()).isAfterOrEqualTo(initialUpdatedAt);
        assertThat(reloaded.getStatus()).isEqualTo(EventStatus.RETRYING);
        assertThat(reloaded.getAttemptCount()).isEqualTo(1);
    }

    private WebhookSubscription createSubscription(String clientId, String url) {
        return subscriptionRepository.saveAndFlush(new WebhookSubscription(
                clientId, "Test Hook", url, "test-secret", "order.created"
        ));
    }
}
