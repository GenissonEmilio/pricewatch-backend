package com.pricewatch.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "APP_ENV=test", "DATABASE_URL=jdbc:postgresql://localhost:5432/pricewatch_test",
        "server.address=127.0.0.1", "spring.config.import="
})
class PrivateFlowHttpTest {
    private final JsonMapper json = JsonMapper.builder().build();

    @LocalServerPort
    private int port;
    @Autowired
    private JdbcTemplate db;
    @Autowired
    private Clock clock;

    @Test
    void accountCaptureAndMonitoringFollowTheHttpContractOnPostgres() throws Exception {
        String suffix = UUID.randomUUID().toString();
        String adminEmail = "admin-" + suffix + "@example.test";
        String customerEmail = "customer-" + suffix + "@example.test";
        String otherEmail = "other-" + suffix + "@example.test";
        String passphrase = UUID.randomUUID().toString();
        UUID variant = UUID.randomUUID();
        UUID offer = UUID.randomUUID();
        seedOffer(suffix, variant, offer);

        try (var client = HttpClient.newHttpClient()) {
            register(client, customerEmail, passphrase);
            register(client, adminEmail, passphrase);
            register(client, otherEmail, passphrase);
            db.update("UPDATE users SET role = 'admin' WHERE email = ?", adminEmail);
            var customer = login(client, customerEmail, passphrase);
            String customerToken = customer.path("accessToken").asString();
            String adminToken = login(client, adminEmail, passphrase).path("accessToken").asString();
            String otherToken = login(client, otherEmail, passphrase).path("accessToken").asString();
            assertThat(send(client, "GET", "/alerts", null, null, null).statusCode()).isEqualTo(401);
            assertThat(data(send(client, "GET", "/users/me", customerToken, null, null), 200)
                    .path("email").asString()).isEqualTo(customerEmail);

            var input = Map.of("productId", variant, "targetPriceCents", 1000);
            String alertId = data(send(client, "POST", "/alerts", customerToken, input, null), 201)
                    .path("id").asString();
            assertThat(send(client, "POST", "/alerts", customerToken, input, null).statusCode()).isEqualTo(409);
            assertThat(send(client, "PATCH", "/alerts/" + alertId, otherToken, Map.of("status", "paused"), null)
                    .statusCode()).isEqualTo(404);
            data(send(client, "PATCH", "/alerts/" + alertId, customerToken, Map.of("status", "paused"), null), 200);
            data(send(client, "PATCH", "/alerts/" + alertId, customerToken, Map.of("status", "active"), null), 200);

            String observedAt = clock.instant().minusSeconds(15).truncatedTo(ChronoUnit.SECONDS).toString();
            var capture = Map.of("reason", "Observação de teste", "observation", Map.of(
                    "priceCents", 999, "currency", "BRL", "shipping", Map.of("status", "unknown"),
                    "availability", "in_stock", "sourceUrl", "https://example.test/item",
                    "observedAt", observedAt, "fetchedAt", observedAt, "observedAtBasis", "fetched"));
            String capturePath = "/admin/offers/" + offer + "/price-snapshots";
            assertThat(send(client, "POST", capturePath, customerToken, capture, suffix).statusCode())
                    .isEqualTo(403);
            JsonNode created = data(send(client, "POST", capturePath, adminToken, capture, suffix), 201);
            JsonNode replayed = data(send(client, "POST", capturePath, adminToken, capture, suffix), 200);
            assertThat(replayed.path("id").asString()).isEqualTo(created.path("id").asString()).isNotEmpty();
            assertThat(send(client, "POST", capturePath, adminToken, Map.of(
                    "reason", "Motivo diferente", "observation", capture.get("observation")), suffix)
                    .statusCode()).isEqualTo(409);

            var inbox = data(send(client, "GET", "/notifications?read=false", customerToken, null, null), 200);
            assertThat(inbox.size()).isEqualTo(1);
            assertThat(inbox.get(0).path("priceCents").asInt()).isEqualTo(999);
            assertThat(inbox.get(0).path("alertId").asString()).isEqualTo(alertId);
            String readPath = "/notifications/" + inbox.get(0).path("id").asString() + "/read";
            assertThat(send(client, "PATCH", readPath, otherToken, null, null).statusCode()).isEqualTo(404);
            String firstRead = data(send(client, "PATCH", readPath, customerToken, null, null), 200)
                    .path("readAt").asString();
            assertThat(data(send(client, "PATCH", readPath, customerToken, null, null), 200)
                    .path("readAt").asString()).isNotEmpty().isEqualTo(firstRead);
            assertThat(send(client, "DELETE", "/alerts/" + alertId, customerToken, null, null).statusCode())
                    .isEqualTo(204);
            assertThat(data(send(client, "GET", "/notifications", customerToken, null, null), 200).size())
                    .isEqualTo(1);
            assertThat(data(send(client, "GET", "/products/" + variant + "/price-history", null, null, null), 200)
                    .size()).isEqualTo(1);

            var refresh = Map.of("refreshToken", customer.path("refreshToken").asString());
            var replacement = data(send(client, "POST", "/auth/refresh", null, refresh, null), 200);
            assertThat(send(client, "POST", "/auth/logout", null,
                    Map.of("refreshToken", replacement.path("refreshToken").asString()), null).statusCode())
                    .isEqualTo(204);
            assertThat(send(client, "POST", "/auth/refresh", null,
                    Map.of("refreshToken", replacement.path("refreshToken").asString()), null).statusCode())
                    .isEqualTo(401);
        } finally {
            db.update("DELETE FROM users WHERE email IN (?, ?, ?)", customerEmail, adminEmail, otherEmail);
            removeOffer(variant, offer);
        }
    }

    private void removeOffer(UUID product, UUID offer) {
        UUID source = db.queryForObject("SELECT source_id FROM offers WHERE id = ?", UUID.class, offer);
        UUID category = db.queryForObject("SELECT category_id FROM products WHERE id = ?", UUID.class, product);
        db.update("UPDATE offers SET latest_snapshot_id = NULL WHERE id = ?", offer);
        db.update("DELETE FROM price_snapshots WHERE offer_id = ?", offer);
        db.update("DELETE FROM offers WHERE id = ?", offer);
        db.update("DELETE FROM sellers WHERE source_id = ?", source);
        db.update("DELETE FROM sources WHERE id = ?", source);
        db.update("DELETE FROM products WHERE id = ?", product);
        db.update("DELETE FROM categories WHERE id = ?", category);
    }

    private void seedOffer(String suffix, UUID product, UUID offer) {
        UUID category = UUID.randomUUID();
        UUID source = UUID.randomUUID();
        UUID seller = UUID.randomUUID();
        db.update("INSERT INTO categories VALUES (?, ?, now(), now())", category, "Teste " + suffix);
        db.update("""
                INSERT INTO products (id, category_id, name, equivalence_key, status, created_at, updated_at)
                VALUES (?, ?, 'Variante HTTP', encode(sha256(convert_to(?, 'UTF8')), 'hex'), 'published', now(), now())
                """, product, category, suffix);
        db.update("""
                INSERT INTO sources (id, code, name, enabled, validity_seconds, allowed_hosts, created_at, updated_at)
                VALUES (?, ?, 'Fonte de teste HTTP', true, 3600, ARRAY['example.test'], now(), now())
                """, source, "test-" + suffix);
        db.update("INSERT INTO sellers VALUES (?, ?, 'seller', 'Loja HTTP', now(), now())", seller, source);
        db.update("""
                INSERT INTO offers (id, source_id, listing_external_id, seller_external_id, seller_id, product_id,
                    mapping_status, created_at, updated_at)
                VALUES (?, ?, 'listing', 'seller', ?, ?, 'approved', now(), now())
                """, offer, source, seller, product);
    }

    private void register(HttpClient client, String email, String passphrase) throws Exception {
        data(send(client, "POST", "/auth/register", null,
                Map.of("name", "Conta de integração", "email", email, "password", passphrase), null), 201);
    }

    private JsonNode login(HttpClient client, String email, String passphrase) throws Exception {
        return data(send(client, "POST", "/auth/login", null,
                Map.of("email", email, "password", passphrase), null), 200);
    }

    private JsonNode data(HttpResponse<String> response, int expected) {
        assertThat(response.statusCode()).as("%s %s", response.request().method(), response.uri().getPath())
                .isEqualTo(expected);
        return json.readTree(response.body()).path("data");
    }

    private HttpResponse<String> send(HttpClient client, String method, String path, String token,
            Object input, String idempotencyKey) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path))
                .timeout(Duration.ofSeconds(10));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        if (idempotencyKey != null) {
            request.header("Idempotency-Key", idempotencyKey);
        }
        if (input != null) {
            request.header("Content-Type", "application/json");
        }
        return client.send(request.method(method, input == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(input))).build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
