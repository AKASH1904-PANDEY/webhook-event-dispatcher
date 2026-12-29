package com.webhookdispatcher.service;

import com.webhookdispatcher.entity.EventRecord;
import com.webhookdispatcher.repository.EventRecordRepository;
import java.util.Objects;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Provides per-client idempotency key validation and deduplication lookups
 * backed by the durable {@code event_records} unique constraint.
 */
@Service
public class IdempotencyService {

    public static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    public static final int MAX_CLIENT_ID_LENGTH = 100;
    public static final int MAX_IDEMPOTENCY_KEY_LENGTH = 255;

    private final EventRecordRepository eventRecordRepository;

    public IdempotencyService(EventRecordRepository eventRecordRepository) {
        this.eventRecordRepository = Objects.requireNonNull(
                eventRecordRepository, "eventRecordRepository must not be null"
        );
    }

    /**
     * Checks whether an event with the given idempotency key has already been persisted for {@code clientId}.
     */
    @Transactional(readOnly = true)
    public boolean isDuplicate(String clientId, String idempotencyKey) {
        String normalizedClient = normalizeClientId(clientId);
        String normalizedKey = normalizeKey(idempotencyKey);
        return eventRecordRepository.existsByClientIdAndIdempotencyKey(normalizedClient, normalizedKey);
    }

    /**
     * Retrieves the previously stored event for {@code (clientId, idempotencyKey)}, if present.
     */
    @Transactional(readOnly = true)
    public Optional<EventRecord> findExisting(String clientId, String idempotencyKey) {
        String normalizedClient = normalizeClientId(clientId);
        String normalizedKey = normalizeKey(idempotencyKey);
        return eventRecordRepository.findByClientIdAndIdempotencyKey(normalizedClient, normalizedKey);
    }

    /**
     * Trims and validates a client identifier against schema constraints.
     */
    public String normalizeClientId(String clientId) {
        return validateLength(clientId, "clientId", MAX_CLIENT_ID_LENGTH);
    }

    /**
     * Trims and validates an idempotency key against schema constraints.
     */
    public String normalizeKey(String idempotencyKey) {
        return validateLength(idempotencyKey, "idempotencyKey", MAX_IDEMPOTENCY_KEY_LENGTH);
    }

    private static String validateLength(String value, String fieldName, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be null or blank");
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new IllegalArgumentException(
                    fieldName + " must not exceed " + maxLength + " characters"
            );
        }
        return trimmed;
    }
}
