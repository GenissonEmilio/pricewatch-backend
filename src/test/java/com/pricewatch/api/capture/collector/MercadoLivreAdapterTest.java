package com.pricewatch.api.capture.collector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pricewatch.api.capture.collector.MercadoLivreAdapter.Response;
import com.pricewatch.api.capture.collector.PriceSourceAdapter.FetchRequest;
import com.pricewatch.api.capture.collector.PriceSourceAdapter.Item;
import com.pricewatch.api.capture.collector.PriceSourceAdapter.Result;
import com.pricewatch.api.catalog.Observation;
import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class MercadoLivreAdapterTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private static final Set<String> HOSTS = Set.of("api.mercadolibre.com", "produto.mercadolivre.com.br");
    private static final String ACCOUNT = """
            {"id":42,"nickname":"Conta autorizada"}
            """;

    @TempDir Path temp;

    @Test
    void springRegistersTheAdapterOnlyAfterExplicitActivation() {
        var context = new ApplicationContextRunner().withUserConfiguration(MercadoLivreConfiguration.class)
                .withBean(Clock.class, () -> CLOCK);
        context.run(beans -> assertThat(beans).doesNotHaveBean(PriceSourceAdapter.class));
        context.withPropertyValues("pricewatch.mercado-livre.enabled=true",
                "pricewatch.mercado-livre.seller-id=42",
                "pricewatch.mercado-livre.listing-ids=MLB123,MLB456",
                "pricewatch.mercado-livre.access-token-file=" + temp.resolve("token"))
                .run(beans -> assertThat(beans.getBean(PriceSourceAdapter.class).sourceCode()).isEqualTo("mercado-livre"));
    }

    @Test
    void readsOnlyAuthorizedListingsAndConvertsTheMarketplacePriceExactly() throws Exception {
        Path token = Files.writeString(temp.resolve("token"), "TEST-credential\n");
        List<HttpRequest> calls = new ArrayList<>();
        MercadoLivreAdapter adapter = adapter(token, List.of("MLB123", "MLB456"), (request, deadline) -> {
            calls.add(request);
            return switch (request.uri().getPath()) {
                case "/users/me" -> json(ACCOUNT);
                case "/items/MLB123" -> json(item("MLB123", "active", "3", "42"));
                case "/items/MLB456" -> json(item("MLB456", "paused", "3", "42"));
                case "/items/MLB123/sale_price" -> json("""
                        {"amount":123.45,"currency_id":"BRL"}
                        """);
                default -> throw new AssertionError(request.uri());
            };
        });

        Result.Page first = (Result.Page) adapter.fetchPage(request(Optional.empty(), HOSTS));
        Item.Offer offer = (Item.Offer) first.items().getFirst();
        assertThat(offer.listingExternalId()).isEqualTo("MLB123");
        assertThat(offer.sellerExternalId()).isEqualTo("42");
        assertThat(offer.sellerName()).isEqualTo("Conta autorizada");
        assertThat(offer.observationExternalId()).isNull();
        assertThat(offer.observation().priceCents()).hasValue(12345);
        assertThat(offer.observation().currency()).contains("BRL");
        assertThat(offer.observation().availability()).isEqualTo(Observation.Availability.IN_STOCK);
        assertThat(offer.observation().shipping()).isInstanceOf(Observation.Shipping.Unknown.class);
        assertThat(offer.observation().observedAtBasis()).isEqualTo(Observation.TimeBasis.FETCHED);
        assertThat(offer.observation().observedAt()).isEqualTo(CLOCK.instant());
        assertThat(offer.observation().sourceUrl()).isEqualTo(
                URI.create("https://produto.mercadolivre.com.br/MLB-123-exemplo"));
        assertThat(calls).extracting(request -> request.uri().getRawQuery()).contains("context=channel_marketplace");
        assertThat(calls).allSatisfy(request -> {
            assertThat(request.uri().getHost()).isEqualTo("api.mercadolibre.com");
            assertThat(request.method()).isEqualTo("GET");
            assertThat(request.headers().firstValue("Authorization")).contains("Bearer TEST-credential");
        });

        Files.writeString(token, "TEST-rotated");
        Result.Page next = (Result.Page) adapter.fetchPage(request(first.nextCursor(), HOSTS));
        Item.Offer unavailable = (Item.Offer) next.items().getFirst();
        assertThat(unavailable.listingExternalId()).isEqualTo("MLB456");
        assertThat(unavailable.observation().availability()).isEqualTo(Observation.Availability.OUT_OF_STOCK);
        assertThat(unavailable.observation().priceCents()).isEmpty();
        assertThat(next.nextCursor()).isEmpty();
        assertThat(calls.subList(3, 5)).extracting(request -> request.uri().getPath())
                .containsExactly("/users/me", "/items/MLB456");
        assertThat(calls.getLast().headers().firstValue("Authorization")).contains("Bearer TEST-rotated");
    }

    @Test
    void failsClosedWithoutApprovedHostsCredentialsOrAValidCursor() throws Exception {
        Path token = temp.resolve("token");
        var adapter = adapter(token, List.of("MLB123"), (request, deadline) -> {
            throw new AssertionError("Unexpected upstream request");
        });
        assertThat(adapter.fetchPage(request(Optional.empty(), Set.of("api.mercadolibre.com"))))
                .isInstanceOf(Result.AccessDenied.class);
        assertThat(adapter.fetchPage(request(Optional.of("old-configuration:MLB123"), HOSTS)))
                .isInstanceOf(Result.InvalidResponse.class);
        assertThat(adapter.fetchPage(request(Optional.empty(), HOSTS))).isInstanceOf(Result.AccessDenied.class);
        Files.writeString(token, "TEST-credential\nextra-line");
        assertThat(adapter.fetchPage(request(Optional.empty(), HOSTS))).isInstanceOf(Result.AccessDenied.class);
        assertThatThrownBy(() -> adapter(token, List.of("MLB123", "MLB123"), (request, deadline) -> json(ACCOUNT)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void refusesAnUnapprovedAccountOrListingOwner() throws Exception {
        Path token = Files.writeString(temp.resolve("token"), "TEST-credential");
        var wrongAccount = adapter(token, List.of("MLB123"), (request, deadline) -> {
            assertThat(request.uri().getPath()).isEqualTo("/users/me");
            return json("""
                    {"id":9,"nickname":"Outra conta"}
                    """);
        });
        assertThat(wrongAccount.fetchPage(request(Optional.empty(), HOSTS))).isInstanceOf(Result.AccessDenied.class);

        var wrongSeller = adapter(token, List.of("MLB123"), (request, deadline) -> switch (request.uri().getPath()) {
            case "/users/me" -> json(ACCOUNT);
            case "/items/MLB123" -> json(item("MLB123", "active", "1", "9"));
            default -> throw new AssertionError("Unapproved price request");
        });
        assertThat(wrongSeller.fetchPage(request(Optional.empty(), HOSTS))).isInstanceOf(Result.AccessDenied.class);
    }

    @Test
    void discardsNonBrlAndInexactPricesWithoutFabricatingStock() throws Exception {
        Path token = Files.writeString(temp.resolve("token"), "TEST-credential");
        for (String bogus : List.of("""
                {"amount":10,"currency_id":"USD"}
                """, """
                {"amount":123.456,"currency_id":"BRL"}
                """, """
                {"amount":true,"currency_id":"BRL"}
                """, """
                {"amount":21474836.48,"currency_id":"BRL"}
                """)) {
            var adapter = adapter(token, List.of("MLB123"), (request, deadline) -> switch (request.uri().getPath()) {
                case "/users/me" -> json(ACCOUNT);
                case "/items/MLB123" -> json(item("MLB123", "active", "null", "42"));
                default -> json(bogus);
            });
            var page = (Result.Page) adapter.fetchPage(request(Optional.empty(), HOSTS));
            assertThat(page.items()).containsExactly(new Item.Invalid("MLB123"));
        }
        var unknownStock = adapter(token, List.of("MLB123"), (request, deadline) -> switch (request.uri().getPath()) {
            case "/users/me" -> json(ACCOUNT);
            case "/items/MLB123" -> json(item("MLB123", "active", "null", "42"));
            default -> json("""
                    {"amount":12.10,"currency_id":"BRL"}
                    """);
        });
        var page = (Result.Page) unknownStock.fetchPage(request(Optional.empty(), HOSTS));
        assertThat(((Item.Offer) page.items().getFirst()).observation().availability())
                .isEqualTo(Observation.Availability.UNKNOWN);
    }

    @Test
    void mapsProviderFailuresToTheCollectorPolicy() throws Exception {
        Path token = Files.writeString(temp.resolve("token"), "TEST-credential");
        var fetch = request(Optional.empty(), HOSTS);
        assertThat(response(token, 403, null).fetchPage(fetch)).isInstanceOf(Result.AccessDenied.class);
        assertThat(response(token, 401, null).fetchPage(fetch)).isInstanceOf(Result.AccessDenied.class);
        assertThat(response(token, 503, null).fetchPage(fetch)).isEqualTo(new Result.Unavailable(true));
        assertThat(response(token, 302, null).fetchPage(fetch)).isInstanceOf(Result.InvalidResponse.class);
        assertThat(response(token, 429, "12").fetchPage(fetch))
                .isEqualTo(new Result.RateLimited(Optional.of(Duration.ofSeconds(12))));
        assertThat(response(token, 429, "Thu, 1 Jan 2026 00:00:25 GMT").fetchPage(fetch))
                .isEqualTo(new Result.RateLimited(Optional.of(Duration.ofSeconds(25))));
        var removedListing = adapter(token, List.of("MLB123", "MLB456"), (request, deadline) ->
                request.uri().getPath().equals("/users/me") ? json(ACCOUNT)
                        : new Response(404, Optional.empty(), new byte[0]));
        var page = (Result.Page) removedListing.fetchPage(fetch);
        assertThat(page.items()).containsExactly(new Item.Invalid("MLB123"));
        assertThat(page.nextCursor()).isPresent();
    }

    private static String item(String listing, String status, String quantity, String owner) {
        return """
                {"id":"%s","site_id":"MLB","seller_id":%s,"status":"%s","available_quantity":%s,
                "permalink":"https://produto.mercadolivre.com.br/MLB-%s-exemplo?tracking=value"}
                """.formatted(listing, owner, status, quantity, listing.substring(3));
    }

    private static MercadoLivreAdapter response(Path token, int status, String retryAfter) {
        return adapter(token, List.of("MLB123"), (request, deadline) ->
                new Response(status, Optional.ofNullable(retryAfter), new byte[0]));
    }

    private static MercadoLivreAdapter adapter(Path token, List<String> ids, MercadoLivreAdapter.Transport transport) {
        return new MercadoLivreAdapter("42", ids, token, CLOCK, transport);
    }

    private static FetchRequest request(Optional<String> cursor, Set<String> allowedHosts) {
        return new FetchRequest(cursor, 2, Duration.ofSeconds(10), allowedHosts);
    }

    private static Response json(String json) {
        return new Response(200, Optional.empty(), json.getBytes(StandardCharsets.UTF_8));
    }
}
