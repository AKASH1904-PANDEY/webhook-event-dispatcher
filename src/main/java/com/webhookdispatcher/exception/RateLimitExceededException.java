package com.webhookdispatcher.exception;

import com.webhookdispatcher.ratelimit.RateLimitResult;
import java.util.Objects;

/**
 * Thrown when a client exhausts its token bucket allowance (mapped to HTTP 429).
 */
public class RateLimitExceededException extends RuntimeException {

    private final RateLimitResult rateLimitResult;

    public RateLimitExceededException(String clientId, RateLimitResult rateLimitResult) {
        super("Rate limit exceeded for client '" + clientId
                + "'. Retry after " + Objects.requireNonNull(rateLimitResult).retryAfterSeconds() + " second(s).");
        this.rateLimitResult = rateLimitResult;
    }

    public RateLimitResult getRateLimitResult() {
        return rateLimitResult;
    }
}
