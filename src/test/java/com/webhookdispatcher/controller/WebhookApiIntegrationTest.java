package com.webhookdispatcher.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.webhookdispatcher.entity.DeadLetterEvent;
import com.webhookdispatcher.entity.DlqStatus;
import com.webhookdispatcher.entity.EventRecord;
import com.webhookdispatcher.entity.EventStatus;
import com.webhookdispatcher.entity.WebhookSubscription;
import com.webhookdispatcher.exception.GlobalExceptionHandler;
import com.webhookdispatcher.ratelimit.RateLimiterService;
import com.webhookdispatcher.repository.DeadLetterEventRepository;
import com.webhookdispatcher.repository.DeliveryAttemptRepository;
import com.webhookdispatcher.repository.EventRecordRepository;
import com.webhookdispatcher.repository.WebhookSubscriptionRepository;
import com.webhookdispatcher.service.IdempotencyService;
import com.webhookdispatcher.service.SignatureService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "app.ratelimit.capacity=2",
        "app.ratelimit.refill-tokens=2",
        "app.ratelimit.refill-period=1m"
})
class WebhookApiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RateLimiterService rateLimiterService;

    @Autowired
    private SignatureService signatureService;

    @Autowired
    private WebhookSubscriptionRepository subscriptionRepository;

    @Autowired
    private EventRecordRepository eventRecordRepository;

    @Autowired
    private DeliveryAttemptRepository deliveryAttemptRepository;

    @Autowired
    private DeadLetterEventRepository deadLetterEventRepository;

    @BeforeEach
    void setUp() {
        rateLimiterService.clear();
        deadLetterEventRepository.deleteAll();
        deliveryAttemptRepository.deleteAll();
        eventRecordRepository.deleteAll();
        subscriptionRepository.deleteAll();
    }

    @Test
    void supportsSubscriptionLifecycleAndOmitsSecretFromResponses() throws Exception {
        String createBody = """
                {
                  "clientId": "client-alpha",
                  "name": "Orders Webhook",
                  "targetUrl": "https://example.com/webhooks/orders",
                  "secretKey": "super-secret-value-123",
                  "eventTypeFilter": "order.created",
                  "maxRetries": 4
                }
                """;

        MvcResult created = mockMvc.perform(post("/api/v1/subscriptions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.LOCATION, containsString("/api/v1/subscriptions/")))
                .andExpect(jsonPath("$.id", notNullValue()))
                .andExpect(jsonPath("$.clientId").value("client-alpha"))
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.maxRetries").value(4))
                .andExpect(jsonPath("$.secretKey").doesNotExist())
                .andReturn();

        String subscriptionId = objectMapper.readTree(created.getResponse().getContentAsString())
                .get("id").asText();

        // Duplicate returns 409 Conflict.
        mockMvc.perform(post("/api/v1/subscriptions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.path").value("/api/v1/subscriptions"));

        // List by clientId.
        mockMvc.perform(get("/api/v1/subscriptions").param("clientId", "client-alpha"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)));

        // Pause subscription.
        mockMvc.perform(patch("/api/v1/subscriptions/{id}/status", subscriptionId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"active\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false));

        // Filter activeOnly excludes paused subscription.
        mockMvc.perform(get("/api/v1/subscriptions")
                        .param("clientId", "client-alpha")
                        .param("activeOnly", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        // Delete returns 204 No Content, subsequent GET returns 404.
        mockMvc.perform(delete("/api/v1/subscriptions/{id}", subscriptionId))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/v1/subscriptions/{id}", subscriptionId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void returnsStructuredValidationErrorForInvalidSubscriptionPayload() throws Exception {
        String invalidBody = """
                {
                  "clientId": "",
                  "name": "Bad Hook",
                  "targetUrl": "ftp://invalid.example/hook",
                  "secretKey": "short",
                  "eventTypeFilter": "order.created"
                }
                """;

        mockMvc.perform(post("/api/v1/subscriptions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("Request validation failed"))
                .andExpect(jsonPath("$.fieldErrors.clientId").exists())
                .andExpect(jsonPath("$.fieldErrors.targetUrl").exists())
                .andExpect(jsonPath("$.fieldErrors.secretKey").exists());
    }

    @Test
    void acceptsValidEventWith202SignatureAndRateLimitHeaders() throws Exception {
        WebhookSubscription sub = createSubscription("client-alpha", "whsec_integration_secret", true);
        String eventBody = """
                {
                  "subscriptionId": "%s",
                  "eventType": "order.created",
                  "payload": {"orderId": 1001, "total": 49.99}
                }
                """.formatted(sub.getId());

        MvcResult result = mockMvc.perform(post("/api/v1/events")
                        .header(EventIngestionController.CLIENT_ID_HEADER, "client-alpha")
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "evt-unique-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(eventBody))
                .andExpect(status().isAccepted())
                .andExpect(header().string(GlobalExceptionHandler.RATE_LIMIT_LIMIT_HEADER, "2"))
                .andExpect(header().string(GlobalExceptionHandler.RATE_LIMIT_REMAINING_HEADER, "1"))
                .andExpect(header().exists(SignatureService.SIGNATURE_HEADER))
                .andExpect(jsonPath("$.eventId", notNullValue()))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.idempotencyKey").value("evt-unique-001"))
                .andReturn();

        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        String eventId = json.get("eventId").asText();
        String returnedSignature = result.getResponse().getHeader(SignatureService.SIGNATURE_HEADER);

        EventRecord persisted = eventRecordRepository.findById(UUID.fromString(eventId)).orElseThrow();
        assertThat(signatureService.verify(persisted.getPayload(), sub.getSecretKey(), returnedSignature))
                .isTrue();

        // Status endpoint exposes the queued event and empty attempt history.
        mockMvc.perform(get("/api/v1/events/{id}", eventId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eventId").value(eventId))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.deliveryAttempts", hasSize(0)));
    }

    @Test
    void returns409OnDuplicateIdempotencyKeyForSameClientAndAllowsOtherClient() throws Exception {
        WebhookSubscription subA = createSubscription("client-a", "secret-alpha-1234", true);
        WebhookSubscription subB = createSubscription("client-b", "secret-beta-1234", true);

        String bodyA = """
                {"subscriptionId": "%s", "eventType": "order.created", "payload": {"id": 1}}
                """.formatted(subA.getId());
        String bodyB = """
                {"subscriptionId": "%s", "eventType": "order.created", "payload": {"id": 2}}
                """.formatted(subB.getId());

        // First request accepted.
        MvcResult first = mockMvc.perform(post("/api/v1/events")
                        .header(EventIngestionController.CLIENT_ID_HEADER, "client-a")
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "shared-idem-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bodyA))
                .andExpect(status().isAccepted())
                .andReturn();

        String firstEventId = objectMapper.readTree(first.getResponse().getContentAsString())
                .get("eventId").asText();

        // Duplicate for same client rejected with 409 Conflict citing existing eventId.
        mockMvc.perform(post("/api/v1/events")
                        .header(EventIngestionController.CLIENT_ID_HEADER, "client-a")
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "shared-idem-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bodyA))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.message", containsString(firstEventId)));

        // Same idempotency key for a different client succeeds.
        mockMvc.perform(post("/api/v1/events")
                        .header(EventIngestionController.CLIENT_ID_HEADER, "client-b")
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "shared-idem-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bodyB))
                .andExpect(status().isAccepted());
    }

    @Test
    void returns429WithRetryAfterHeaderWhenClientExceedsRateLimit() throws Exception {
        WebhookSubscription sub = createSubscription("client-burst", "secret-burst-1234", true);
        String bodyTemplate = """
                {"subscriptionId": "%s", "eventType": "order.created", "payload": {"seq": %d}}
                """;

        // Capacity is 2 via @TestPropertySource.
        mockMvc.perform(post("/api/v1/events")
                        .header(EventIngestionController.CLIENT_ID_HEADER, "client-burst")
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "burst-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bodyTemplate.formatted(sub.getId(), 1)))
                .andExpect(status().isAccepted())
                .andExpect(header().string(GlobalExceptionHandler.RATE_LIMIT_REMAINING_HEADER, "1"));

        mockMvc.perform(post("/api/v1/events")
                        .header(EventIngestionController.CLIENT_ID_HEADER, "client-burst")
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "burst-2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bodyTemplate.formatted(sub.getId(), 2)))
                .andExpect(status().isAccepted())
                .andExpect(header().string(GlobalExceptionHandler.RATE_LIMIT_REMAINING_HEADER, "0"));

        MvcResult limited = mockMvc.perform(post("/api/v1/events")
                        .header(EventIngestionController.CLIENT_ID_HEADER, "client-burst")
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "burst-3")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bodyTemplate.formatted(sub.getId(), 3)))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                .andExpect(header().string(GlobalExceptionHandler.RATE_LIMIT_LIMIT_HEADER, "2"))
                .andExpect(header().string(GlobalExceptionHandler.RATE_LIMIT_REMAINING_HEADER, "0"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.message", containsString("Rate limit exceeded")))
                .andReturn();

        long retryAfter = Long.parseLong(limited.getResponse().getHeader(HttpHeaders.RETRY_AFTER));
        assertThat(retryAfter).isGreaterThanOrEqualTo(1L);
    }

    @Test
    void rejectsMissingHeadersInactiveSubscriptionAndCrossTenantSubscription() throws Exception {
        WebhookSubscription inactive = createSubscription("client-x", "secret-x-1234", false);
        WebhookSubscription otherTenant = createSubscription("client-y", "secret-y-1234", true);

        // Missing Idempotency-Key -> 400.
        mockMvc.perform(post("/api/v1/events")
                        .header(EventIngestionController.CLIENT_ID_HEADER, "client-x")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subscriptionId\":\"" + inactive.getId()
                                + "\",\"eventType\":\"a.b\",\"payload\":{}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("Idempotency-Key")));

        // Inactive subscription -> 409.
        mockMvc.perform(post("/api/v1/events")
                        .header(EventIngestionController.CLIENT_ID_HEADER, "client-x")
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "k-inactive")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subscriptionId\":\"" + inactive.getId()
                                + "\",\"eventType\":\"a.b\",\"payload\":{}}"))
                .andExpect(status().isConflict());

        // Subscription owned by another client -> 404.
        mockMvc.perform(post("/api/v1/events")
                        .header(EventIngestionController.CLIENT_ID_HEADER, "client-x")
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "k-cross-tenant")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subscriptionId\":\"" + otherTenant.getId()
                                + "\",\"eventType\":\"a.b\",\"payload\":{}}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void supportsDlqListingInspectionDiscardAndErrorResponses() throws Exception {
        WebhookSubscription sub = createSubscription("client-dlq", "secret-dlq-1234", true);
        EventRecord event = new EventRecord(
                sub, "client-dlq", "k-dlq-1", "payment.failed", "{\"id\":7}", "sha256=abc", 3
        );
        event.setStatus(EventStatus.DEAD_LETTERED);
        event.setAttemptCount(3);
        event = eventRecordRepository.saveAndFlush(event);

        DeadLetterEvent dlq = deadLetterEventRepository.saveAndFlush(new DeadLetterEvent(
                event, sub.getId(), "client-dlq", "payment.failed", "{\"id\":7}", "HTTP 500", 3
        ));

        mockMvc.perform(get("/api/v1/dlq").param("status", "UNRESOLVED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].id").value(dlq.getId().toString()))
                .andExpect(jsonPath("$.content[0].status").value("UNRESOLVED"));

        mockMvc.perform(get("/api/v1/dlq/{id}", dlq.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.failureReason").value("HTTP 500"));

        mockMvc.perform(post("/api/v1/dlq/{id}/discard", dlq.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(DlqStatus.DISCARDED.name()));

        // Discarding again returns 409 Conflict.
        mockMvc.perform(post("/api/v1/dlq/{id}/discard", dlq.getId()))
                .andExpect(status().isConflict());

        // Unknown UUID returns 404, malformed UUID returns 400.
        mockMvc.perform(get("/api/v1/dlq/{id}", UUID.randomUUID()))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/dlq/not-a-uuid"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void fansOutPublishedEventToMatchingActiveSubscriptionsOfCallerOnly() throws Exception {
        WebhookSubscription exact = createSubscription("client-fanout", "secret-exact-1234", true);
        WebhookSubscription wildcard = new WebhookSubscription(
                "client-fanout", "Wildcard", "https://example.com/webhooks/wildcard", "secret-wild-1234", "*"
        );
        wildcard = subscriptionRepository.saveAndFlush(wildcard);
        WebhookSubscription inactive = createSubscription("client-fanout", "secret-off-1234", false);
        WebhookSubscription otherEvent = new WebhookSubscription(
                "client-fanout", "Other", "https://example.com/webhooks/other", "secret-other-1234", "payment.failed"
        );
        subscriptionRepository.saveAndFlush(otherEvent);
        createSubscription("other-tenant", "secret-tenant-1234", true);

        String publishBody = """
                {
                  "eventType": "order.created",
                  "payload": {"orderId": 777}
                }
                """;

        MvcResult result = mockMvc.perform(post("/api/v1/events/publish")
                        .header(EventIngestionController.CLIENT_ID_HEADER, "client-fanout")
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "pub-order-777")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(publishBody))
                .andExpect(status().isAccepted())
                .andExpect(header().string(GlobalExceptionHandler.RATE_LIMIT_LIMIT_HEADER, "2"))
                .andExpect(header().string(GlobalExceptionHandler.RATE_LIMIT_REMAINING_HEADER, "1"))
                .andExpect(jsonPath("$.matchedSubscriptions").value(2))
                .andExpect(jsonPath("$.acceptedEvents", hasSize(2)))
                .andReturn();

        JsonNode accepted = objectMapper.readTree(result.getResponse().getContentAsString())
                .get("acceptedEvents");
        assertThat(List.of(accepted.get(0).get("subscriptionId").asText(),
                accepted.get(1).get("subscriptionId").asText()))
                .containsExactlyInAnyOrder(exact.getId().toString(), wildcard.getId().toString())
                .doesNotContain(inactive.getId().toString());

        // Each fanned-out event is signed with its own subscription secret.
        for (JsonNode item : accepted) {
            EventRecord saved = eventRecordRepository.findById(UUID.fromString(item.get("eventId").asText()))
                    .orElseThrow();
            WebhookSubscription ownerSub = subscriptionRepository
                    .findById(UUID.fromString(item.get("subscriptionId").asText()))
                    .orElseThrow();
            assertThat(signatureService.verify(saved.getPayload(), ownerSub.getSecretKey(),
                    saved.getSignature())).isTrue();
        }

        // Publishing the same Idempotency-Key again returns 409 Conflict.
        mockMvc.perform(post("/api/v1/events/publish")
                        .header(EventIngestionController.CLIENT_ID_HEADER, "client-fanout")
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "pub-order-777")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(publishBody))
                .andExpect(status().isConflict());
    }

    private WebhookSubscription createSubscription(String clientId, String secret, boolean active) {
        WebhookSubscription sub = new WebhookSubscription(
                clientId,
                "Test Hook",
                "https://example.com/webhooks/" + UUID.randomUUID(),
                secret,
                "order.created"
        );
        sub.setActive(active);
        return subscriptionRepository.saveAndFlush(sub);
    }
}
