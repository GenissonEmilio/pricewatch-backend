package com.pricewatch.api.capture.collector;

import static org.assertj.core.api.Assertions.assertThat;

import com.pricewatch.api.capture.collector.PriceSourceAdapter.FetchRequest;
import com.pricewatch.api.capture.collector.PriceSourceAdapter.Item;
import com.pricewatch.api.capture.collector.PriceSourceAdapter.Result;
import com.pricewatch.api.catalog.Observation;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class OpenPricesAdapterTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-27T12:00:00Z"), ZoneOffset.UTC);
    private static final String VALID = price();

    @Test
    void normalizesARealReceiptWithoutKeepingWhoSentIt() throws Exception {
        var offer = (Item.Offer) only(VALID);
        assertThat(offer.listingExternalId()).isEqualTo("0070847022206");
        assertThat(offer.sellerExternalId()).isEqualTo("5504");
        assertThat(offer.sellerName()).isEqualTo("Mercado Exemplo");
        assertThat(offer.observationExternalId()).isEqualTo("price:375568");
        assertThat(offer.variantAttributes()).isEqualTo(Map.of("quantity", "473 ml"));
        var observation = offer.observation();
        assertThat(observation.priceCents()).hasValue(1099);
        assertThat(observation.currency()).contains("BRL");
        assertThat(observation.availability()).isEqualTo(Observation.Availability.IN_STOCK);
        assertThat(observation.shipping()).isEqualTo(new Observation.Shipping.Unknown());
        assertThat(observation.observedAt()).isEqualTo("2026-12-10T03:00:00Z");
        assertThat(observation.observedAtBasis()).isEqualTo(Observation.TimeBasis.PROVIDER);
        assertThat(observation.fetchedAt()).isEqualTo(CLOCK.instant());
        assertThat(observation.sourceUrl()).hasToString("https://prices.openfoodfacts.org/prices/375568");
        assertThat(offer.toString()).doesNotContain("pessoa-que-registrou");

        var shelf = (Item.Offer) only(VALID.replace("RECEIPT", "PRICE_TAG"));
        assertThat(shelf.observation().availability()).isEqualTo(Observation.Availability.UNKNOWN);
    }

    @Test
    void rejectsOtherCurrenciesPricesByWeightDuplicatesAndInexactValues() throws Exception {
        for (String invalid : List.of(VALID.replace("\"BRL\"", "\"USD\""),
                VALID.replace("\"price_per\":null", "\"price_per\":\"KILOGRAM\""),
                VALID.replace("\"duplicate_of\":null", "\"duplicate_of\":10"),
                VALID.replace("10.99", "0"), VALID.replace("10.99", "10.999"), VALID.replace("10.99", "\"10.99\""),
                VALID.replace("2026-12-10", "2026-12-28"), VALID.replace("2026-12-10", "ontem"),
                VALID.replace("\"id\":5504", "\"id\":null"))) {
            assertThat(only(invalid)).as(invalid).isEqualTo(new Item.Invalid("0070847022206"));
        }
    }

    @Test
    void pagesCoverEveryPositionEvenWhenTheLimitShrinks() throws Exception {
        var uris = new ArrayList<String>();
        var adapter = new OpenPricesAdapter(CLOCK, (request, deadline) -> {
            uris.add(request.uri().getQuery());
            return ok("{\"total\":100,\"items\":[" + VALID + "]}");
        });
        assertThat(((Result.Page) adapter.fetchPage(request(Optional.empty(), 20))).nextCursor()).contains("20");
        assertThat(((Result.Page) adapter.fetchPage(request(Optional.of("20"), 7))).nextCursor()).contains("25");
        assertThat(((Result.Page) adapter.fetchPage(request(Optional.of("99"), 50))).nextCursor()).isEmpty();
        assertThat(uris.getFirst()).contains("currency=BRL", "date__gte=2026-09-28", "page=1&size=20");
        assertThat(uris.get(1)).contains("page=5&size=5");
        assertThat(adapter.fetchPage(request(Optional.of("x"), 5))).isInstanceOf(Result.InvalidResponse.class);
    }

    @Test
    void providerFailuresStayExplicit() throws Exception {
        assertThat(status(403, null)).isInstanceOf(Result.AccessDenied.class);
        assertThat(status(429, "30")).isEqualTo(new Result.RateLimited(Optional.of(Duration.ofSeconds(30))));
        assertThat(status(503, null)).isEqualTo(new Result.Unavailable(true));
        assertThat(status(400, null)).isEqualTo(new Result.Unavailable(false));
        assertThat(status(302, null)).isInstanceOf(Result.InvalidResponse.class);
        for (String body : List.of("", "[]", "{\"total\":1}", "{\"items\":[]}", "<html>")) {
            assertThat(new OpenPricesAdapter(CLOCK, (request, deadline) -> ok(body))
                    .fetchPage(request(Optional.empty(), 5))).as(body).isInstanceOf(Result.InvalidResponse.class);
        }
        assertThat(new OpenPricesAdapter(CLOCK, (request, deadline) -> {
            throw new IOException("sem rede");
        }).fetchPage(request(Optional.empty(), 5))).isEqualTo(new Result.Unavailable(true));
        assertThat(new OpenPricesAdapter(CLOCK, (request, deadline) -> {
            throw new AssertionError("Host não autorizado não pode ser consultado");
        }).fetchPage(new FetchRequest(Optional.empty(), 5, Duration.ofSeconds(5), Set.of("example.test"))))
                .isInstanceOf(Result.AccessDenied.class);
    }

    private static Result status(int status, String retryAfter) throws Exception {
        return new OpenPricesAdapter(CLOCK, (request, deadline) ->
                new ProviderHttp.Response(status, Optional.ofNullable(retryAfter), new byte[0]))
                .fetchPage(request(Optional.empty(), 5));
    }

    private static Item only(String price) throws Exception {
        var page = (Result.Page) new OpenPricesAdapter(CLOCK, (request, deadline) ->
                ok("{\"total\":1,\"items\":[" + price + "]}")).fetchPage(request(Optional.empty(), 5));
        assertThat(page.nextCursor()).isEmpty();
        return page.items().getFirst();
    }

    private static FetchRequest request(Optional<String> cursor, int limit) {
        return new FetchRequest(cursor, limit, Duration.ofSeconds(5), Set.of(OpenPricesAdapter.HOST));
    }

    private static ProviderHttp.Response ok(String body) {
        return new ProviderHttp.Response(200, Optional.empty(), body.getBytes(StandardCharsets.UTF_8));
    }

    private static String price() {
        return """
                {"id":375568,"type":"PRODUCT","product_code":"0070847022206","price":10.99,"price_per":null,
                 "currency":"BRL","date":"2026-12-10","duplicate_of":null,"owner":"pessoa-que-registrou",
                 "product":{"product_quantity":473,"product_quantity_unit":"ml"},
                 "location":{"id":5504,"osm_name":"Mercado Exemplo"},"proof":{"type":"RECEIPT"}}
                """.strip();
    }
}
