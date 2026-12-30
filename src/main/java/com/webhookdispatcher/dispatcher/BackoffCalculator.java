package com.webhookdispatcher.dispatcher;

import com.webhookdispatcher.config.DispatcherProperties;
import java.time.Duration;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Computes capped exponential backoff delays between failed webhook delivery attempts.
 */
@Component
public class BackoffCalculator {

    private final Duration initialBackoff;
    private final double multiplier;
    private final Duration maxBackoff;

    @Autowired
    public BackoffCalculator(DispatcherProperties properties) {
        this(
                Objects.requireNonNull(properties, "properties must not be null").getInitialBackoff(),
                properties.getBackoffMultiplier(),
                properties.getMaxBackoff()
        );
    }

    public BackoffCalculator(Duration initialBackoff, double multiplier, Duration maxBackoff) {
        if (initialBackoff == null || initialBackoff.isZero() || initialBackoff.isNegative()) {
            throw new IllegalArgumentException("initialBackoff must be positive");
        }
        if (multiplier < 1.0) {
            throw new IllegalArgumentException("multiplier must be at least 1.0");
        }
        if (maxBackoff == null || maxBackoff.isZero() || maxBackoff.isNegative()) {
            throw new IllegalArgumentException("maxBackoff must be positive");
        }
        if (maxBackoff.compareTo(initialBackoff) < 0) {
            throw new IllegalArgumentException("maxBackoff must be greater than or equal to initialBackoff");
        }
        this.initialBackoff = initialBackoff;
        this.multiplier = multiplier;
        this.maxBackoff = maxBackoff;
    }

    /**
     * Returns the delay to wait after the given 1-indexed failed attempt number.
     */
    public Duration delayForAttempt(int failedAttemptNumber) {
        if (failedAttemptNumber < 1) {
            throw new IllegalArgumentException("failedAttemptNumber must be at least 1");
        }
        double scaledMillis = initialBackoff.toMillis() * Math.pow(multiplier, failedAttemptNumber - 1);
        long maxMillis = maxBackoff.toMillis();
        if (Double.isInfinite(scaledMillis) || Double.isNaN(scaledMillis) || scaledMillis >= maxMillis) {
            return maxBackoff;
        }
        return Duration.ofMillis(Math.max(1L, Math.round(scaledMillis)));
    }
}
