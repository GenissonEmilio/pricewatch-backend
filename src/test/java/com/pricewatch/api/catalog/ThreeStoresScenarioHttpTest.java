package com.pricewatch.api.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
 * Cenário da BE-020 por HTTP contra PostgreSQL real: duas variantes do mesmo modelo (128 GB e 256 GB)
 * vendidas por três lojas de duas fontes, com histórico de 95 dias. Confere filtros, contagem, menor preço,
 * separação das variantes, ordenação e períodos nas quatro leituras do catálogo.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "APP_ENV=test", "DATABASE_URL=jdbc:postgresql://localhost:5432/pricewatch_test",
        "server.address=127.0.0.1", "spring.config.import="
})
class ThreeStoresScenarioHttpTest {
    static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
    private static final Duration HOUR = Duration.ofHours(1);
    private static final Duration DAY = Duration.ofDays(1);

    private final String prefix = "%08x".formatted(ThreadLocalRandom.current().nextInt());
    private final UUID category = id(0x200, 1);
    private final UUID brand = id(0x300, 1);
    private final UUID phone128 = id(0x400, 1);
    private final UUID phone256 = id(0x400, 2);
    private final UUID headphones = id(0x400, 3);
    private final UUID sourceA = id(0x500, 1);
    private final UUID sourceB = id(0x500, 2);
    private final UUID north = id(0x600, 1);
    private final UUID south = id(0x600, 2);
    private final UUID center = id(0x600, 3);
    private final UUID north128 = id(0x700, 1);
    private final UUID south128 = id(0x700, 2);
    private final UUID center128 = id(0x700, 3);
    private final UUID north256 = id(0x700, 4);
    private final UUID pendingSouth = id(0x700, 5);
    private final UUID dollarCenter256 = id(0x700, 6);

    /** Capturas de 128 GB da Loja Norte, da atual para a mais antiga. */
    private final UUID north128Now = id(0x800, 1);
    private final UUID north128Day10 = id(0x800, 2);
    private final UUID north128Almost30 = id(0x800, 3);
    private final UUID north128Day31 = id(0x800, 4);
    private final UUID north128Day61 = id(0x800, 5);
    private final UUID north128Day95 = id(0x800, 6);
    private final UUID south128Now = id(0x800, 7);
    private final UUID south128Day20 = id(0x800, 8);
    private final UUID center128Now = id(0x800, 9);
    private final UUID center128Day40 = id(0x800, 10);

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private EligiblePriceReader eligiblePrices;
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
    void insertScenario() {
        jdbc.update("INSERT INTO categories VALUES (?, ?, now(), now())", category, "Celulares " + prefix);
        jdbc.update("INSERT INTO brands VALUES (?, ?, ?, now())", brand, "Marca " + prefix, "marca " + prefix);
        variant(phone128, "Alfa A15 128 GB Preto " + prefix, Map.of("storage", "128 GB", "color", "Preto"));
        variant(phone256, "Alfa A15 256 GB Preto " + prefix, Map.of("storage", "256 GB", "color", "Preto"));
        variant(headphones, "Fone Beta " + prefix, Map.of("color", "Branco"));
        jdbc.update("INSERT INTO sources (id, code, name, validity_seconds, created_at, updated_at) VALUES "
                + "(?, ?, 'Fonte A', 21600, now(), now()), (?, ?, 'Fonte B', 21600, now(), now())",
                sourceA, "fonte-a-" + prefix, sourceB, "fonte-b-" + prefix);
        jdbc.update("INSERT INTO sellers VALUES (?, ?, 'norte', 'Loja Norte', now(), now()), "
                + "(?, ?, 'sul', 'Loja Sul', now(), now()), (?, ?, 'centro', 'Loja Centro', now(), now())",
                north, sourceA, south, sourceA, center, sourceB);

        offer(north128, sourceA, north, "norte", phone128, "approved");
        offer(south128, sourceA, south, "sul", phone128, "approved");
        offer(center128, sourceB, center, "centro", phone128, "approved");
        offer(north256, sourceA, north, "norte", phone256, "approved");
        // Anúncio ainda sem variante: o preço baixo não pode aparecer em nenhuma leitura.
        offer(pendingSouth, sourceA, south, "sul", null, "pending_review");
        offer(dollarCenter256, sourceB, center, "centro", phone256, "approved");

        capture(north128, north128Now, 189900, "BRL", null, NOW.minus(HOUR));
        capture(north128, north128Day10, 195900, "BRL", null, NOW.minus(DAY.multipliedBy(10)));
        capture(north128, north128Almost30, 199900, "BRL", null, NOW.minus(DAY.multipliedBy(30)).plus(HOUR));
        capture(north128, north128Day31, 209900, "BRL", null, NOW.minus(DAY.multipliedBy(31)));
        capture(north128, north128Day61, 219900, "BRL", null, NOW.minus(DAY.multipliedBy(61)));
        capture(north128, north128Day95, 229900, "BRL", null, NOW.minus(DAY.multipliedBy(95)));
        capture(south128, south128Now, 184900, "BRL", 5000, NOW.minus(HOUR.multipliedBy(2)));
        capture(south128, south128Day20, 186900, "BRL", null, NOW.minus(DAY.multipliedBy(20)));
        capture(center128, center128Now, 199900, "BRL", null, NOW.minus(HOUR.multipliedBy(3)));
        capture(center128, center128Day40, 205900, "BRL", null, NOW.minus(DAY.multipliedBy(40)));
        capture(north256, id(0x800, 11), 179900, "BRL", null, NOW.minus(HOUR));
        capture(pendingSouth, id(0x800, 12), 99900, "BRL", null, NOW.minus(HOUR));
        capture(dollarCenter256, id(0x800, 13), 150000, "USD", null, NOW.minus(HOUR));
        for (UUID offer : List.of(north128, south128, center128, north256, pendingSouth, dollarCenter256)) {
            pointToNewestCapture(offer);
        }
    }

    @AfterAll
    void removeScenario() {
        jdbc.update("UPDATE offers SET latest_snapshot_id = NULL WHERE source_id IN (?, ?)", sourceA, sourceB);
        jdbc.update("DELETE FROM price_snapshots WHERE source_id IN (?, ?)", sourceA, sourceB);
        jdbc.update("DELETE FROM offers WHERE source_id IN (?, ?)", sourceA, sourceB);
        jdbc.update("DELETE FROM sellers WHERE source_id IN (?, ?)", sourceA, sourceB);
        jdbc.update("DELETE FROM sources WHERE id IN (?, ?)", sourceA, sourceB);
        jdbc.update("DELETE FROM products WHERE category_id = ?", category);
        jdbc.update("DELETE FROM brands WHERE id = ?", brand);
        jdbc.update("DELETE FROM categories WHERE id = ?", category);
    }

    @Test
    void variantsHaveDistinctIdentitiesAndAttributes() throws Exception {
        assertThat(equivalenceKey(phone128)).isNotEqualTo(equivalenceKey(phone256));
        assertThat(get("/products/" + phone128).body().path("data").path("variantAttributes").toString())
                .isEqualTo("{\"color\":\"Preto\",\"storage\":\"128 GB\"}");
        assertThat(get("/products/" + phone256).body().path("data").path("variantAttributes").toString())
                .isEqualTo("{\"color\":\"Preto\",\"storage\":\"256 GB\"}");
    }

    @Test
    void lowestPriceComesFromTheThreeStoresOfTheSameVariantOnly() throws Exception {
        // 128 GB: Norte 1899,00, Sul 1849,00 e Centro 1999,00. O 256 GB a 1799,00, o pendente a 999,00 e o
        // dólar a 1500,00 são de outras variantes ou inelegíveis e não podem baixar o preço do 128 GB.
        assertLowest(phone128, south128, 184900);
        assertLowest(phone256, north256, 179900);
        assertThat(get("/products/" + headphones).body().path("data").path("lowestEligiblePrice").isNull()).isTrue();
    }

    @Test
    void listingCountsVariantsNotOffersAndOrdersByLowestPrice() throws Exception {
        JsonNode body = get("/products?categoryId=" + category).body();

        assertThat(ids(body)).containsExactly(phone256, phone128, headphones);
        assertThat(body.path("meta").path("total").asLong()).isEqualTo(3);
        assertThat(ids(get("/products?categoryId=" + category + "&pageSize=1&page=2").body())).containsExactly(phone128);
    }

    @Test
    void priceFiltersAreInclusiveAndUseEachVariantsLowestPrice() throws Exception {
        assertThat(search("minPriceCents=184900&maxPriceCents=184900")).containsExactly(phone128);
        assertThat(search("maxPriceCents=184899")).containsExactly(phone256);
        assertThat(search("minPriceCents=179900&maxPriceCents=184900")).containsExactly(phone256, phone128);
        // O 128 GB tem ofertas de 1899,00 e 1999,00, mas o menor preço dele é 1849,00.
        assertThat(search("minPriceCents=185000")).isEmpty();
        // Com filtro de preço, a variante sem oferta elegível fica fora.
        assertThat(search("minPriceCents=1")).containsExactly(phone256, phone128);
    }

    @Test
    void textSearchSeparatesTheVariants() throws Exception {
        assertThat(search("q=" + encode("alfa a15"))).containsExactly(phone256, phone128);
        assertThat(search("q=" + encode("ALFA A15 128"))).containsExactly(phone128);
        assertThat(search("q=" + encode("256 gb"))).containsExactly(phone256);
        assertThat(search("q=" + encode("fone"))).containsExactly(headphones);
    }

    @Test
    void offersShowTheThreeStoresOfTheVariant() throws Exception {
        JsonNode offers = get("/products/" + phone128 + "/offers").body();

        assertThat(ids(offers)).containsExactly(south128, north128, center128);
        assertThat(offers.path("meta").path("total").asLong()).isEqualTo(3);
        assertThat(texts(offers, "seller", "name")).containsExactly("Loja Sul", "Loja Norte", "Loja Centro");
        assertThat(texts(offers, "source", "code"))
                .containsExactly("fonte-a-" + prefix, "fonte-a-" + prefix, "fonte-b-" + prefix);
        assertThat(offers.path("data").get(0).path("latest").path("shipping").path("totalCents").asInt())
                .isEqualTo(189900);

        JsonNode otherVariant = get("/products/" + phone256 + "/offers").body();
        assertThat(ids(otherVariant)).containsExactly(north256, dollarCenter256);
        assertThat(otherVariant.path("data").get(1).path("eligible").asBoolean()).isFalse();
    }

    @Test
    void historyPeriodsKeepOldCapturesOutOfTheShorterWindows() throws Exception {
        List<UUID> last30Days = List.of(north128Now, south128Now, center128Now, north128Day10, south128Day20,
                north128Almost30);

        assertThat(history("")).containsExactlyElementsOf(last30Days).doesNotContain(north128Day31);
        assertThat(history("?days=60")).containsExactly(north128Now, south128Now, center128Now, north128Day10,
                south128Day20, north128Almost30, north128Day31, center128Day40);
        assertThat(history("?days=90")).endsWith(north128Day31, center128Day40, north128Day61)
                .doesNotContain(north128Day95).hasSize(9);
        assertThat(history("?days=90&offerId=" + north128))
                .containsExactly(north128Now, north128Day10, north128Almost30, north128Day31, north128Day61);
        assertThat(history("?offerId=" + south128)).containsExactly(south128Now, south128Day20);

        JsonNode oldest = get("/products/" + phone128 + "/price-history?days=60").body().path("data").get(7);
        assertThat(oldest.path("observation").path("observedAt").asString()).isEqualTo("2026-04-22T12:00:00Z");
        assertThat(oldest.path("seller").path("name").asString()).isEqualTo("Loja Centro");
    }

    @Test
    void historyOfOneVariantNeverShowsCapturesOfTheOther() throws Exception {
        assertThat(get("/products/" + phone256 + "/price-history?days=90").body().path("meta").path("total").asLong())
                .isEqualTo(2);
        assertThat(history("?days=90")).doesNotContain(id(0x800, 11), id(0x800, 12), id(0x800, 13));
    }

    @Test
    void aNewCheaperCaptureMovesTheLowestPriceWithoutChangingTheVariant() throws Exception {
        UUID cheaper = id(0x800, 0xfff);
        try {
            capture(center128, cheaper, 179000, "BRL", null, NOW.minus(Duration.ofMinutes(30)));
            pointToNewestCapture(center128);

            assertLowest(phone128, center128, 179000);
            assertLowest(phone256, north256, 179900);
            assertThat(ids(get("/products?categoryId=" + category).body()))
                    .containsExactly(phone128, phone256, headphones);
            assertThat(history("").getFirst()).isEqualTo(cheaper);
        } finally {
            jdbc.update("UPDATE offers SET latest_snapshot_id = ? WHERE id = ?", center128Now, center128);
            jdbc.update("DELETE FROM price_snapshots WHERE id = ?", cheaper);
        }
    }

    /** Lista, detalhe e o leitor do B1 concordam na oferta e no preço. */
    private void assertLowest(UUID product, UUID offer, int priceCents) throws Exception {
        JsonNode listed = null;
        for (JsonNode item : get("/products?categoryId=" + category).body().path("data")) {
            if (item.path("id").asString().equals(product.toString())) {
                listed = item.path("lowestEligiblePrice");
            }
        }
        JsonNode detail = get("/products/" + product).body().path("data").path("lowestEligiblePrice");
        assertThat(listed).isNotNull();
        assertThat(detail.path("offerId").asString()).isEqualTo(offer.toString());
        assertThat(detail.path("priceCents").asInt()).isEqualTo(priceCents);
        assertThat(listed.toString()).isEqualTo(detail.toString());
        assertThat(eligiblePrices.lowestEligiblePrice(product)).get()
                .extracting(EligiblePrice::offerId, EligiblePrice::priceCents).containsExactly(offer, priceCents);
    }

    private void variant(UUID id, String name, Map<String, String> attributes) {
        VariantIdentity identity = new VariantIdentity(category, Optional.of("Marca " + prefix), Optional.of("A15"),
                VariantAttributes.of(attributes));
        jdbc.update("""
                INSERT INTO products (id, category_id, brand_id, name, model, variant_attributes, equivalence_key,
                                      status, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'A15', ?::jsonb, ?, 'published', now(), now())
                """, id, category, brand, name, json.writeValueAsString(identity.attributes().asMap()),
                identity.equivalenceKey());
    }

    private String equivalenceKey(UUID product) {
        return jdbc.queryForObject("SELECT equivalence_key FROM products WHERE id = ?", String.class, product);
    }

    private void offer(UUID id, UUID source, UUID seller, String sellerExternalId, UUID product, String status) {
        jdbc.update("""
                INSERT INTO offers (id, source_id, listing_external_id, seller_external_id, seller_id, product_id,
                                    mapping_status, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, now(), now())
                """, id, source, "C-" + id, sellerExternalId, seller, product, status);
    }

    /** Grava a captura com a variante e a loja que a oferta tem agora, como faz a captura real. */
    private void capture(UUID offer, UUID id, int priceCents, String currency, Integer shippingCents,
                         Instant observedAt) {
        boolean quoted = shippingCents != null;
        jdbc.update("""
                INSERT INTO price_snapshots (id, offer_id, product_id, source_id, seller_id, seller_name, price_cents,
                    currency, shipping_status, shipping_amount_cents, shipping_delivery_scope, availability,
                    source_url, observed_at, observed_at_basis, fetched_at, valid_until, origin, admin_reason,
                    idempotency_key, content_digest)
                SELECT ?, o.id, o.product_id, o.source_id, o.seller_id, s.name, ?, ?, ?, ?, ?, 'in_stock',
                    'https://loja.example/c', ?, 'fetched', ?, ?, 'admin', 'cenário BE-020', ?, repeat('0', 64)
                FROM offers o JOIN sellers s ON s.id = o.seller_id
                WHERE o.id = ?
                """, id, priceCents, currency, quoted ? "quoted" : "unknown", shippingCents,
                quoted ? "Aracaju - SE" : null, Timestamp.from(observedAt), Timestamp.from(observedAt),
                Timestamp.from(observedAt.plus(Duration.ofHours(6))), "k-" + id, offer);
    }

    private void pointToNewestCapture(UUID offer) {
        jdbc.update("""
                UPDATE offers SET latest_snapshot_id = (
                    SELECT id FROM price_snapshots WHERE offer_id = ?
                    ORDER BY observed_at DESC, fetched_at DESC, id DESC LIMIT 1)
                WHERE id = ?
                """, offer, offer);
    }

    private UUID id(int type, int sequence) {
        return UUID.fromString("%s-0000-4000-8000-%06x%06x".formatted(prefix, type, sequence));
    }

    private List<UUID> search(String query) throws Exception {
        return ids(get("/products?categoryId=" + category + "&" + query).body());
    }

    private List<UUID> history(String query) throws Exception {
        return ids(get("/products/" + phone128 + "/price-history" + query).body());
    }

    private Response get(String path) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path))
                .timeout(Duration.ofSeconds(10)).build();
        try (var client = HttpClient.newHttpClient()) {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as(path).isEqualTo(200);
            return new Response(response.statusCode(), json.readTree(response.body()));
        }
    }

    private record Response(int status, JsonNode body) {}

    private static List<UUID> ids(JsonNode body) {
        List<UUID> ids = new ArrayList<>();
        body.path("data").forEach(item -> ids.add(UUID.fromString(item.path("id").asString())));
        return ids;
    }

    private static List<String> texts(JsonNode body, String object, String field) {
        List<String> values = new ArrayList<>();
        body.path("data").forEach(item -> values.add(item.path(object).path(field).asString()));
        return values;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
