package com.pricewatch.api.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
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

/**
 * GET /products por HTTP contra PostgreSQL real. Os dados ficam numa categoria própria da execução,
 * com IDs que compartilham um prefixo aleatório; a ordem entre eles é a do sufixo, como no banco.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "APP_ENV=test", "DATABASE_URL=jdbc:postgresql://localhost:5432/pricewatch_test",
        "server.address=127.0.0.1", "spring.config.import="
})
class ProductCatalogHttpTest {
    static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
    private static final Instant FRESH_UNTIL = NOW.plus(Duration.ofHours(6));
    private static final Instant EXPIRED_AT = NOW;

    private final String prefix = "%08x".formatted(ThreadLocalRandom.current().nextInt());
    private final UUID category = id(0x200, 1);
    private final UUID otherCategory = id(0x200, 2);
    private final UUID productA = id(0x400, 1);
    private final UUID productB = id(0x400, 2);
    private final UUID productC = id(0x400, 3);
    private final UUID draft = id(0x400, 4);
    private final UUID withoutOffers = id(0x400, 5);
    private final UUID onlyExpired = id(0x400, 6);
    private final UUID otherCategoryProduct = id(0x400, 7);
    private final UUID source = id(0x500, 1);
    private final UUID seller = id(0x600, 1);
    private final List<UUID> offers = new ArrayList<>();
    private int offerSequence;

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
    void insertCatalog() {
        jdbc.update("INSERT INTO categories VALUES (?, ?, now(), now()), (?, ?, now(), now())",
                category, "Categoria " + prefix, otherCategory, "Outra " + prefix);
        jdbc.update("INSERT INTO sources (id, code, name, validity_seconds, created_at, updated_at) "
                + "VALUES (?, ?, 'Fonte de teste', 3600, now(), now())", source, "fonte-" + prefix);
        jdbc.update("INSERT INTO sellers VALUES (?, ?, 'loja', 'Loja de teste', now(), now())", seller, source);

        product(productA, category, "Telefône Alfa " + prefix, "published");
        product(productB, category, "Notebook Beta " + prefix, "published");
        product(productC, category, "Cabo_Gama 100% " + prefix, "published");
        product(draft, category, "Rascunho Delta " + prefix, "draft");
        product(withoutOffers, category, "Sem oferta Épsilon " + prefix, "published");
        product(onlyExpired, category, "Expirado Zeta " + prefix, "published");
        product(otherCategoryProduct, otherCategory, "Telefone Eta " + prefix, "published");

        // A: menor elegível 900. Mais baratas, mas fora da comparação: USD, sem estoque, expirada, pendente
        // e uma captura antiga de 100 que já foi substituída pela atual de 1000.
        offer(productA, "approved", snapshot(1000, "BRL", "in_stock", FRESH_UNTIL), snapshot(100, "BRL", "in_stock", FRESH_UNTIL));
        offer(productA, "approved", snapshot(900, "BRL", "in_stock", FRESH_UNTIL));
        offer(productA, "approved", snapshot(500, "USD", "in_stock", FRESH_UNTIL));
        offer(productA, "approved", snapshot(300, "BRL", "out_of_stock", FRESH_UNTIL));
        offer(productA, "approved", snapshot(200, "BRL", "in_stock", EXPIRED_AT));
        offer(productA, "pending_review", snapshot(150, "BRL", "in_stock", FRESH_UNTIL));
        offer(productA, "approved", snapshot(null, null, "unknown", FRESH_UNTIL));
        // B: duas ofertas empatadas em 900; vence o menor ID de oferta. Empata em preço com A.
        offer(productB, "approved", snapshot(900, "BRL", "in_stock", FRESH_UNTIL));
        offer(productB, "approved", snapshot(900, "BRL", "in_stock", FRESH_UNTIL));
        offer(productC, "approved", snapshot(2000, "BRL", "in_stock", FRESH_UNTIL));
        offer(draft, "approved", snapshot(50, "BRL", "in_stock", FRESH_UNTIL));
        offer(onlyExpired, "approved", snapshot(10, "BRL", "in_stock", EXPIRED_AT));
        offer(otherCategoryProduct, "approved", snapshot(700, "BRL", "in_stock", FRESH_UNTIL));
    }

    @AfterAll
    void removeCatalog() {
        jdbc.update("UPDATE offers SET latest_snapshot_id = NULL WHERE source_id = ?", source);
        jdbc.update("DELETE FROM price_snapshots WHERE source_id = ?", source);
        jdbc.update("DELETE FROM offers WHERE source_id = ?", source);
        jdbc.update("DELETE FROM sellers WHERE source_id = ?", source);
        jdbc.update("DELETE FROM sources WHERE id = ?", source);
        jdbc.update("DELETE FROM products WHERE category_id IN (?, ?)", category, otherCategory);
        jdbc.update("DELETE FROM categories WHERE id IN (?, ?)", category, otherCategory);
    }

    @Test
    void ordersByLowestEligiblePriceThenIdWithProductsWithoutPriceLast() throws Exception {
        JsonNode body = get("categoryId=" + category).body();

        assertThat(ids(body)).containsExactly(productA, productB, productC, withoutOffers, onlyExpired);
        assertThat(body.path("meta").toString()).isEqualTo("{\"page\":1,\"pageSize\":20,\"total\":5}");
        assertThat(prices(body)).containsExactly("900", "900", "2000", "null", "null");
    }

    @Test
    void lowestPriceIgnoresIneligibleOffersAndBreaksTiesByOfferId() throws Exception {
        JsonNode products = get("categoryId=" + category).body().path("data");

        JsonNode lowestA = products.get(0).path("lowestEligiblePrice");
        assertThat(lowestA.path("offerId").asString()).isEqualTo(offers.get(1).toString());
        assertThat(lowestA.path("currency").asString()).isEqualTo("BRL");
        assertThat(lowestA.path("observedAt").asString()).isEqualTo("2026-06-01T11:00:00Z");
        assertThat(lowestA.path("validUntil").asString()).isEqualTo("2026-06-01T18:00:00Z");
        assertThat(products.get(1).path("lowestEligiblePrice").path("offerId").asString())
                .isEqualTo(offers.get(7).toString());
    }

    @Test
    void returnsTheContractFieldsWithExplicitNulls() throws Exception {
        JsonNode products = get("categoryId=" + category).body().path("data");

        JsonNode first = products.get(0);
        assertThat(fieldNames(first)).containsExactly(
                "id", "name", "brand", "imageUrl", "categoryId", "variantAttributes", "lowestEligiblePrice");
        assertThat(first.path("brand").isNull()).isTrue();
        assertThat(first.path("imageUrl").isNull()).isTrue();
        assertThat(first.path("variantAttributes").toString()).isEqualTo("{\"color\":\"Preto\",\"storage\":\"128 GB\"}");
        assertThat(fieldNames(first.path("lowestEligiblePrice"))).containsExactly(
                "offerId", "priceCents", "currency", "observedAt", "validUntil");
        assertThat(products.get(3).path("lowestEligiblePrice").isNull()).isTrue();
    }

    @Test
    void priceRangeIsInclusiveAndUsesOnlyTheLowestPrice() throws Exception {
        assertThat(ids(get("categoryId=" + category + "&minPriceCents=900&maxPriceCents=900").body()))
                .containsExactly(productA, productB);
        assertThat(ids(get("categoryId=" + category + "&minPriceCents=901").body())).containsExactly(productC);
        // A tem uma oferta de 1000, mas o menor preço dela é 900: fica fora da faixa.
        assertThat(ids(get("categoryId=" + category + "&minPriceCents=950&maxPriceCents=1100").body())).isEmpty();
        JsonNode below = get("categoryId=" + category + "&maxPriceCents=899").body();
        assertThat(ids(below)).isEmpty();
        assertThat(below.path("meta").path("total").asLong()).isZero();
    }

    @Test
    void paginatesWithAStableOrderAndCountsProductsNotOffers() throws Exception {
        JsonNode first = get("categoryId=" + category + "&pageSize=2").body();
        JsonNode second = get("categoryId=" + category + "&pageSize=2&page=2").body();
        JsonNode third = get("categoryId=" + category + "&pageSize=2&page=3").body();
        JsonNode beyond = get("categoryId=" + category + "&pageSize=2&page=99").body();

        assertThat(ids(first)).containsExactly(productA, productB);
        assertThat(ids(second)).containsExactly(productC, withoutOffers);
        assertThat(ids(third)).containsExactly(onlyExpired);
        assertThat(ids(beyond)).isEmpty();
        assertThat(beyond.path("meta").toString()).isEqualTo("{\"page\":99,\"pageSize\":2,\"total\":5}");
    }

    @Test
    void searchIgnoresCaseAndAccentsAndTreatsWildcardsAsText() throws Exception {
        assertThat(ids(get("q=" + encode("  TELEFONE ")).body())).contains(productA, otherCategoryProduct);
        assertThat(ids(get("categoryId=" + category + "&q=" + encode("épsilon")).body())).containsExactly(withoutOffers);
        assertThat(ids(get("categoryId=" + category + "&q=" + encode("100%")).body())).containsExactly(productC);
        assertThat(ids(get("categoryId=" + category + "&q=" + encode("%")).body())).containsExactly(productC);
        assertThat(ids(get("categoryId=" + category + "&q=" + encode("o_G")).body())).containsExactly(productC);
        assertThat(ids(get("categoryId=" + category + "&q=" + encode("o G")).body())).isEmpty();
        assertThat(ids(get("categoryId=" + category + "&q=" + encode("' OR 1=1 --")).body())).isEmpty();
        assertThat(ids(get("categoryId=" + category + "&q=" + encode("Rascunho")).body())).isEmpty();
    }

    @Test
    void unknownCategoryIsAnEmptyListNotAnError() throws Exception {
        Response response = get("categoryId=" + UUID.randomUUID());

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.body().toString()).isEqualTo("{\"data\":[],\"meta\":{\"page\":1,\"pageSize\":20,\"total\":0}}");
    }

    @Test
    void invalidFiltersReturnTheValidationEnvelope() throws Exception {
        assertValidationError("minPriceCents=2000&maxPriceCents=1000", "minPriceCents");
        assertValidationError("minPriceCents=0", "minPriceCents");
        assertValidationError("q=", "q");
        assertValidationError("q=" + encode("   "), "q");
        assertValidationError("q=" + "x".repeat(121), "q");
        assertValidationError("pageSize=51", "pageSize");
        assertValidationError("page=0", "page");
        // Falha de conversão (UUID inválido, estouro de inteiro): a camada comum (BE-005) responde 400
        // VALIDATION_ERROR, mas identifica o campo como "body" em records ligados por @ModelAttribute.
        for (String query : List.of("categoryId=nao-e-uuid", "maxPriceCents=2147483648", "minPriceCents=1.5")) {
            Response response = get(query);
            assertThat(response.status()).as(query).isEqualTo(400);
            assertThat(response.body().path("error").path("code").asString()).as(query).isEqualTo("VALIDATION_ERROR");
        }
    }

    private void assertValidationError(String query, String field) throws Exception {
        Response response = get(query);
        assertThat(response.status()).as(query).isEqualTo(400);
        assertThat(response.body().path("error").path("code").asString()).as(query).isEqualTo("VALIDATION_ERROR");
        List<String> fields = new ArrayList<>();
        response.body().path("error").path("fields").forEach(error -> fields.add(error.path("field").asString()));
        assertThat(fields).as(query).contains(field);
    }

    private void product(UUID id, UUID categoryId, String name, String status) {
        jdbc.update("""
                INSERT INTO products (id, category_id, name, model, variant_attributes, equivalence_key, status,
                                      created_at, updated_at)
                VALUES (?, ?, ?, 'M', '{"storage": "128 GB", "color": "Preto"}'::jsonb, ?, ?, now(), now())
                """, id, categoryId, name, id.toString().replace("-", "") + "0".repeat(32), status);
    }

    /** Cria a oferta; a primeira captura informada é a mais recente e vira latest_snapshot_id. */
    private void offer(UUID product, String mappingStatus, Snapshot... snapshots) {
        offerSequence++;
        UUID offer = id(0x700, offerSequence);
        offers.add(offer);
        jdbc.update("""
                INSERT INTO offers (id, source_id, listing_external_id, seller_external_id, seller_id, product_id,
                                    mapping_status, created_at, updated_at)
                VALUES (?, ?, ?, 'loja', ?, ?, ?, now(), now())
                """, offer, source, "L-" + offerSequence, seller, product, mappingStatus);
        for (int index = 0; index < snapshots.length; index++) {
            Snapshot snapshot = snapshots[index];
            Instant observedAt = NOW.minus(Duration.ofHours(1 + index));
            UUID snapshotId = id(0x800, offerSequence * 10 + index);
            jdbc.update("""
                    INSERT INTO price_snapshots (id, offer_id, product_id, source_id, seller_id, seller_name,
                        price_cents, currency, shipping_status, availability, source_url, observed_at,
                        observed_at_basis, fetched_at, valid_until, origin, admin_reason, idempotency_key,
                        content_digest)
                    VALUES (?, ?, ?, ?, ?, 'Loja de teste', ?, ?, 'unknown', ?, 'https://loja.example/p', ?,
                        'fetched', ?, ?, 'admin', 'teste', ?, repeat('0', 64))
                    """, snapshotId, offer, product, source, seller, snapshot.priceCents(), snapshot.currency(),
                    snapshot.availability(), java.sql.Timestamp.from(observedAt), java.sql.Timestamp.from(observedAt),
                    java.sql.Timestamp.from(snapshot.validUntil().isAfter(observedAt)
                            ? snapshot.validUntil() : observedAt.plusSeconds(1)),
                    "k-" + snapshotId);
            if (index == 0) {
                jdbc.update("UPDATE offers SET latest_snapshot_id = ? WHERE id = ?", snapshotId, offer);
            }
        }
    }

    private static Snapshot snapshot(Integer priceCents, String currency, String availability, Instant validUntil) {
        return new Snapshot(priceCents, currency, availability, validUntil);
    }

    private record Snapshot(Integer priceCents, String currency, String availability, Instant validUntil) {}

    private UUID id(int type, int sequence) {
        return UUID.fromString("%s-0000-4000-8000-%06x%06x".formatted(prefix, type, sequence));
    }

    private Response get(String query) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/products?" + query))
                .timeout(Duration.ofSeconds(10)).build();
        try (var client = HttpClient.newHttpClient()) {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            return new Response(response.statusCode(), json.readTree(response.body()));
        }
    }

    private record Response(int status, JsonNode body) {}

    private static List<UUID> ids(JsonNode body) {
        List<UUID> ids = new ArrayList<>();
        body.path("data").forEach(product -> ids.add(UUID.fromString(product.path("id").asString())));
        return ids;
    }

    private static List<String> prices(JsonNode body) {
        List<String> prices = new ArrayList<>();
        body.path("data").forEach(product -> prices.add(product.path("lowestEligiblePrice").isNull()
                ? "null" : product.path("lowestEligiblePrice").path("priceCents").asString()));
        return prices;
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.propertyNames().forEach(names::add);
        return names;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
