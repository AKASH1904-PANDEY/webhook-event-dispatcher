package com.webhookdispatcher.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Registered webhook target endpoint owned by a client/tenant.
 */
@Entity
@Table(
        name = "webhook_subscriptions",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uk_webhook_sub_client_url_filter",
                        columnNames = {"client_id", "target_url", "event_type_filter"}
                )
        },
        indexes = {
                @Index(name = "idx_webhook_sub_client_active", columnList = "client_id, active"),
                @Index(name = "idx_webhook_sub_event_filter", columnList = "event_type_filter")
        }
)
public class WebhookSubscription {

    public static final int DEFAULT_MAX_RETRIES = 5;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "client_id", nullable = false, length = 100)
    private String clientId;

    @Column(name = "name", nullable = false, length = 120)
    private String name;

    @Column(name = "target_url", nullable = false, length = 1024)
    private String targetUrl;

    @Column(name = "secret_key", nullable = false, length = 256)
    private String secretKey;

    @Column(name = "event_type_filter", nullable = false, length = 255)
    private String eventTypeFilter;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Column(name = "max_retries", nullable = false)
    private int maxRetries = DEFAULT_MAX_RETRIES;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected WebhookSubscription() {
        // Required by JPA
    }

    public WebhookSubscription(
            String clientId,
            String name,
            String targetUrl,
            String secretKey,
            String eventTypeFilter
    ) {
        this.clientId = clientId;
        this.name = name;
        this.targetUrl = targetUrl;
        this.secretKey = secretKey;
        this.eventTypeFilter = eventTypeFilter;
        this.active = true;
        this.maxRetries = DEFAULT_MAX_RETRIES;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (this.createdAt == null) {
            this.createdAt = now;
        }
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public String getClientId() {
        return clientId;
    }

    public void setClientId(String clientId) {
        this.clientId = clientId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getTargetUrl() {
        return targetUrl;
    }

    public void setTargetUrl(String targetUrl) {
        this.targetUrl = targetUrl;
    }

    public String getSecretKey() {
        return secretKey;
    }

    public void setSecretKey(String secretKey) {
        this.secretKey = secretKey;
    }

    public String getEventTypeFilter() {
        return eventTypeFilter;
    }

    public void setEventTypeFilter(String eventTypeFilter) {
        this.eventTypeFilter = eventTypeFilter;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public int getMaxRetries() {
        return maxRetries;
    }

    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }
        WebhookSubscription that = (WebhookSubscription) o;
        return id != null && Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }

    @Override
    public String toString() {
        return "WebhookSubscription{" +
                "id=" + id +
                ", clientId='" + clientId + '\'' +
                ", name='" + name + '\'' +
                ", targetUrl='" + targetUrl + '\'' +
                ", secretKey='[REDACTED]'" +
                ", eventTypeFilter='" + eventTypeFilter + '\'' +
                ", active=" + active +
                ", maxRetries=" + maxRetries +
                '}';
    }
}
