package com.webhookdispatcher.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration properties for the per-client Token Bucket rate limiter.
 */
@Validated
@ConfigurationProperties(prefix = "app.ratelimit")
public class RateLimitProperties {

    @Min(1)
    private int capacity = 10;

    @Min(1)
    private int refillTokens = 10;

    @NotNull
    private Duration refillPeriod = Duration.ofMinutes(1);

    public int getCapacity() {
        return capacity;
    }

    public void setCapacity(int capacity) {
        this.capacity = capacity;
    }

    public int getRefillTokens() {
        return refillTokens;
    }

    public void setRefillTokens(int refillTokens) {
        this.refillTokens = refillTokens;
    }

    public Duration getRefillPeriod() {
        return refillPeriod;
    }

    public void setRefillPeriod(Duration refillPeriod) {
        this.refillPeriod = refillPeriod;
    }
}
