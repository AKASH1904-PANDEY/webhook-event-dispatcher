package com.webhookdispatcher.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Event moved to the Dead-Letter Queue (DLQ) after exhausting all delivery retries.
 */
@Entity
@Table(
        name = "dead_letter_events",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_dlq_event_id", columnNames = {"event_id"})
        },
        indexes = {
                @Index(name = "idx_dlq_status_failed_at", columnList = "status, failed_at"),
                @Index(name = "idx_dlq_client_id", columnList = "client_id")
        }
)
public class DeadLetterEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
            name = "event_id",
            nullable = false,
            foreignKey = @ForeignKey(name = "fk_dlq_event")
    )
    private EventRecord event;

    @Column(name = "subscription_id", nullable = false)
    private UUID subscriptionId;

    @Column(name = "client_id", nullable = false, length = 100)
    private String clientId;

    @Column(name = "event_type", nullable = false, length = 120)
    private String eventType;

    @Column(name = "payload", nullable = false, columnDefinition = "TEXT")
    private String payload;

    @Column(name = "failure_reason", nullable = false, length = 1024)
    private String failureReason;

    @Column(name = "total_attempts", nullable = false)
    private int totalAttempts;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private DlqStatus status = DlqStatus.UNRESOLVED;

    @Column(name = "failed_at", nullable = false, updatable = false)
    private Instant failedAt;

    @Column(name = "replayed_at")
    private Instant replayedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected DeadLetterEvent() {
        // Required by JPA
    }

    public DeadLetterEvent(
            EventRecord event,
            UUID subscriptionId,
            String clientId,
            String eventType,
            String payload,
            String failureReason,
            int totalAttempts
    ) {
        this.event = event;
        this.subscriptionId = subscriptionId;
        this.clientId = clientId;
        this.eventType = eventType;
        this.payload = payload;
        this.failureReason = failureReason;
        this.totalAttempts = totalAttempts;
        this.status = DlqStatus.UNRESOLVED;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (this.failedAt == null) {
            this.failedAt = now;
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

    public EventRecord getEvent() {
        return event;
    }

    public void setEvent(EventRecord event) {
        this.event = event;
    }

    public UUID getSubscriptionId() {
        return subscriptionId;
    }

    public void setSubscriptionId(UUID subscriptionId) {
        this.subscriptionId = subscriptionId;
    }

    public String getClientId() {
        return clientId;
    }

    public void setClientId(String clientId) {
        this.clientId = clientId;
    }

    public String getEventType() {
        return eventType;
    }

    public void setEventType(String eventType) {
        this.eventType = eventType;
    }

    public String getPayload() {
        return payload;
    }

    public void setPayload(String payload) {
        this.payload = payload;
    }

    public String getFailureReason() {
        return failureReason;
    }

    public void setFailureReason(String failureReason) {
        this.failureReason = failureReason;
    }

    public int getTotalAttempts() {
        return totalAttempts;
    }

    public void setTotalAttempts(int totalAttempts) {
        this.totalAttempts = totalAttempts;
    }

    public DlqStatus getStatus() {
        return status;
    }

    public void setStatus(DlqStatus status) {
        this.status = status;
    }

    public Instant getFailedAt() {
        return failedAt;
    }

    public Instant getReplayedAt() {
        return replayedAt;
    }

    public void setReplayedAt(Instant replayedAt) {
        this.replayedAt = replayedAt;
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
        DeadLetterEvent that = (DeadLetterEvent) o;
        return id != null && Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }

    @Override
    public String toString() {
        return "DeadLetterEvent{" +
                "id=" + id +
                ", subscriptionId=" + subscriptionId +
                ", clientId='" + clientId + '\'' +
                ", eventType='" + eventType + '\'' +
                ", totalAttempts=" + totalAttempts +
                ", status=" + status +
                ", failedAt=" + failedAt +
                '}';
    }
}
