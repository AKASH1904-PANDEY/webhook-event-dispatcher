package com.webhookdispatcher.ratelimit;

/**
 * Immutable decision returned by the per-client Token Bucket rate limiter.
 *
 * @param allowed           whether the request is permitted
 * @param remainingTokens   remaining whole tokens available after this check
 * @param limit             configured bucket capacity for the client
 * @param retryAfterSeconds whole seconds until the next token is available (0 when allowed)
 */
public record RateLimitResult(
        boolean allowed,
        int remainingTokens,
        int limit,
        long retryAfterSeconds
) {

    public static RateLimitResult allowed(int remainingTokens, int limit) {
        return new RateLimitResult(true, Math.max(0, remainingTokens), limit, 0L);
    }

    public static RateLimitResult rejected(int limit, long retryAfterSeconds) {
        return new RateLimitResult(false, 0, limit, Math.max(1L, retryAfterSeconds));
    }
}
