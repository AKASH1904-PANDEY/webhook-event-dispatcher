package com.webhookdispatcher.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.webhookdispatcher.dto.DeliveryAttemptResponse;
import com.webhookdispatcher.dto.EventAcceptedResponse;
import com.webhookdispatcher.dto.EventStatusResponse;
import com.webhookdispatcher.dto.IngestEventRequest;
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
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Coordinates rate limiting, idempotency deduplication, HMAC-SHA256 signing,
 * and durable persistence for incoming webhook events.
 */
@Service
public class EventIngestionService {

    public record IngestionOutcome(EventAcceptedResponse response, RateLimitResult rateLimitResult) {
    }

    private final RateLimiterService rateLimiterService;
    private final IdempotencyService idempotencyService;
    private final SignatureService signatureService;
    private final WebhookSubscriptionRepository subscriptionRepository;
    private final EventRecordRepository eventRecordRepository;
    private final DeliveryAttemptRepository deliveryAttemptRepository;
    private final ObjectMapper objectMapper;

    public EventIngestionService(
            RateLimiterService rateLimiterService,
            IdempotencyService idempotencyService,
            SignatureService signatureService,
            WebhookSubscriptionRepository subscriptionRepository,
            EventRecordRepository eventRecordRepository,
            DeliveryAttemptRepository deliveryAttemptRepository,
            ObjectMapper objectMapper
    ) {
        this.rateLimiterService = rateLimiterService;
        this.idempotencyService = idempotencyService;
        this.signatureService = signatureService;
        this.subscriptionRepository = subscriptionRepository;
        this.eventRecordRepository = eventRecordRepository;
        this.deliveryAttemptRepository = deliveryAttemptRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public IngestionOutcome ingest(String rawClientId, String rawIdempotencyKey, IngestEventRequest request) {
        String clientId = idempotencyService.normalizeClientId(rawClientId);
        String idempotencyKey = idempotencyService.normalizeKey(rawIdempotencyKey);

        RateLimitResult rateLimit = rateLimiterService.tryConsume(clientId);
        if (!rateLimit.allowed()) {
            throw new RateLimitExceededException(clientId, rateLimit);
        }

        Optional<EventRecord> existing = idempotencyService.findExisting(clientId, idempotencyKey);
        if (existing.isPresent()) {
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

        String serializedPayload = serializePayload(request);
        String signature = signatureService.sign(serializedPayload, subscription.getSecretKey());

        EventRecord event = new EventRecord(
                subscription,
                clientId,
                idempotencyKey,
                request.eventType().trim(),
                serializedPayload,
                signature,
                subscription.getMaxRetries()
        );

        try {
            EventRecord saved = eventRecordRepository.saveAndFlush(event);
            return new IngestionOutcome(EventAcceptedResponse.from(saved), rateLimit);
        } catch (DataIntegrityViolationException ex) {
            UUID existingId = idempotencyService.findExisting(clientId, idempotencyKey)
                    .map(EventRecord::getId)
                    .orElse(null);
            throw new DuplicateEventException(clientId, idempotencyKey, existingId);
        }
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

    private String serializePayload(IngestEventRequest request) {
        try {
            return objectMapper.writeValueAsString(request.payload());
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException("Failed to serialize event payload as JSON", ex);
        }
    }
}
