package com.pricewatch.api.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.pricewatch.api.catalog.Observation.Availability;
import com.pricewatch.api.catalog.Observation.Shipping;
import com.pricewatch.api.catalog.Observation.TimeBasis;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

class ObservationTest {
    static final Instant NOW = Instant.parse("2026-01-01T12:00:00Z");
    static final URI URL = URI.create("https://loja.example/produto/1");

    @Test
    void keepsCurrencyUrlAndTimesAndComputesTotalOnlyWithQuotedShipping() {
        Observation quoted = priced(10_000, "BRL", new Shipping.Quoted(1_500, " Capitais "));

        assertThat(quoted.totalCents()).hasValue(11_500);
        assertThat(((Shipping.Quoted) quoted.shipping()).deliveryScope()).isEqualTo("Capitais");
        assertThat(priced(10_000, "BRL", new Shipping.Quoted(0, "Brasil")).totalCents()).hasValue(10_000);
        assertThat(priced(10_000, "USD", new Shipping.Unknown()).totalCents()).isEmpty();
        assertThat(priced(10_000, "USD", new Shipping.Unknown()).currency()).contains("USD");
    }

    @Test
    void captureWithoutPriceIsAbsenceNotZero() {
        Observation absent = new Observation(OptionalInt.empty(), Optional.empty(), new Shipping.Unknown(),
                Availability.OUT_OF_STOCK, URL, NOW, TimeBasis.FETCHED, NOW);

        assertThat(absent.priceCents()).isEmpty();
        assertThat(absent.totalCents()).isEmpty();
        assertThatIllegalArgumentException().isThrownBy(() -> new Observation(OptionalInt.empty(), Optional.of("BRL"),
                new Shipping.Quoted(100, "Brasil"), Availability.UNKNOWN, URL, NOW, TimeBasis.FETCHED, NOW));
    }

    @Test
    void rejectsInvalidMoney() {
        assertThatIllegalArgumentException().isThrownBy(() -> priced(0, "BRL", new Shipping.Unknown()));
        assertThatIllegalArgumentException().isThrownBy(() -> priced(1, "brl", new Shipping.Unknown()));
        assertThatIllegalArgumentException().isThrownBy(() -> new Observation(OptionalInt.of(100), Optional.empty(),
                new Shipping.Unknown(), Availability.IN_STOCK, URL, NOW, TimeBasis.FETCHED, NOW));
        assertThatIllegalArgumentException().isThrownBy(() -> new Shipping.Quoted(-1, "Brasil"));
        assertThatIllegalArgumentException().isThrownBy(() -> new Shipping.Quoted(1, " "));
        assertThatIllegalArgumentException().isThrownBy(() ->
                priced(Integer.MAX_VALUE, "BRL", new Shipping.Quoted(1, "Brasil")));
        assertThat(priced(Integer.MAX_VALUE - 1, "BRL", new Shipping.Quoted(1, "Brasil")).totalCents())
                .hasValue(Integer.MAX_VALUE);
    }

    @Test
    void rejectsUnsafeSourceUrls() {
        for (String url : new String[] {"http://loja.example/p", "https:///p", "https://user:pw@loja.example/p",
                "/relativo", "https://loja.example/" + "p".repeat(2048)}) {
            assertThatIllegalArgumentException().as(url).isThrownBy(() -> new Observation(OptionalInt.of(1),
                    Optional.of("BRL"), new Shipping.Unknown(), Availability.IN_STOCK, URI.create(url), NOW,
                    TimeBasis.FETCHED, NOW));
        }
    }

    @Test
    void enforcesObservedBeforeFetchedBeforeNow() {
        Observation provider = new Observation(OptionalInt.of(500), Optional.of("BRL"), new Shipping.Unknown(),
                Availability.IN_STOCK, URL, NOW.minusSeconds(60), TimeBasis.PROVIDER, NOW);
        provider.requireFetchedBy(NOW);

        assertThatIllegalArgumentException().isThrownBy(() -> provider.requireFetchedBy(NOW.minusMillis(1)));
        assertThatIllegalArgumentException().isThrownBy(() -> new Observation(OptionalInt.of(500), Optional.of("BRL"),
                new Shipping.Unknown(), Availability.IN_STOCK, URL, NOW.plusSeconds(1), TimeBasis.PROVIDER, NOW));
        assertThatIllegalArgumentException().isThrownBy(() -> new Observation(OptionalInt.of(500), Optional.of("BRL"),
                new Shipping.Unknown(), Availability.IN_STOCK, URL, NOW.minusSeconds(1), TimeBasis.FETCHED, NOW));
    }

    @Test
    void validityStartsAtObservedAtNotAtFetch() {
        Observation provider = new Observation(OptionalInt.of(500), Optional.of("BRL"), new Shipping.Unknown(),
                Availability.IN_STOCK, URL, NOW.minusSeconds(600), TimeBasis.PROVIDER, NOW);

        assertThat(provider.validUntil(Duration.ofHours(1))).isEqualTo(NOW.minusSeconds(600).plus(Duration.ofHours(1)));
        assertThatIllegalArgumentException().isThrownBy(() -> provider.validUntil(Duration.ZERO));
    }

    static Observation priced(int priceCents, String currency, Shipping shipping) {
        return new Observation(OptionalInt.of(priceCents), Optional.of(currency), shipping, Availability.IN_STOCK,
                URL, NOW, TimeBasis.FETCHED, NOW);
    }
}
