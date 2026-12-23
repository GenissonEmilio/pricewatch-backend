package com.pricewatch.api.capture.collector;

import static org.assertj.core.api.Assertions.assertThat;

import com.pricewatch.api.catalog.Observation;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class DemoCatalogAdapterTest {
    private static final Instant NOW = Instant.parse("2026-01-01T12:00:00Z");
    private static final String OFFER = """
            {"id":"fone-serie-a","sellerId":"loja-demo","sellerName":"Loja Fictícia PriceWatch",
             "priceCents":12000,"currency":"BRL","availability":"in_stock"}
            """;

    private final DemoCatalogAdapter adapter = new DemoCatalogAdapter(Clock.fixed(NOW, ZoneOffset.UTC));

    @AfterEach
    void closeClient() {
        adapter.close();
    }

    @Test
    void normalizesFictitiousOfferWithoutInventingShipping() {
        var page = (PriceSourceAdapter.Result.Page) parse(feed(true, OFFER), 2);
        var item = (PriceSourceAdapter.Item.Offer) page.items().getFirst();
        assertThat(page.nextCursor()).isEmpty();
        assertThat(item.listingExternalId()).isEqualTo("fone-serie-a");
        assertThat(item.sellerExternalId()).isEqualTo("loja-demo");
        assertThat(item.observationExternalId()).isNull();
        assertThat(item.observation().priceCents()).hasValue(12000);
        assertThat(item.observation().currency()).contains("BRL");
        assertThat(item.observation().observedAt()).isEqualTo(NOW);
        assertThat(item.observation().shipping()).isInstanceOf(Observation.Shipping.Unknown.class);
        assertThat(item.observation().sourceUrl().getHost()).isEqualTo(DemoCatalogAdapter.HOST);
    }

    @Test
    void rejectsIncorrectLabelDuplicateListingOversizedPageAndMalformedAmount() {
        String second = OFFER.replace("fone-serie-a", "teclado-serie-b");
        assertThat(parse(feed(false, OFFER), 2)).isInstanceOf(PriceSourceAdapter.Result.InvalidResponse.class);
        assertThat(parse(feed(true, OFFER + "," + OFFER), 2)).isInstanceOf(PriceSourceAdapter.Result.InvalidResponse.class);
        assertThat(parse(feed(true, OFFER + "," + second), 1)).isInstanceOf(PriceSourceAdapter.Result.InvalidResponse.class);
        assertThat(parse(feed(true, OFFER.replace("12000", "12000.5")), 2))
                .isInstanceOf(PriceSourceAdapter.Result.InvalidResponse.class);
        assertThat(parse(feed(true, OFFER.replace("12000", "2147483648")), 2))
                .isInstanceOf(PriceSourceAdapter.Result.InvalidResponse.class);
    }

    @Test
    void refusesAnUnapprovedHostBeforeNetworkAccess() throws InterruptedException {
        var request = new PriceSourceAdapter.FetchRequest(Optional.empty(), 2, Duration.ofSeconds(1),
                Set.of("mercadolivre.com.br"));
        assertThat(adapter.fetchPage(request)).isInstanceOf(PriceSourceAdapter.Result.AccessDenied.class);
    }

    private PriceSourceAdapter.Result parse(String payload, int limit) {
        return adapter.parse(payload.getBytes(StandardCharsets.UTF_8), limit);
    }

    private static String feed(boolean synthetic, String offers) {
        return "{\"schemaVersion\":1,\"synthetic\":" + synthetic + ",\"offers\":[" + offers + "]}";
    }
}
