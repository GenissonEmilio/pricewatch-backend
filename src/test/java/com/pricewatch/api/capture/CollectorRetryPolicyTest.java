package com.pricewatch.api.capture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.pricewatch.api.capture.CollectorRetryPolicy.Decision;
import com.pricewatch.api.capture.CollectorRetryPolicy.Failure;
import java.time.Duration;
import java.util.Optional;
import java.util.function.LongUnaryOperator;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.Test;

class CollectorRetryPolicyTest {
    @Test
    void doublesTheBackoffUntilTheCapAndAppliesBoundedJitter() {
        var upper = policy(bound -> 0);
        var lower = policy(bound -> bound - 1);

        assertThat(upper.afterFailure(1, Failure.TRANSIENT)).isEqualTo(retrySeconds(2));
        assertThat(upper.afterFailure(2, Failure.TRANSIENT)).isEqualTo(retrySeconds(4));
        assertThat(upper.afterFailure(3, Failure.TRANSIENT)).isEqualTo(retrySeconds(6));
        assertThat(upper.afterFailure(4, Failure.TRANSIENT)).isEqualTo(retrySeconds(6));
        assertThat(lower.afterFailure(1, Failure.TRANSIENT)).isEqualTo(retrySeconds(1));
        assertThat(lower.afterFailure(4, Failure.TRANSIENT)).isEqualTo(retrySeconds(3));
    }

    @Test
    void respectsRetryAfterAboveTheLocalCapAndPreservesItOnExhaustion() {
        var policy = policy(bound -> 0);
        Duration serverDelay = Duration.ofSeconds(Long.MAX_VALUE);

        assertThat(policy.afterRateLimit(1, Optional.empty())).isEqualTo(retrySeconds(2));
        assertThat(policy.afterRateLimit(2, Optional.of(Duration.ofSeconds(1)))).isEqualTo(retrySeconds(4));
        assertThat(policy.afterRateLimit(4, Optional.of(serverDelay))).isEqualTo(new Decision.Retry(serverDelay));
        assertThat(policy.afterRateLimit(5, Optional.of(serverDelay)))
                .isEqualTo(new Decision.Exhausted(Optional.of(serverDelay)));
        assertThat(policy.afterFailure(5, Failure.TRANSIENT)).isEqualTo(new Decision.Exhausted(Optional.empty()));
    }

    @Test
    void doesNotOverflowWithVeryLargeAttemptsOrBackoffLimits() {
        Duration maxDelay = Duration.ofNanos(Long.MAX_VALUE);
        var policy = new CollectorRetryPolicy(Duration.ofNanos(1), maxDelay, Integer.MAX_VALUE, random(bound -> 0));

        assertThat(policy.afterFailure(Integer.MAX_VALUE - 1, Failure.TRANSIENT))
                .isEqualTo(new Decision.Retry(maxDelay));
    }

    @Test
    void distinguishesSuspensionFromOtherTerminalFailuresWithoutSamplingJitter() {
        var policy = policy(bound -> {
            throw new AssertionError("terminal failures never sample jitter");
        });

        assertThat(policy.afterFailure(1, Failure.ACCESS_DENIED)).isEqualTo(Decision.Stop.SUSPEND_SOURCE);
        assertThat(policy.afterFailure(1, Failure.PERMANENT)).isEqualTo(Decision.Stop.PERMANENT);
        assertThat(policy.afterFailure(1, Failure.INVALID_RESPONSE)).isEqualTo(Decision.Stop.INVALID_RESPONSE);
    }

    @Test
    void rejectsMalformedSettingsAndAttemptMetadata() {
        Duration second = Duration.ofSeconds(1);
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new CollectorRetryPolicy(Duration.ZERO, second, 1, random(bound -> 0)));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new CollectorRetryPolicy(second, second.negated(), 1, random(bound -> 0)));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new CollectorRetryPolicy(second.multipliedBy(2), second, 1, random(bound -> 0)));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new CollectorRetryPolicy(second, second, 0, random(bound -> 0)));
        assertThatIllegalArgumentException().isThrownBy(() ->
                new CollectorRetryPolicy(second, Duration.ofSeconds(Long.MAX_VALUE), 1, random(bound -> 0)));
        var policy = policy(bound -> 0);
        assertThatIllegalArgumentException().isThrownBy(() -> policy.afterFailure(0, Failure.TRANSIENT));
        assertThatIllegalArgumentException().isThrownBy(() -> policy.afterRateLimit(1, Optional.of(second.negated())));
    }

    private static CollectorRetryPolicy policy(LongUnaryOperator draw) {
        return new CollectorRetryPolicy(Duration.ofSeconds(2), Duration.ofSeconds(6), 5, random(draw));
    }

    private static Decision.Retry retrySeconds(long seconds) {
        return new Decision.Retry(Duration.ofSeconds(seconds));
    }

    private static RandomGenerator random(LongUnaryOperator draw) {
        return new RandomGenerator() {
            @Override
            public long nextLong() {
                throw new AssertionError("jitter must use a bounded draw");
            }

            @Override
            public long nextLong(long bound) {
                return draw.applyAsLong(bound);
            }
        };
    }
}
