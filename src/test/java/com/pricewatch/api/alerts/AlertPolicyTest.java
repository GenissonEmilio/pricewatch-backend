package com.pricewatch.api.alerts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.pricewatch.api.alerts.AlertPolicy.Decision;
import com.pricewatch.api.alerts.AlertPolicy.EligiblePrice;
import com.pricewatch.api.alerts.AlertPolicy.State;
import com.pricewatch.api.alerts.AlertPolicy.Status;
import com.pricewatch.api.alerts.AlertPolicy.Trigger;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AlertPolicyTest {
    private static final Instant NOW = Instant.parse("2026-01-01T12:00:00Z");
    private static final UUID ALERT = new UUID(0, 1);
    private static final UUID PRODUCT = new UUID(0, 2);
    private static final UUID OFFER = new UUID(0, 3);
    private static final UUID CAPTURE = new UUID(0, 4);
    private static final int TARGET = 1_000;

    private final AlertPolicy policy = new AlertPolicy(AlertPolicy.DEFAULT_MINIMUM_TRIGGER_INTERVAL);

    @Test
    void createsActiveArmedAlertAndValidatesTarget() {
        State state = initial();
        assertThat(state.status()).isEqualTo(Status.ACTIVE);
        assertThat(state.armed()).isTrue();
        assertThat(state.lastTriggeredAt()).isEmpty();
        assertThat(state.createdAt()).isEqualTo(NOW);
        assertThat(state.updatedAt()).isEqualTo(NOW);
        assertThat(AlertPolicy.create(ALERT, PRODUCT, Integer.MAX_VALUE, NOW).targetPriceCents())
                .isEqualTo(Integer.MAX_VALUE);
        assertThatIllegalArgumentException().isThrownBy(() -> AlertPolicy.create(ALERT, PRODUCT, 0, NOW));
        assertThatIllegalArgumentException().isThrownBy(() ->
                AlertPolicy.patch(state, OptionalInt.of(-1), Optional.empty(), NOW));
    }

    @Test
    void triggersAtExactTargetWithSelectedOfferAndDisarmsUntilPriceRises() {
        EligiblePrice price = new EligiblePrice(PRODUCT, new UUID(0, 5), TARGET, "BRL",
                NOW.minusSeconds(30), NOW.plusSeconds(30));
        Decision decision = policy.evaluate(initial(), CAPTURE, NOW, Optional.of(price));
        assertThat(decision.trigger()).contains(new Trigger(ALERT, CAPTURE, price, TARGET, NOW));
        State disarmed = decision.state();
        assertThat(disarmed.armed()).isFalse();
        assertThat(disarmed.lastTriggeredAt()).contains(NOW);
        assertUnchanged(evaluate(disarmed, NOW.plusSeconds(1), TARGET), disarmed);
        assertUnchanged(evaluate(disarmed, NOW.plus(Duration.ofHours(25)), TARGET), disarmed);

        State rearmed = evaluate(disarmed, NOW.plusSeconds(2), TARGET + 1).state();
        assertThat(rearmed.armed()).isTrue();
        assertThat(rearmed.lastTriggeredAt()).contains(NOW);
        assertThat(rearmed.updatedAt()).isEqualTo(NOW.plusSeconds(2));
        assertUnchanged(evaluate(rearmed, NOW.plusSeconds(3), TARGET + 1), rearmed);
    }

    @Test
    void respectsInclusiveCooldownBoundaryAndKeepsAlertArmedDuringCooldown() {
        State fired = evaluate(initial(), NOW, TARGET).state();
        State rearmed = evaluate(fired, NOW.plusSeconds(1), TARGET + 1).state();
        Instant cutoff = NOW.plus(Duration.ofHours(24));
        assertUnchanged(evaluate(rearmed, cutoff.minusNanos(1), TARGET - 1), rearmed);

        Decision atCutoff = evaluate(rearmed, cutoff, TARGET - 1);
        assertThat(atCutoff.trigger()).isPresent();
        assertThat(atCutoff.state().lastTriggeredAt()).contains(cutoff);
        assertThat(atCutoff.state().updatedAt()).isEqualTo(cutoff);
    }

    @Test
    void supportsCallerSuppliedCooldown() {
        AlertPolicy custom = new AlertPolicy(Duration.ofMinutes(5));
        State fired = evaluate(initial(), NOW, TARGET).state();
        State rearmed = evaluate(fired, NOW.plusSeconds(1), TARGET + 1).state();
        assertThat(custom.evaluate(rearmed, CAPTURE, NOW.plusSeconds(300),
                Optional.of(price(TARGET, NOW.plusSeconds(300)))).trigger()).isPresent();
        assertThatIllegalArgumentException().isThrownBy(() -> new AlertPolicy(Duration.ofSeconds(-1)));
    }

    @Test
    void leavesStateUnchangedWithoutFreshEligiblePriceForSameVariant() {
        State armed = initial();
        State disarmed = evaluate(armed, NOW, TARGET).state();
        Instant next = NOW.plusSeconds(30);
        assertUnchanged(policy.evaluate(disarmed, CAPTURE, next, Optional.empty()), disarmed);

        EligiblePrice expired = new EligiblePrice(PRODUCT, OFFER, TARGET + 1, "BRL", NOW, next);
        assertUnchanged(policy.evaluate(disarmed, CAPTURE, next, Optional.of(expired)), disarmed);

        EligiblePrice fresh = new EligiblePrice(PRODUCT, OFFER, TARGET, "BRL", NOW, next);
        assertThat(policy.evaluate(armed, CAPTURE, next.minusNanos(1), Optional.of(fresh)).trigger()).isPresent();
        assertUnchanged(policy.evaluate(armed, CAPTURE, next, Optional.of(fresh)), armed);

        EligiblePrice otherVariant = new EligiblePrice(new UUID(0, 6), OFFER, TARGET, "BRL", NOW, next);
        EligiblePrice foreignCurrency = new EligiblePrice(PRODUCT, OFFER, TARGET, "USD", NOW, next);
        EligiblePrice future = new EligiblePrice(PRODUCT, OFFER, TARGET, "BRL", next.plusSeconds(1), next.plusSeconds(2));
        for (EligiblePrice rejected : new EligiblePrice[] {otherVariant, foreignCurrency, future}) {
            assertUnchanged(policy.evaluate(armed, CAPTURE, next.minusNanos(1), Optional.of(rejected)), armed);
        }
    }

    @Test
    void patchRearmsOnlyOnEffectiveTargetChangeOrReactivationAndPreservesLastTrigger() {
        State fired = evaluate(initial(), NOW, TARGET).state();
        Instant next = NOW.plusSeconds(1);
        assertThat(AlertPolicy.patch(fired, OptionalInt.of(TARGET), Optional.of(Status.ACTIVE), next))
                .isSameAs(fired);

        State newTarget = AlertPolicy.patch(fired, OptionalInt.of(TARGET - 1), Optional.empty(), next);
        assertThat(newTarget.armed()).isTrue();
        assertThat(newTarget.lastTriggeredAt()).contains(NOW);
        assertThat(newTarget.updatedAt()).isEqualTo(next);
        assertUnchanged(evaluate(newTarget, next, TARGET - 1), newTarget);

        State paused = AlertPolicy.patch(fired, OptionalInt.empty(), Optional.of(Status.PAUSED), next);
        assertThat(paused.armed()).isFalse();
        State updatedWhilePaused = AlertPolicy.patch(fired, OptionalInt.of(TARGET - 1),
                Optional.of(Status.PAUSED), next);
        assertThat(updatedWhilePaused.status()).isEqualTo(Status.PAUSED);
        assertUnchanged(evaluate(updatedWhilePaused, next, TARGET - 1), updatedWhilePaused);

        State reactivated = AlertPolicy.patch(paused, OptionalInt.empty(), Optional.of(Status.ACTIVE), next);
        assertThat(reactivated.status()).isEqualTo(Status.ACTIVE);
        assertThat(reactivated.armed()).isTrue();
        assertThat(reactivated.createdAt()).isEqualTo(fired.createdAt());
        assertThat(reactivated.lastTriggeredAt()).contains(NOW);
        assertThat(reactivated.updatedAt()).isEqualTo(next);
    }

    private static State initial() {
        return AlertPolicy.create(ALERT, PRODUCT, TARGET, NOW);
    }

    private Decision evaluate(State state, Instant evaluatedAt, int priceCents) {
        return policy.evaluate(state, CAPTURE, evaluatedAt, Optional.of(price(priceCents, evaluatedAt)));
    }

    private static EligiblePrice price(int priceCents, Instant observedAt) {
        return new EligiblePrice(PRODUCT, OFFER, priceCents, "BRL", observedAt, observedAt.plusSeconds(60));
    }

    private static void assertUnchanged(Decision decision, State state) {
        assertThat(decision.state()).isSameAs(state);
        assertThat(decision.trigger()).isEmpty();
    }
}
