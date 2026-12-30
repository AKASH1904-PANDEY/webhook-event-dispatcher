package com.webhookdispatcher.service;

import com.webhookdispatcher.dto.CreateSubscriptionRequest;
import com.webhookdispatcher.dto.SubscriptionResponse;
import com.webhookdispatcher.entity.WebhookSubscription;
import com.webhookdispatcher.exception.ConflictException;
import com.webhookdispatcher.exception.ResourceNotFoundException;
import com.webhookdispatcher.repository.WebhookSubscriptionRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages lifecycle operations for {@link WebhookSubscription} resources.
 */
@Service
public class SubscriptionService {

    private final WebhookSubscriptionRepository subscriptionRepository;

    public SubscriptionService(WebhookSubscriptionRepository subscriptionRepository) {
        this.subscriptionRepository = subscriptionRepository;
    }

    @Transactional
    public SubscriptionResponse create(CreateSubscriptionRequest request) {
        String clientId = request.clientId().trim();
        String targetUrl = request.targetUrl().trim();
        String eventTypeFilter = request.eventTypeFilter().trim();

        boolean duplicate = subscriptionRepository.existsByClientIdAndTargetUrlAndEventTypeFilter(
                clientId, targetUrl, eventTypeFilter
        );
        if (duplicate) {
            throw new ConflictException(
                    "Subscription already exists for client '" + clientId
                            + "', targetUrl '" + targetUrl
                            + "', and eventTypeFilter '" + eventTypeFilter + "'"
            );
        }

        WebhookSubscription subscription = new WebhookSubscription(
                clientId,
                request.name().trim(),
                targetUrl,
                request.secretKey(),
                eventTypeFilter
        );
        if (request.maxRetries() != null) {
            subscription.setMaxRetries(request.maxRetries());
        }

        return SubscriptionResponse.from(subscriptionRepository.save(subscription));
    }

    @Transactional(readOnly = true)
    public List<SubscriptionResponse> list(String clientId, boolean activeOnly) {
        List<WebhookSubscription> subscriptions;
        if (clientId != null && !clientId.isBlank()) {
            String normalized = clientId.trim();
            subscriptions = activeOnly
                    ? subscriptionRepository.findByClientIdAndActiveTrue(normalized)
                    : subscriptionRepository.findByClientId(normalized);
        } else {
            subscriptions = subscriptionRepository.findAll().stream()
                    .filter(sub -> !activeOnly || sub.isActive())
                    .toList();
        }
        return subscriptions.stream()
                .map(SubscriptionResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public SubscriptionResponse getById(UUID id) {
        WebhookSubscription subscription = subscriptionRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("WebhookSubscription", id));
        return SubscriptionResponse.from(subscription);
    }

    @Transactional
    public SubscriptionResponse updateStatus(UUID id, boolean active) {
        WebhookSubscription subscription = subscriptionRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("WebhookSubscription", id));
        subscription.setActive(active);
        return SubscriptionResponse.from(subscriptionRepository.save(subscription));
    }

    @Transactional
    public void delete(UUID id) {
        if (!subscriptionRepository.existsById(id)) {
            throw new ResourceNotFoundException("WebhookSubscription", id);
        }
        subscriptionRepository.deleteById(id);
        subscriptionRepository.flush();
    }
}
