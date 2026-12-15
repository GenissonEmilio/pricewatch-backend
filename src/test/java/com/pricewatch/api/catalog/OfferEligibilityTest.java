package com.pricewatch.api.catalog;

import static com.pricewatch.api.catalog.ObservationTest.NOW;
import static com.pricewatch.api.catalog.ObservationTest.URL;
import static com.pricewatch.api.catalog.ObservationTest.priced;
import static org.assertj.core.api.Assertions.assertThat;

import com.pricewatch.api.catalog.OfferEligibility.Freshness;
import com.pricewatch.api.catalog.OfferEligibility.MappingStatus;
import com.pricewatch.api.catalog.Observation.Availability;
import com.pricewatch.api.catalog.Observation.Shipping;
import com.pricewatch.api.catalog.Observation.TimeBasis;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

class OfferEligibilityTest {
    private static final Instant VALID_UNTIL = NOW.plusSeconds(3_600);
    private static final Observation IN_STOCK_BRL = priced(9_990, "BRL", new Shipping.Unknown());

    @Test
    void freshUntilJustBeforeValidUntil() {
        assertThat(OfferEligibility.freshness(VALID_UNTIL, VALID_UNTIL.minusNanos(1))).isEqualTo(Freshness.FRESH);
        assertThat(OfferEligibility.freshness(VALID_UNTIL, VALID_UNTIL)).isEqualTo(Freshness.EXPIRED);
    }

    @Test
    void approvedInStockBrlFreshOfferIsEligible() {
        assertThat(OfferEligibility.isEligible(MappingStatus.APPROVED, IN_STOCK_BRL, VALID_UNTIL, NOW)).isTrue();
    }

    @Test
    void everyMissingConditionRemovesTheOfferFromComparison() {
        assertThat(OfferEligibility.isEligible(MappingStatus.PENDING_REVIEW, IN_STOCK_BRL, VALID_UNTIL, NOW)).isFalse();
        assertThat(OfferEligibility.isEligible(MappingStatus.REJECTED, IN_STOCK_BRL, VALID_UNTIL, NOW)).isFalse();
        assertThat(OfferEligibility.isEligible(MappingStatus.APPROVED, IN_STOCK_BRL, VALID_UNTIL, VALID_UNTIL)).isFalse();
        assertThat(OfferEligibility.isEligible(MappingStatus.APPROVED,
                priced(9_990, "USD", new Shipping.Unknown()), VALID_UNTIL, NOW)).isFalse();
        assertThat(OfferEligibility.isEligible(MappingStatus.APPROVED, new Observation(OptionalInt.of(9_990),
                Optional.of("BRL"), new Shipping.Unknown(), Availability.UNKNOWN, URL, NOW, TimeBasis.FETCHED, NOW),
                VALID_UNTIL, NOW)).isFalse();
        assertThat(OfferEligibility.isEligible(MappingStatus.APPROVED, new Observation(OptionalInt.empty(),
                Optional.empty(), new Shipping.Unknown(), Availability.IN_STOCK, URL, NOW, TimeBasis.FETCHED, NOW),
                VALID_UNTIL, NOW)).isFalse();
    }
}
