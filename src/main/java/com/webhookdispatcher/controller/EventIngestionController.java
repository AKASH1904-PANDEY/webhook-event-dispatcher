package com.webhookdispatcher.controller;

import com.webhookdispatcher.dto.EventAcceptedResponse;
import com.webhookdispatcher.dto.EventFanOutResponse;
import com.webhookdispatcher.dto.EventStatusResponse;
import com.webhookdispatcher.dto.IngestEventRequest;
import com.webhookdispatcher.dto.PublishEventRequest;
import com.webhookdispatcher.exception.GlobalExceptionHandler;
import com.webhookdispatcher.service.EventIngestionService;
import com.webhookdispatcher.service.IdempotencyService;
import com.webhookdispatcher.service.SignatureService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST API for rate-limited, idempotent webhook event ingestion, fan-out publishing,
 * and delivery status inspection.
 */
@RestController
@RequestMapping("/api/v1/events")
public class EventIngestionController {

    public static final String CLIENT_ID_HEADER = "X-Client-Id";

    private final EventIngestionService eventIngestionService;

    public EventIngestionController(EventIngestionService eventIngestionService) {
        this.eventIngestionService = eventIngestionService;
    }

    @PostMapping
    public ResponseEntity<EventAcceptedResponse> ingest(
            @RequestHeader(CLIENT_ID_HEADER) String clientId,
            @RequestHeader(IdempotencyService.IDEMPOTENCY_KEY_HEADER) String idempotencyKey,
            @Valid @RequestBody IngestEventRequest request
    ) {
        EventIngestionService.IngestionOutcome outcome =
                eventIngestionService.ingest(clientId, idempotencyKey, request);

        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .header(
                        GlobalExceptionHandler.RATE_LIMIT_LIMIT_HEADER,
                        String.valueOf(outcome.rateLimitResult().limit())
                )
                .header(
                        GlobalExceptionHandler.RATE_LIMIT_REMAINING_HEADER,
                        String.valueOf(outcome.rateLimitResult().remainingTokens())
                )
                .header(SignatureService.SIGNATURE_HEADER, outcome.response().signature())
                .body(outcome.response());
    }

    @PostMapping("/publish")
    public ResponseEntity<EventFanOutResponse> publish(
            @RequestHeader(CLIENT_ID_HEADER) String clientId,
            @RequestHeader(IdempotencyService.IDEMPOTENCY_KEY_HEADER) String idempotencyKey,
            @Valid @RequestBody PublishEventRequest request
    ) {
        EventIngestionService.FanOutOutcome outcome =
                eventIngestionService.publish(clientId, idempotencyKey, request);

        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .header(
                        GlobalExceptionHandler.RATE_LIMIT_LIMIT_HEADER,
                        String.valueOf(outcome.rateLimitResult().limit())
                )
                .header(
                        GlobalExceptionHandler.RATE_LIMIT_REMAINING_HEADER,
                        String.valueOf(outcome.rateLimitResult().remainingTokens())
                )
                .body(outcome.response());
    }

    @GetMapping("/{id}")
    public ResponseEntity<EventStatusResponse> getStatus(@PathVariable UUID id) {
        return ResponseEntity.ok(eventIngestionService.getEventStatus(id));
    }
}
