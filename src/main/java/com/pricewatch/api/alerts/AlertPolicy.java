package com.pricewatch.api.alerts;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

public final class AlertPolicy {
    public static final Duration DEFAULT_MINIMUM_TRIGGER_INTERVAL = Duration.ofHours(24);

    private final Duration minimumTriggerInterval;

    public AlertPolicy(Duration minimumTriggerInterval) {
        this.minimumTriggerInterval = Objects.requireNonNull(minimumTriggerInterval);
        if (minimumTriggerInterval.isNegative()) {
            throw new IllegalArgumentException("O intervalo mínimo entre disparos não pode ser negativo.");
        }
    }

    public static State create(UUID alertId, UUID productId, int targetPriceCents, Instant createdAt) {
        return new State(alertId, productId, targetPriceCents, Status.ACTIVE, true,
                Optional.empty(), createdAt, createdAt);
    }

    public static State patch(State state, OptionalInt target, Optional<Status> status, Instant updatedAt) {
        int targetPriceCents = target.orElse(state.targetPriceCents());
        Status finalStatus = status.orElse(state.status());
        boolean targetChanged = targetPriceCents != state.targetPriceCents();
        if (!targetChanged && finalStatus == state.status()) {
            return state;
        }

        boolean reactivated = state.status() == Status.PAUSED && finalStatus == Status.ACTIVE;
        return new State(state.alertId(), state.productId(), targetPriceCents, finalStatus,
                state.armed() || targetChanged || reactivated, state.lastTriggeredAt(), state.createdAt(), updatedAt);
    }

    /**
     * The caller supplies the best eligible offer after a current observation is accepted.
     * Capture integration owns replay detection, concurrency and atomic persistence.
     */
    public Decision evaluate(State state, UUID triggerSnapshotId, Instant evaluatedAt,
            Optional<EligiblePrice> bestPrice) {
        Objects.requireNonNull(triggerSnapshotId);
        Objects.requireNonNull(evaluatedAt);

        if (state.status() == Status.PAUSED || bestPrice.isEmpty()) {
            return Decision.withoutTrigger(state);
        }

        EligiblePrice price = bestPrice.orElseThrow();
        if (!state.productId().equals(price.productId()) || !"BRL".equals(price.currency())
                || evaluatedAt.isBefore(price.observedAt()) || !evaluatedAt.isBefore(price.validUntil())) {
            return Decision.withoutTrigger(state);
        }

        if (price.priceCents() > state.targetPriceCents()) {
            State nextState = state.armed() ? state : state.withEvaluation(true, state.lastTriggeredAt(), evaluatedAt);
            return Decision.withoutTrigger(nextState);
        }

        if (!state.armed() || state.lastTriggeredAt()
                .filter(lastTrigger -> Duration.between(lastTrigger, evaluatedAt).compareTo(minimumTriggerInterval) < 0)
                .isPresent()) {
            return Decision.withoutTrigger(state);
        }

        State nextState = state.withEvaluation(false, Optional.of(evaluatedAt), evaluatedAt);
        Trigger trigger = new Trigger(state.alertId(), triggerSnapshotId, price, state.targetPriceCents(), evaluatedAt);
        return new Decision(nextState, Optional.of(trigger));
    }

    public enum Status {
        ACTIVE, PAUSED;

        String value() {
            return name().toLowerCase(Locale.ROOT);
        }

        static Status fromValue(String value) {
            return valueOf(value.toUpperCase(Locale.ROOT));
        }
    }

    public record State(UUID alertId, UUID productId, int targetPriceCents, Status status, boolean armed,
                        Optional<Instant> lastTriggeredAt, Instant createdAt, Instant updatedAt) {
        public State {
            Objects.requireNonNull(alertId);
            Objects.requireNonNull(productId);
            Objects.requireNonNull(status);
            Objects.requireNonNull(lastTriggeredAt);
            Objects.requireNonNull(createdAt);
            Objects.requireNonNull(updatedAt);
            if (targetPriceCents < 1) {
                throw new IllegalArgumentException("O preço-alvo em centavos deve ser positivo.");
            }
        }

        private State withEvaluation(boolean armed, Optional<Instant> lastTriggeredAt, Instant evaluatedAt) {
            return new State(alertId, productId, targetPriceCents, status, armed, lastTriggeredAt, createdAt, evaluatedAt);
        }
    }

    public record EligiblePrice(UUID productId, UUID offerId, int priceCents, String currency,
                                Instant observedAt, Instant validUntil) {
        public EligiblePrice {
            Objects.requireNonNull(productId);
            Objects.requireNonNull(offerId);
            Objects.requireNonNull(currency);
            Objects.requireNonNull(observedAt);
            Objects.requireNonNull(validUntil);
            if (priceCents < 1) {
                throw new IllegalArgumentException("O preço elegível em centavos deve ser positivo.");
            }
        }
    }

    public record Trigger(UUID alertId, UUID triggerSnapshotId, EligiblePrice price,
                          int targetPriceCents, Instant triggeredAt) {}

    public record Decision(State state, Optional<Trigger> trigger) {
        private static Decision withoutTrigger(State state) {
            return new Decision(state, Optional.empty());
        }
    }
}
