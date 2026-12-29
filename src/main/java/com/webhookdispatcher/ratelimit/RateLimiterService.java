package com.webhookdispatcher.ratelimit;

import com.webhookdispatcher.config.RateLimitProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Pure Java, thread-safe per-client Token Bucket rate limiter.
 * <p>
 * Each client key owns an independent bucket synchronized on itself so unrelated clients
 * never contend on a global lock.
 */
@Service
public class RateLimiterService {

    private static final double NANOS_PER_SECOND = 1_000_000_000.0;

    private final int capacity;
    private final int refillTokens;
    private final Duration refillPeriod;
    private final double tokensPerNano;
    private final Clock clock;
    private final ConcurrentHashMap<String, TokenBucket> buckets = new ConcurrentHashMap<>();

    @Autowired
    public RateLimiterService(RateLimitProperties properties, Clock clock) {
        this(
                Objects.requireNonNull(properties, "properties must not be null").getCapacity(),
                properties.getRefillTokens(),
                properties.getRefillPeriod(),
                clock
        );
    }

    public RateLimiterService(int capacity, int refillTokens, Duration refillPeriod, Clock clock) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be at least 1");
        }
        if (refillTokens < 1) {
            throw new IllegalArgumentException("refillTokens must be at least 1");
        }
        if (refillPeriod == null || refillPeriod.isZero() || refillPeriod.isNegative()) {
            throw new IllegalArgumentException("refillPeriod must be positive");
        }
        this.capacity = capacity;
        this.refillTokens = refillTokens;
        this.refillPeriod = refillPeriod;
        this.tokensPerNano = (double) refillTokens / refillPeriod.toNanos();
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    /**
     * Attempts to consume a single token from the bucket belonging to {@code clientKey}.
     */
    public RateLimitResult tryConsume(String clientKey) {
        String normalizedKey = normalizeClientKey(clientKey);
        Instant now = clock.instant();
        TokenBucket bucket = buckets.computeIfAbsent(
                normalizedKey,
                key -> new TokenBucket(capacity, now)
        );
        return bucket.tryConsume(now, capacity, tokensPerNano);
    }

    /**
     * Resets the rate-limit state for the specified client so its next call starts with a full bucket.
     */
    public void reset(String clientKey) {
        buckets.remove(normalizeClientKey(clientKey));
    }

    /**
     * Clears all tracked client buckets.
     */
    public void clear() {
        buckets.clear();
    }

    /**
     * Returns the number of client buckets currently tracked in memory.
     */
    public int trackedClientCount() {
        return buckets.size();
    }

    public int getCapacity() {
        return capacity;
    }

    public int getRefillTokens() {
        return refillTokens;
    }

    public Duration getRefillPeriod() {
        return refillPeriod;
    }

    private static String normalizeClientKey(String clientKey) {
        if (clientKey == null || clientKey.isBlank()) {
            throw new IllegalArgumentException("clientKey must not be null or blank");
        }
        return clientKey.trim();
    }

    private static final class TokenBucket {
        private double tokens;
        private Instant lastRefillAt;

        private TokenBucket(int initialCapacity, Instant createdAt) {
            this.tokens = initialCapacity;
            this.lastRefillAt = createdAt;
        }

        private synchronized RateLimitResult tryConsume(Instant now, int capacity, double tokensPerNano) {
            refill(now, capacity, tokensPerNano);
            if (tokens >= 1.0) {
                tokens -= 1.0;
                int remaining = (int) Math.floor(tokens + 1e-9);
                return RateLimitResult.allowed(Math.min(remaining, capacity), capacity);
            }
            double tokensNeeded = 1.0 - tokens;
            double nanosToWait = tokensNeeded / tokensPerNano;
            long retryAfterSeconds = Math.max(1L, (long) Math.ceil(nanosToWait / NANOS_PER_SECOND));
            return RateLimitResult.rejected(capacity, retryAfterSeconds);
        }

        private void refill(Instant now, int capacity, double tokensPerNano) {
            if (!now.isAfter(lastRefillAt)) {
                return;
            }
            Duration elapsed = Duration.between(lastRefillAt, now);
            double elapsedNanos = elapsed.getSeconds() * NANOS_PER_SECOND + elapsed.getNano();
            if (elapsedNanos <= 0.0) {
                return;
            }
            tokens = Math.min(capacity, tokens + (elapsedNanos * tokensPerNano));
            lastRefillAt = now;
        }
    }
}
