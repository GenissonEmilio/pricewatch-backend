package com.pricewatch.api.capture;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.random.RandomGenerator;

/** Decides what follows a failed fetch. The scheduler owns time and execution state. */
public final class CollectorRetryPolicy {
    public enum Failure {
        TRANSIENT, PERMANENT, ACCESS_DENIED, INVALID_RESPONSE
    }

    public sealed interface Decision {
        record Retry(Duration delay) implements Decision {}

        /** Ends this run. The scheduler also applies the provider floor to any later run. */
        record Exhausted(Optional<Duration> retryAfter) implements Decision {}

        enum Stop implements Decision {
            PERMANENT, SUSPEND_SOURCE, INVALID_RESPONSE
        }
    }

    private final long baseNanos;
    private final long maxNanos;
    private final int maxAttempts;
    private final RandomGenerator random;

    /** maxAttempts includes the initial fetch. Backoff limits must fit in signed nanoseconds. */
    public CollectorRetryPolicy(Duration baseDelay, Duration maxDelay, int maxAttempts, RandomGenerator random) {
        baseNanos = positiveNanos(baseDelay, "baseDelay");
        maxNanos = positiveNanos(maxDelay, "maxDelay");
        if (baseNanos > maxNanos) {
            throw new IllegalArgumentException("baseDelay must not exceed maxDelay");
        }
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be positive");
        }
        this.maxAttempts = maxAttempts;
        this.random = Objects.requireNonNull(random, "random");
    }

    /** failedAttempt counts completed fetches in this run, including the current failure. */
    public Decision afterFailure(int failedAttempt, Failure failure) {
        requireAttempt(failedAttempt);
        return switch (failure) {
            case TRANSIENT -> retry(failedAttempt, Optional.empty());
            case PERMANENT -> Decision.Stop.PERMANENT;
            case ACCESS_DENIED -> Decision.Stop.SUSPEND_SOURCE;
            case INVALID_RESPONSE -> Decision.Stop.INVALID_RESPONSE;
        };
    }

    /** The adapter supplies the remaining delay from the provider, if available. */
    public Decision afterRateLimit(int failedAttempt, Optional<Duration> retryAfter) {
        requireAttempt(failedAttempt);
        if (retryAfter.filter(Duration::isNegative).isPresent()) {
            throw new IllegalArgumentException("retryAfter must not be negative");
        }
        return retry(failedAttempt, retryAfter);
    }

    private Decision retry(int failedAttempt, Optional<Duration> retryAfter) {
        if (failedAttempt >= maxAttempts) {
            return new Decision.Exhausted(retryAfter);
        }

        long limit = baseNanos;
        // A positive nanosecond value reaches the ceiling in at most 63 doublings.
        for (int attempt = 1; attempt < failedAttempt && limit < maxNanos; attempt++) {
            limit += Math.min(limit, maxNanos - limit);
        }

        // Equal jitter keeps at least half of the backoff. The exclusive bound
        // remains representable even when the local limit is Long.MAX_VALUE.
        long half = limit / 2;
        Duration delay = Duration.ofNanos(limit - random.nextLong(half + 1));
        return new Decision.Retry(retryAfter.filter(floor -> floor.compareTo(delay) > 0).orElse(delay));
    }

    private static void requireAttempt(int failedAttempt) {
        if (failedAttempt < 1) {
            throw new IllegalArgumentException("failedAttempt must be positive");
        }
    }

    private static long positiveNanos(Duration delay, String name) {
        if (delay.isZero() || delay.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        try {
            return delay.toNanos();
        } catch (ArithmeticException overflow) {
            throw new IllegalArgumentException(name + " exceeds the nanosecond range", overflow);
        }
    }
}
