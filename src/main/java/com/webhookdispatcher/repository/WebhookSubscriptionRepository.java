package com.webhookdispatcher.repository;

import com.webhookdispatcher.entity.WebhookSubscription;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WebhookSubscriptionRepository extends JpaRepository<WebhookSubscription, UUID> {

    List<WebhookSubscription> findByClientId(String clientId);

    List<WebhookSubscription> findByClientIdAndActiveTrue(String clientId);

    List<WebhookSubscription> findByActiveTrueAndEventTypeFilterIn(Collection<String> eventTypeFilters);

    List<WebhookSubscription> findByClientIdAndActiveTrueAndEventTypeFilterIn(
            String clientId,
            Collection<String> eventTypeFilters
    );

    boolean existsByClientIdAndTargetUrlAndEventTypeFilter(
            String clientId,
            String targetUrl,
            String eventTypeFilter
    );
}
