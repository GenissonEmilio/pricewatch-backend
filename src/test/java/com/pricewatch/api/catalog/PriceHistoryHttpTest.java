package com.pricewatch.api.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** GET /products/{id}/price-history por HTTP contra PostgreSQL real, com relógio fixo. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "APP_ENV=test", "DATABASE_URL=jdbc:postgresql://localhost:5432/pricewatch_test",
        "server.address=127.0.0.1", "spring.config.import="
})
class PriceHistoryHttpTest {
    static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
    private static final Duration DAY = Duration.ofDays(1);

    private final String prefix = "%08x".formatted(ThreadLocalRandom.current().nextInt());
    private final UUID category = id(0x200, 1);
    private final UUID tracked = id(0x400, 1);
    private final UUID other = id(0x400, 2);
    private final UUID draft = id(0x400, 3);
    private final UUID withoutCaptures = id(0x400, 4);
    private final UUID source = id(0x500, 1);
    private final UUID storeOne = id(0x600, 1);
    private final UUID storeTwo = id(0x600, 2);
    private final UUID offerA = id(0x700, 1);
    private final UUID offerB = id(0x700, 2);
    private final UUID offerOther = id(0x700, 3);
    private final UUID offerDraft = id(0x700, 4);

    // Capturas da variante acompanhada. O sufixo do ID define o desempate quando o instante é o mesmo.
    private final UUID a1 = id(0x800, 1);
    private final UUID a2 = id(0x800, 2);
    private final UUID a3 = id(0x800, 3);
    private final UUID a4 = id(0x800, 4);
    private final UUID a5 = id(0x800, 5);
    private final UUID b1 = id(0x800, 6);
    private final UUID b2 = id(0x800, 7);
    private final UUID b3 = id(0x800, 8);
    private final UUID b4 = id(0x800, 9);
    private final UUID future = id(0x800, 10);
    private final UUID remapped = id(0x800, 11);
    private final UUID ofOther = id(0x800, 12);
    private final UUID ofDraft = id(0x800, 13);

    @Autowired
    private JdbcTemplate jdbc;
    @LocalServerPort
    private int port;
    private final JsonMapper json = JsonMapper.builder().build();

    @TestConfiguration
    static class FixedClock {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }

    @BeforeAll
    void insertHistory() {
        jdbc.update("INSERT INTO categories VALUES (?, ?, now(), now())", category, "Histórico " + prefix);
        jdbc.update("INSERT INTO sources (id, code, name, validity_seconds, created_at, updated_at) "
                + "VALUES (?, ?, 'Fonte do histórico', 3600, now(), now())", source, "hist-" + prefix);
        jdbc.update("INSERT INTO sellers VALUES (?, ?, 'um', 'Loja Um', now(), now()), "
                + "(?, ?, 'dois', 'Loja Dois', now(), now())", storeOne, source, storeTwo, source);
        product(tracked, "published");
        product(other, "published");
        product(draft, "draft");
        product(withoutCaptures, "published");
        offer(offerA, storeOne, tracked, "um");
        offer(offerB, storeTwo, tracked, "dois");
        // Oferta que já pertenceu à variante acompanhada e hoje está mapeada para outra.
        offer(offerOther, storeOne, other, "um");
        offer(offerDraft, storeOne, draft, "um");

        // Janela de 30 dias: a1, b1 (mesmo instante), remapped, a2, a3 e a4 (exatamente no limite).
        snapshot(a1, offerA, tracked, storeOne, "Loja Um", 1000, "BRL", "in_stock", NOW.minus(Duration.ofHours(1)));
        snapshot(b1, offerB, tracked, storeTwo, "Loja Dois", null, null, "unknown", NOW.minus(Duration.ofHours(1)));
        snapshot(remapped, offerOther, tracked, storeOne, "Loja Um", 990, "BRL", "in_stock", NOW.minus(DAY.multipliedBy(2)));
        // A loja foi renomeada depois; o histórico mostra o nome registrado na captura.
        snapshot(a2, offerA, tracked, storeOne, "Loja Um Antiga", 1100, "BRL", "in_stock", NOW.minus(DAY.multipliedBy(10)));
        snapshot(a3, offerA, tracked, storeOne, "Loja Um", 1200, "BRL", "in_stock",
                NOW.minus(DAY.multipliedBy(30)).plus(Duration.ofHours(1)));
        snapshot(a4, offerA, tracked, storeOne, "Loja Um", 1300, "BRL", "in_stock", NOW.minus(DAY.multipliedBy(30)));
        // Só em 60 e 90 dias.
        snapshot(a5, offerA, tracked, storeOne, "Loja Um", 1400, "BRL", "in_stock",
                NOW.minus(DAY.multipliedBy(30)).minusSeconds(1));
        snapshot(b2, offerB, tracked, storeTwo, "Loja Dois", 500, "USD", "in_stock", NOW.minus(DAY.multipliedBy(45)));
        // Só em 90 dias; b4 fica fora de todas as janelas e future depois de agora.
        snapshot(b3, offerB, tracked, storeTwo, "Loja Dois", 1500, "BRL", "out_of_stock", NOW.minus(DAY.multipliedBy(89)));
        snapshot(b4, offerB, tracked, storeTwo, "Loja Dois", 1600, "BRL", "in_stock", NOW.minus(DAY.multipliedBy(91)));
        snapshot(future, offerA, tracked, storeOne, "Loja Um", 1700, "BRL", "in_stock", NOW.plus(Duration.ofHours(1)));
        // Capturas de outras variantes nunca aparecem.
        snapshot(ofOther, offerOther, other, storeOne, "Loja Um", 800, "BRL", "in_stock", NOW.minus(DAY));
        snapshot(ofDraft, offerDraft, draft, storeOne, "Loja Um", 700, "BRL", "in_stock", NOW.minus(DAY));
    }

    @AfterAll
    void removeHistory() {
        jdbc.update("DELETE FROM price_snapshots WHERE source_id = ?", source);
        jdbc.update("DELETE FROM offers WHERE source_id = ?", source);
        jdbc.update("DELETE FROM sellers WHERE source_id = ?", source);
        jdbc.update("DELETE FROM sources WHERE id = ?", source);
        jdbc.update("DELETE FROM products WHERE category_id = ?", category);
        jdbc.update("DELETE FROM categories WHERE id = ?", category);
    }

    @Test
    void defaultWindowIsThirtyDaysInclusiveOrderedByObservedAtThenIdDescending() throws Exception {
        JsonNode body = history(tracked, "").body();

        assertThat(ids(body)).containsExactly(b1, a1, remapped, a2, a3, a4);
        assertThat(body.path("meta").toString()).isEqualTo("{\"page\":1,\"pageSize\":20,\"total\":6}");
    }

    @Test
    void sixtyAndNinetyDaysWidenTheWindowWithoutPointsAfterNow() throws Exception {
        assertThat(ids(history(tracked, "?days=60").body())).containsExactly(b1, a1, remapped, a2, a3, a4, a5, b2);
        assertThat(ids(history(tracked, "?days=90").body()))
                .containsExactly(b1, a1, remapped, a2, a3, a4, a5, b2, b3)
                .doesNotContain(b4, future, ofOther);
    }

    @Test
    void eachPointCarriesItsOfferStoreAndTheRecordedObservation() throws Exception {
        JsonNode data = history(tracked, "?days=60").body().path("data");

        JsonNode withoutPrice = data.get(0);
        assertThat(fieldNames(withoutPrice)).containsExactly("id", "offerId", "seller", "source", "observation");
        assertThat(withoutPrice.path("offerId").asString()).isEqualTo(offerB.toString());
        assertThat(withoutPrice.path("seller").toString())
                .isEqualTo("{\"id\":\"" + storeTwo + "\",\"name\":\"Loja Dois\"}");
        assertThat(withoutPrice.path("source").toString())
                .isEqualTo("{\"code\":\"hist-" + prefix + "\",\"name\":\"Fonte do histórico\"}");
        // Captura sem preço não vira zero.
        assertThat(withoutPrice.path("observation").path("priceCents").isNull()).isTrue();
        assertThat(withoutPrice.path("observation").path("currency").isNull()).isTrue();
        assertThat(withoutPrice.path("observation").path("observedAt").asString()).isEqualTo("2026-06-01T11:00:00Z");

        JsonNode renamed = data.get(3);
        assertThat(renamed.path("seller").path("name").asString()).isEqualTo("Loja Um Antiga");
        JsonNode dollars = data.get(7).path("observation");
        assertThat(dollars.path("priceCents").asInt()).isEqualTo(500);
        assertThat(dollars.path("currency").asString()).isEqualTo("USD");
        assertThat(data.get(5).path("observation").path("observedAt").asString()).isEqualTo("2026-05-02T12:00:00Z");
    }

    @Test
    void offerFilterSeparatesTheSeries() throws Exception {
        assertThat(ids(history(tracked, "?days=90&offerId=" + offerB).body())).containsExactly(b1, b2, b3);
        assertThat(ids(history(tracked, "?offerId=" + offerA).body())).containsExactly(a1, a2, a3, a4);
        // Pontos da oferta enquanto pertencia à variante continuam no histórico dela.
        assertThat(ids(history(tracked, "?offerId=" + offerOther).body())).containsExactly(remapped);
        JsonNode foreign = history(tracked, "?offerId=" + UUID.randomUUID()).body();
        assertThat(foreign.toString()).isEqualTo("{\"data\":[],\"meta\":{\"page\":1,\"pageSize\":20,\"total\":0}}");
    }

    @Test
    void paginatesWithAStableOrder() throws Exception {
        assertThat(ids(history(tracked, "?pageSize=4").body())).containsExactly(b1, a1, remapped, a2);
        assertThat(ids(history(tracked, "?pageSize=4&page=2").body())).containsExactly(a3, a4);
        JsonNode beyond = history(tracked, "?pageSize=4&page=3").body();
        assertThat(beyond.toString()).isEqualTo("{\"data\":[],\"meta\":{\"page\":3,\"pageSize\":4,\"total\":6}}");
    }

    @Test
    void productWithoutCapturesIsEmptyAndUnknownOrUnpublishedIsNotFound() throws Exception {
        Response empty = history(withoutCaptures, "?days=90");
        assertThat(empty.status()).isEqualTo(200);
        assertThat(empty.body().toString()).isEqualTo("{\"data\":[],\"meta\":{\"page\":1,\"pageSize\":20,\"total\":0}}");

        for (UUID missing : List.of(draft, UUID.randomUUID())) {
            Response response = history(missing, "");
            assertThat(response.status()).isEqualTo(404);
            assertThat(response.body().path("error").path("code").asString()).isEqualTo("NOT_FOUND");
        }
    }

    @Test
    void invalidParametersAreRejected() throws Exception {
        for (String query : List.of("?days=45", "?days=0", "?days=", "?days=30.0", "?days=-30")) {
            Response response = history(tracked, query);
            assertThat(response.status()).as(query).isEqualTo(400);
            assertThat(response.body().path("error").path("code").asString()).as(query).isEqualTo("VALIDATION_ERROR");
        }
        assertThat(fields(history(tracked, "?days=45"))).containsExactly("days");
        for (String query : List.of("?offerId=nao-e-uuid", "?pageSize=51", "?page=0")) {
            assertThat(history(tracked, query).status()).as(query).isEqualTo(400);
        }
        assertThat(history(tracked, "").status()).isEqualTo(200);
    }

    private void product(UUID id, String status) {
        jdbc.update("""
                INSERT INTO products (id, category_id, name, model, variant_attributes, equivalence_key, status,
                                      created_at, updated_at)
                VALUES (?, ?, ?, 'M', '{}'::jsonb, ?, ?, now(), now())
                """, id, category, "Produto " + id, id.toString().replace("-", "") + "1".repeat(32), status);
    }

    private void offer(UUID id, UUID seller, UUID product, String sellerExternalId) {
        jdbc.update("""
                INSERT INTO offers (id, source_id, listing_external_id, seller_external_id, seller_id, product_id,
                                    mapping_status, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, 'approved', now(), now())
                """, id, source, "H-" + id, sellerExternalId, seller, product);
    }

    private void snapshot(UUID id, UUID offer, UUID product, UUID seller, String sellerName, Integer priceCents,
                          String currency, String availability, Instant observedAt) {
        jdbc.update("""
                INSERT INTO price_snapshots (id, offer_id, product_id, source_id, seller_id, seller_name, price_cents,
                    currency, shipping_status, availability, source_url, observed_at, observed_at_basis, fetched_at,
                    valid_until, origin, admin_reason, idempotency_key, content_digest)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'unknown', ?, 'https://loja.example/h', ?, 'fetched', ?, ?, 'admin',
                    'teste', ?, repeat('0', 64))
                """, id, offer, product, source, seller, sellerName, priceCents, currency, availability,
                Timestamp.from(observedAt), Timestamp.from(observedAt), Timestamp.from(observedAt.plus(Duration.ofHours(1))),
                "k-" + id);
    }

    private UUID id(int type, int sequence) {
        return UUID.fromString("%s-0000-4000-8000-%06x%06x".formatted(prefix, type, sequence));
    }

    private Response history(UUID product, String query) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(
                "http://127.0.0.1:" + port + "/api/v1/products/" + product + "/price-history" + query))
                .timeout(Duration.ofSeconds(10)).build();
        try (var client = HttpClient.newHttpClient()) {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            return new Response(response.statusCode(), json.readTree(response.body()));
        }
    }

    private record Response(int status, JsonNode body) {}

    private static List<UUID> ids(JsonNode body) {
        List<UUID> ids = new ArrayList<>();
        body.path("data").forEach(point -> ids.add(UUID.fromString(point.path("id").asString())));
        return ids;
    }

    private static List<String> fields(Response response) {
        List<String> fields = new ArrayList<>();
        response.body().path("error").path("fields").forEach(field -> fields.add(field.path("field").asString()));
        return fields;
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.propertyNames().forEach(names::add);
        return names;
    }
}
