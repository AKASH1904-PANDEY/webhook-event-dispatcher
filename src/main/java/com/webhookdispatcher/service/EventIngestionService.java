package com.webhookdispatcher.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.webhookdispatcher.dto.DeliveryAttemptResponse;
import com.webhookdispatcher.dto.EventAcceptedResponse;
import com.webhookdispatcher.dto.EventFanOutResponse;
import com.webhookdispatcher.dto.EventStatusResponse;
import com.webhookdispatcher.dto.IngestEventRequest;
import com.webhookdispatcher.dto.PublishEventRequest;
import com.webhookdispatcher.entity.EventRecord;
import com.webhookdispatcher.entity.WebhookSubscription;
import com.webhookdispatcher.exception.ConflictException;
import com.webhookdispatcher.exception.DuplicateEventException;
import com.webhookdispatcher.exception.RateLimitExceededException;
import com.webhookdispatcher.exception.ResourceNotFoundException;
import com.webhookdispatcher.ratelimit.RateLimitResult;
import com.webhookdispatcher.ratelimit.RateLimiterService;
import com.webhookdispatcher.repository.DeliveryAttemptRepository;
import com.webhookdispatcher.repository.EventRecordRepository;
import com.webhookdispatcher.repository.WebhookSubscriptionRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Coordinates rate limiting, idempotency deduplication, HMAC-SHA256 signing,
 * fan-out publishing, and durable persistence for incoming webhook events.
 */
@Service
public class EventIngestionService {

    public static final String WILDCARD_EVENT_FILTER = "*";
    // Reserve 37 chars for ":<36-char-uuid>" derived idempotency keys during fan-out.
    public static final int MAX_FANOUT_IDEMPOTENCY_KEY_LENGTH =
            IdempotencyService.MAX_IDEMPOTENCY_KEY_LENGTH - 37;

    public record IngestionOutcome(EventAcceptedResponse response, RateLimitResult rateLimitResult) {
    }

    public record FanOutOutcome(EventFanOutResponse response, RateLimitResult rateLimitResult) {
    }

    private final RateLimiterService rateLimiterService;
    private final IdempotencyService idempotencyService;
    private final SignatureService signatureService;
    private final WebhookSubscriptionRepository subscriptionRepository;
    private final EventRecordRepository eventRecordRepository;
    private final DeliveryAttemptRepository deliveryAttemptRepository;
    private final ObjectMapper objectMapper;
    private final WebhookMetrics metrics;

    public EventIngestionService(
            RateLimiterService rateLimiterService,
            IdempotencyService idempotencyService,
            SignatureService signatureService,
            WebhookSubscriptionRepository subscriptionRepository,
            EventRecordRepository eventRecordRepository,
            DeliveryAttemptRepository deliveryAttemptRepository,
            ObjectMapper objectMapper,
            WebhookMetrics metrics
    ) {
        this.rateLimiterService = rateLimiterService;
        this.idempotencyService = idempotencyService;
        this.signatureService = signatureService;
        this.subscriptionRepository = subscriptionRepository;
        this.eventRecordRepository = eventRecordRepository;
        this.deliveryAttemptRepository = deliveryAttemptRepository;
        this.objectMapper = objectMapper;
        this.metrics = metrics;
    }

    @Transactional
    public IngestionOutcome ingest(String rawClientId, String rawIdempotencyKey, IngestEventRequest request) {
        String clientId = idempotencyService.normalizeClientId(rawClientId);
        String idempotencyKey = idempotencyService.normalizeKey(rawIdempotencyKey);

        RateLimitResult rateLimit = enforceRateLimit(clientId);

        Optional<EventRecord> existing = idempotencyService.findExisting(clientId, idempotencyKey);
        if (existing.isPresent()) {
            metrics.recordDuplicate();
            throw new DuplicateEventException(clientId, idempotencyKey, existing.get().getId());
        }

        WebhookSubscription subscription = subscriptionRepository.findById(request.subscriptionId())
                .filter(sub -> sub.getClientId().equals(clientId))
                .orElseThrow(() -> new ResourceNotFoundException("WebhookSubscription", request.subscriptionId()));

        if (!subscription.isActive()) {
            throw new ConflictException(
                    "WebhookSubscription '" + subscription.getId() + "' is inactive and cannot accept events"
            );
        }

        String serializedPayload = serializePayload(request.payload());
        EventRecord saved = persistSignedEvent(
                subscription,
                clientId,
                idempotencyKey,
                request.eventType().trim(),
                serializedPayload
        );
        metrics.recordEventIngested();
        return new IngestionOutcome(EventAcceptedResponse.from(saved), rateLimit);
    }

    @Transactional
    public FanOutOutcome publish(String rawClientId, String rawIdempotencyKey, PublishEventRequest request) {
        String clientId = idempotencyService.normalizeClientId(rawClientId);
        String baseIdempotencyKey = idempotencyService.normalizeKey(rawIdempotencyKey);
        if (baseIdempotencyKey.length() > MAX_FANOUT_IDEMPOTENCY_KEY_LENGTH) {
            throw new IllegalArgumentException(
                    "Idempotency-Key for fan-out publishing must not exceed "
                            + MAX_FANOUT_IDEMPOTENCY_KEY_LENGTH + " characters"
            );
        }

        RateLimitResult rateLimit = enforceRateLimit(clientId);
        String eventType = request.eventType().trim();
        String serializedPayload = serializePayload(request.payload());

        List<WebhookSubscription> matches = subscriptionRepository
                .findByClientIdAndActiveTrueAndEventTypeFilterIn(
                        clientId,
                        List.of(eventType, WILDCARD_EVENT_FILTER)
                );

        List<EventAcceptedResponse> accepted = new ArrayList<>();
        UUID firstExistingId = null;

        for (WebhookSubscription subscription : matches) {
            String derivedKey = baseIdempotencyKey + ":" + subscription.getId();
            Optional<EventRecord> existing = idempotencyService.findExisting(clientId, derivedKey);
            if (existing.isPresent()) {
                if (firstExistingId == null) {
                    firstExistingId = existing.get().getId();
                }
                continue;
            }
            EventRecord saved = persistSignedEvent(subscription, clientId, derivedKey, eventType, serializedPayload);
            metrics.recordEventIngested();
            accepted.add(EventAcceptedResponse.from(saved));
        }

        if (!matches.isEmpty() && accepted.isEmpty()) {
            metrics.recordDuplicate();
            throw new DuplicateEventException(clientId, baseIdempotencyKey, firstExistingId);
        }

        metrics.recordFanOutPublish();
        EventFanOutResponse response = new EventFanOutResponse(
                clientId,
                eventType,
                baseIdempotencyKey,
                matches.size(),
                accepted
        );
        return new FanOutOutcome(response, rateLimit);
    }

    @Transactional(readOnly = true)
    public EventStatusResponse getEventStatus(UUID eventId) {
        EventRecord event = eventRecordRepository.findById(eventId)
                .orElseThrow(() -> new ResourceNotFoundException("EventRecord", eventId));
        List<DeliveryAttemptResponse> attempts = deliveryAttemptRepository
                .findByEventIdOrderByAttemptNumberAsc(eventId)
                .stream()
                .map(DeliveryAttemptResponse::from)
                .toList();
        return EventStatusResponse.from(event, attempts);
    }

    private RateLimitResult enforceRateLimit(String clientId) {
        RateLimitResult rateLimit = rateLimiterService.tryConsume(clientId);
        if (!rateLimit.allowed()) {
            metrics.recordRateLimited();
            throw new RateLimitExceededException(clientId, rateLimit);
        }
        return rateLimit;
    }

    private EventRecord persistSignedEvent(
            WebhookSubscription subscription,
            String clientId,
            String idempotencyKey,
            String eventType,
            String serializedPayload
    ) {
        String signature = signatureService.sign(serializedPayload, subscription.getSecretKey());
        EventRecord event = new EventRecord(
                subscription,
                clientId,
                idempotencyKey,
                eventType,
                serializedPayload,
                signature,
                subscription.getMaxRetries()
        );
        try {
            return eventRecordRepository.saveAndFlush(event);
        } catch (DataIntegrityViolationException ex) {
            metrics.recordDuplicate();
            UUID existingId = idempotencyService.findExisting(clientId, idempotencyKey)
                    .map(EventRecord::getId)
                    .orElse(null);
            throw new DuplicateEventException(clientId, idempotencyKey, existingId);
        }
    }

    private String serializePayload(JsonNode payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException("Failed to serialize event payload as JSON", ex);
        }
    }
}
