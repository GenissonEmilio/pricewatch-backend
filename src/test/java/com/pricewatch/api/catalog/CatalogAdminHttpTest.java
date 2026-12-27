package com.pricewatch.api.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "APP_ENV=test", "DATABASE_URL=jdbc:postgresql://localhost:5432/pricewatch_test",
        "server.address=127.0.0.1", "spring.config.import=",
        // Contexto próprio: os cadastros daqui não consomem o limite de tentativas dos outros testes HTTP.
        "spring.application.name=pricewatch-catalogo-admin"
})
class CatalogAdminHttpTest {
    private static final String GTIN = "7891234567895";

    private final JsonMapper json = JsonMapper.builder().build();
    private final HttpClient http = HttpClient.newHttpClient();
    private final String suffix = UUID.randomUUID().toString().replace("-", "");
    private final String email = suffix + "@example.test";
    private final String source = "adm-" + suffix;
    private String token;

    @Autowired
    private JdbcTemplate db;
    @LocalServerPort
    private int port;

    @BeforeEach
    void signInAsAdmin() throws Exception {
        db.update("""
                INSERT INTO sources (code, name, enabled, validity_seconds, allowed_hosts, created_at, updated_at)
                VALUES (?, 'Fonte administrativa', false, 3600, ARRAY['loja.example'], now(), now())
                """, source);
        var account = Map.of("name", "Admin", "email", email, "password", "Senha-exclusiva-de-teste-123");
        token = null;
        send("POST", "/auth/register", account, 201);
        db.update("UPDATE users SET role = 'admin' WHERE email = ?", email);
        token = login();
    }

    @AfterEach
    void removeRows() {
        String offers = "(SELECT o.id FROM offers o JOIN sources s ON s.id = o.source_id WHERE s.code = '" + source + "')";
        db.update("UPDATE offers SET latest_snapshot_id = NULL WHERE id IN " + offers);
        db.update("DELETE FROM price_snapshots WHERE offer_id IN " + offers);
        db.update("DELETE FROM offer_mapping_events WHERE offer_id IN " + offers);
        db.update("DELETE FROM offers WHERE id IN " + offers);
        db.update("DELETE FROM sellers WHERE source_id = (SELECT id FROM sources WHERE code = ?)", source);
        db.update("DELETE FROM sources WHERE code = ?", source);
        db.update("DELETE FROM products WHERE category_id IN (SELECT id FROM categories WHERE name LIKE ?)", "%" + suffix);
        db.update("DELETE FROM categories WHERE name LIKE ?", "%" + suffix);
        db.update("DELETE FROM users WHERE email = ?", email);
        http.close();
    }

    @Test
    void onlyAdministratorsReachTheMaintenanceRoutes() throws Exception {
        String admin = token;
        token = null;
        send("GET", "/admin/offers", null, 401);
        token = admin;
        db.update("UPDATE users SET role = 'consumer' WHERE email = ?", email);
        token = login();
        send("GET", "/admin/products", null, 403);
        send("POST", "/admin/categories", Map.of("name", "X" + suffix, "requiredAttributes", List.of()), 403);
        send("PUT", "/admin/offers/" + UUID.randomUUID() + "/mapping",
                Map.of("status", "rejected", "reason", "Teste"), 403);
    }

    @Test
    void variantsWithDifferentStorageConditionOrKitAreDistinctAndRequiredAttributesAreEnforced() throws Exception {
        String category = category("storage", "condition");
        assertThat(error("POST", "/admin/categories",
                Map.of("name", "CELULARES " + suffix, "requiredAttributes", List.of()), 409))
                .isEqualTo("CATEGORY_ALREADY_EXISTS");

        var ids = List.of(
                product(category, Map.of("storage", "128 GB", "condition", "novo"), null, 201),
                product(category, Map.of("storage", "256 GB", "condition", "novo"), null, 201),
                product(category, Map.of("storage", "128 GB", "condition", "usado"), null, 201),
                product(category, Map.of("storage", "128 GB", "condition", "novo", "kit", "com capa"), null, 201));
        assertThat(ids.stream().map(node -> node.path("data").path("id").asString())).doesNotHaveDuplicates();

        assertThat(product(category, Map.of("storage", "128  gb", "condition", "Novo"), null, 409)
                .path("error").path("code").asString()).isEqualTo("PRODUCT_ALREADY_EXISTS");
        product(category, Map.of("storage", "512 GB"), null, 400);
        product(category, Map.of("storage", "512 GB", "condition", "novo"), "123", 400);

        String id = ids.getFirst().path("data").path("id").asString();
        send("GET", "/products/" + id, null, 200);
        assertThat(send("PATCH", "/admin/products/" + id, Map.of("status", "retired"), 200)
                .path("data").path("status").asString()).isEqualTo("retired");
        send("GET", "/products/" + id, null, 404);
        send("PATCH", "/admin/products/" + id, Map.of("variantAttributes", Map.of("storage", "1 TB")), 400);
        send("PATCH", "/admin/products/" + id, Map.of(), 400);
        send("PATCH", "/admin/products/" + UUID.randomUUID(), Map.of("name", "Outro"), 404);
    }

    @Test
    void uncertainListingsWaitForReviewAndRemappingKeepsTheHistory() throws Exception {
        String category = category("storage");
        String small = product(category, Map.of("storage", "128 GB"), GTIN, 201).path("data").path("id").asString();
        String large = product(category, Map.of("storage", "256 GB"), null, 201).path("data").path("id").asString();
        String seller = seller("loja-1");
        assertThat(error("POST", "/admin/sellers",
                Map.of("sourceCode", source, "externalId", "loja-1", "name", "Repetida"), 409))
                .isEqualTo("SELLER_ALREADY_EXISTS");

        // Mesmo título não vincula nada: o anúncio nasce pendente e só o GTIN compatível gera sugestão.
        JsonNode pending = send("POST", "/admin/offers", listing("L1", seller, GTIN, "128GB"), 201).path("data");
        assertThat(pending.path("mappingStatus").asString()).isEqualTo("pending_review");
        assertThat(pending.path("productId").isNull()).isTrue();
        assertThat(pending.path("suggestedProductId").asString()).isEqualTo(small);
        assertThat(error("POST", "/admin/offers", listing("L1", seller, null, "128 GB"), 409))
                .isEqualTo("OFFER_ALREADY_EXISTS");
        JsonNode divergent = send("POST", "/admin/offers", listing("L2", seller, GTIN, "256 GB"), 201).path("data");
        assertThat(divergent.path("suggestedProductId").isNull()).isTrue();
        var used = new HashMap<>(listing("L3", seller, GTIN, "128 GB"));
        used.put("variantAttributes", Map.of("storage", "128 GB", "condition", "usado"));
        assertThat(send("POST", "/admin/offers", used, 201).path("data").path("suggestedProductId").isNull()).isTrue();

        String offer = pending.path("id").asString();
        send("POST", "/admin/offers/" + offer + "/price-snapshots", snapshot(), 404);
        String mapping = "/admin/offers/" + offer + "/mapping";
        send("PUT", mapping, Map.of("status", "approved", "reason", "Sem variante"), 400);
        send("PUT", mapping, Map.of("status", "rejected", "productId", small, "reason", "Variante sobrando"), 400);
        assertThat(error("PUT", mapping, approve(large), 409)).isEqualTo("OFFER_MAPPING_CONFLICT");

        assertThat(send("PUT", mapping, approve(small), 200).path("data").path("productId").asString())
                .isEqualTo(small);
        send("PUT", mapping, approve(small), 200);
        send("POST", "/admin/offers/" + offer + "/price-snapshots", snapshot(), 201);
        assertThat(send("GET", "/products/" + small, null, 200).path("data").path("lowestEligiblePrice")
                .path("offerId").asString()).isEqualTo(offer);

        var accepted = new HashMap<>(approve(large));
        accepted.put("acceptDivergence", true);
        send("PUT", mapping, accepted, 200);
        assertThat(total("/products/" + small + "/price-history")).isEqualTo(1);
        assertThat(total("/products/" + large + "/price-history")).isZero();
        assertThat(total("/products/" + small + "/offers")).isZero();
        assertThat(total("/products/" + large + "/offers")).isEqualTo(1);

        send("PUT", mapping, Map.of("status", "rejected", "reason", "Anúncio de kit"), 200);
        assertThat(total("/products/" + large + "/offers")).isZero();
        assertThat(total("/products/" + small + "/price-history")).isEqualTo(1);
        assertThat(db.queryForList("""
                SELECT coalesce(from_status, '-') || '>' || to_status FROM offer_mapping_events
                WHERE offer_id = ?::uuid ORDER BY created_at, id
                """, String.class, offer)).containsExactlyInAnyOrder("->pending_review", "pending_review>approved",
                "approved>approved", "approved>rejected");
    }

    @Test
    void theSameListingWithALaterSellerIdentityIsNotCountedTwice() throws Exception {
        String category = category("storage");
        String product = product(category, Map.of("storage", "128 GB"), null, 201).path("data").path("id").asString();
        String anonymous = send("POST", "/admin/sellers", Map.of("sourceCode", source, "name", "Loja"), 201)
                .path("data").path("id").asString();
        String first = send("POST", "/admin/offers", listing("L9", anonymous, null, "128 GB"), 201)
                .path("data").path("id").asString();
        assertThat(error("POST", "/admin/offers", listing("L10", anonymous, null, "128 GB"), 409))
                .isEqualTo("OFFER_ALREADY_EXISTS");
        String later = send("POST", "/admin/offers", listing("L9", seller("loja-9"), null, "128 GB"), 201)
                .path("data").path("id").asString();

        send("PUT", "/admin/offers/" + first + "/mapping", approve(product), 200);
        assertThat(error("PUT", "/admin/offers/" + later + "/mapping", approve(product), 409))
                .isEqualTo("OFFER_MAPPING_CONFLICT");
        send("PUT", "/admin/offers/" + first + "/mapping", Map.of("status", "rejected", "reason", "Loja identificada"), 200);
        send("PUT", "/admin/offers/" + later + "/mapping", approve(product), 200);
    }

    private String category(String... required) throws Exception {
        return send("POST", "/admin/categories",
                Map.of("name", "Celulares " + suffix, "requiredAttributes", List.of(required)), 201)
                .path("data").path("id").asString();
    }

    private JsonNode product(String category, Map<String, String> attributes, String gtin, int status) throws Exception {
        var input = new HashMap<String, Object>(Map.of("categoryId", category, "name", "Mesmo título", "brand", "Marca",
                "model", "A15", "variantAttributes", attributes, "status", "published"));
        if (gtin != null) {
            input.put("gtin", gtin);
        }
        return send("POST", "/admin/products", input, status);
    }

    private String seller(String externalId) throws Exception {
        return send("POST", "/admin/sellers",
                Map.of("sourceCode", source, "externalId", externalId, "name", "Loja"), 201)
                .path("data").path("id").asString();
    }

    private Map<String, Object> listing(String id, String seller, String gtin, String storage) {
        var input = new HashMap<String, Object>(Map.of("sourceCode", source, "listingExternalId", id,
                "sellerId", seller, "variantAttributes", Map.of("storage", storage)));
        if (gtin != null) {
            input.put("gtin", gtin);
        }
        return input;
    }

    private static Map<String, Object> approve(String product) {
        return Map.of("status", "approved", "productId", product, "reason", "Conferido na página do anúncio");
    }

    private static Map<String, Object> snapshot() {
        String at = Instant.now().minusSeconds(10).truncatedTo(ChronoUnit.SECONDS).toString();
        return Map.of("reason", "Teste", "observation", Map.of("priceCents", 1000, "currency", "BRL",
                "shipping", Map.of("status", "unknown"), "availability", "in_stock",
                "sourceUrl", "https://loja.example/item", "observedAt", at, "fetchedAt", at,
                "observedAtBasis", "fetched"));
    }

    private int total(String path) throws Exception {
        return send("GET", path, null, 200).path("meta").path("total").asInt();
    }

    private String error(String method, String path, Object body, int status) throws Exception {
        return send(method, path, body, status).path("error").path("code").asString();
    }

    private String login() throws Exception {
        token = null;
        return send("POST", "/auth/login", Map.of("email", email, "password", "Senha-exclusiva-de-teste-123"), 200)
                .path("data").path("accessToken").asString();
    }

    private JsonNode send(String method, String path, Object body, int status) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path))
                .timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json")
                .header("Idempotency-Key", "teste-1");
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        HttpResponse<String> response = http.send(request.method(method, body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("%s %s %s", method, path, response.body()).isEqualTo(status);
        return json.readTree(response.body());
    }
}
