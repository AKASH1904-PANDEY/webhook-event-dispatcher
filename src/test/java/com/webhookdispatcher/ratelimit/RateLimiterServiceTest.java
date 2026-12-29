package com.webhookdispatcher.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class RateLimiterServiceTest {

    @Test
    void allowsUpToCapacityThenRejectsWithRetryAfter() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        RateLimiterService limiter = new RateLimiterService(3, 3, Duration.ofSeconds(60), clock);

        RateLimitResult r1 = limiter.tryConsume("client-a");
        RateLimitResult r2 = limiter.tryConsume("client-a");
        RateLimitResult r3 = limiter.tryConsume("client-a");
        RateLimitResult r4 = limiter.tryConsume("client-a");

        assertThat(r1).isEqualTo(RateLimitResult.allowed(2, 3));
        assertThat(r2).isEqualTo(RateLimitResult.allowed(1, 3));
        assertThat(r3).isEqualTo(RateLimitResult.allowed(0, 3));
        assertThat(r4.allowed()).isFalse();
        assertThat(r4.remainingTokens()).isZero();
        assertThat(r4.limit()).isEqualTo(3);
        assertThat(r4.retryAfterSeconds()).isEqualTo(20L);
    }

    @Test
    void isolatesBucketsPerClientKey() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        RateLimiterService limiter = new RateLimiterService(1, 1, Duration.ofMinutes(1), clock);

        assertThat(limiter.tryConsume("client-a").allowed()).isTrue();
        assertThat(limiter.tryConsume("client-a").allowed()).isFalse();

        // Client B maintains its own independent bucket.
        assertThat(limiter.tryConsume("client-b").allowed()).isTrue();
        assertThat(limiter.trackedClientCount()).isEqualTo(2);
    }

    @Test
    void refillsTokensOverTimeAndCapsAtCapacity() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        RateLimiterService limiter = new RateLimiterService(4, 4, Duration.ofSeconds(40), clock);

        // Drain all 4 tokens (1 token refills every 10 seconds).
        for (int i = 0; i < 4; i++) {
            assertThat(limiter.tryConsume("client-a").allowed()).isTrue();
        }
        assertThat(limiter.tryConsume("client-a").allowed()).isFalse();

        // Advance 10s -> 1 token refilled.
        clock.advance(Duration.ofSeconds(10));
        assertThat(limiter.tryConsume("client-a").allowed()).isTrue();
        assertThat(limiter.tryConsume("client-a").allowed()).isFalse();

        // Advance 5 minutes -> capped at capacity (4).
        clock.advance(Duration.ofMinutes(5));
        assertThat(limiter.tryConsume("client-a")).isEqualTo(RateLimitResult.allowed(3, 4));
    }

    @Test
    void handlesPartialRefillAndComputesRemainingRetryAfter() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        RateLimiterService limiter = new RateLimiterService(1, 1, Duration.ofSeconds(10), clock);

        assertThat(limiter.tryConsume("client-a").allowed()).isTrue();

        clock.advance(Duration.ofSeconds(4));
        RateLimitResult rejected = limiter.tryConsume("client-a");
        assertThat(rejected.allowed()).isFalse();
        assertThat(rejected.retryAfterSeconds()).isEqualTo(6L);
    }

    @Test
    void resetRestoresFullBucketAndTrimsClientKeys() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        RateLimiterService limiter = new RateLimiterService(1, 1, Duration.ofMinutes(1), clock);

        assertThat(limiter.tryConsume("  client-a  ").allowed()).isTrue();
        assertThat(limiter.tryConsume("client-a").allowed()).isFalse();

        limiter.reset("client-a");
        assertThat(limiter.trackedClientCount()).isZero();
        assertThat(limiter.tryConsume("client-a").allowed()).isTrue();
    }

    @Test
    void enforcesExactLimitUnderConcurrentLoad() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        int capacity = 10;
        int totalRequests = 50;
        RateLimiterService limiter = new RateLimiterService(capacity, capacity, Duration.ofMinutes(1), clock);

        ExecutorService pool = Executors.newFixedThreadPool(totalRequests);
        CountDownLatch ready = new CountDownLatch(totalRequests);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger allowedCount = new AtomicInteger();
        AtomicInteger rejectedCount = new AtomicInteger();

        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < totalRequests; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await(5, TimeUnit.SECONDS);
                        if (limiter.tryConsume("shared-client").allowed()) {
                            allowedCount.incrementAndGet();
                        } else {
                            rejectedCount.incrementAndGet();
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<?> future : futures) {
                future.get(5, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(allowedCount.get()).isEqualTo(capacity);
        assertThat(rejectedCount.get()).isEqualTo(totalRequests - capacity);
    }

    @Test
    void rejectsInvalidConstructorArgumentsAndBlankKeys() {
        Clock clock = Clock.systemUTC();

        assertThatThrownBy(() -> new RateLimiterService(0, 1, Duration.ofSeconds(1), clock))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RateLimiterService(1, 0, Duration.ofSeconds(1), clock))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RateLimiterService(1, 1, Duration.ZERO, clock))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RateLimiterService(1, 1, Duration.ofSeconds(-5), clock))
                .isInstanceOf(IllegalArgumentException.class);

        RateLimiterService limiter = new RateLimiterService(1, 1, Duration.ofSeconds(10), clock);
        assertThatThrownBy(() -> limiter.tryConsume(null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> limiter.tryConsume("   "))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static final class MutableClock extends Clock {
        private Instant current;
        private final ZoneId zone;

        private MutableClock(Instant initial) {
            this(initial, ZoneOffset.UTC);
        }

        private MutableClock(Instant initial, ZoneId zone) {
            this.current = initial;
            this.zone = zone;
        }

        private synchronized void advance(Duration duration) {
            this.current = this.current.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new MutableClock(current, zone);
        }

        @Override
        public synchronized Instant instant() {
            return current;
        }
    }
}
