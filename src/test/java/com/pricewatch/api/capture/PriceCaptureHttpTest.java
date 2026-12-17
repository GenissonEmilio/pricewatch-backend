package com.pricewatch.api.capture;

import static com.pricewatch.api.capture.PriceCaptureService.CollectorOutcome.CONFLICT;
import static com.pricewatch.api.capture.PriceCaptureService.CollectorOutcome.CREATED;
import static com.pricewatch.api.capture.PriceCaptureService.CollectorOutcome.INVALID_MAPPING;
import static com.pricewatch.api.capture.PriceCaptureService.CollectorOutcome.LEASE_LOST;
import static com.pricewatch.api.capture.PriceCaptureService.CollectorOutcome.REPLAYED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pricewatch.api.catalog.Observation;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "APP_ENV=test", "DATABASE_URL=jdbc:postgresql://localhost:5432/pricewatch_test",
        "server.address=127.0.0.1", "spring.config.import="
})
class PriceCaptureHttpTest {
    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
    private static final String PASSWORD = "Senha-exclusiva-de-teste-123";
    private static final String URL = "https://loja.example/celular";

    private final UUID product = UUID.randomUUID();
    private final UUID category = UUID.randomUUID();
    private final UUID source = UUID.randomUUID();
    private final UUID seller = UUID.randomUUID();
    private final UUID offer = UUID.randomUUID();
    private final UUID admin = UUID.randomUUID();
    private final UUID owner = UUID.randomUUID();
    private final UUID run = UUID.randomUUID();
    private final String prefix = "cap-" + source.toString().replace("-", "");
    private final String email = prefix + "@example.test";
    private final JsonMapper json = JsonMapper.builder().build();

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PriceCaptureService captures;
    @LocalServerPort
    private int port;

    @TestConfiguration
    static class FixedClock {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }

    @BeforeEach
    void insertMappedOffer() {
        jdbc.update("INSERT INTO categories VALUES (?, ?, now(), now())", category, prefix);
        jdbc.update("""
                INSERT INTO products (id, category_id, name, equivalence_key, status, created_at, updated_at)
                VALUES (?, ?, 'Variante', ?, 'published', now(), now())
                """, product, category, source.toString().replace("-", "") + "0".repeat(32));
        jdbc.update("""
                INSERT INTO sources (id, code, name, enabled, validity_seconds, allowed_hosts, created_at, updated_at)
                VALUES (?, ?, 'Fonte cadastrada', true, 3600, ARRAY['loja.example'], now(), now())
                """, source, prefix);
        jdbc.update("INSERT INTO sellers VALUES (?, ?, 'loja', 'Loja cadastrada', now(), now())", seller, source);
        jdbc.update("""
                INSERT INTO offers (id, source_id, listing_external_id, seller_external_id, seller_id,
                    product_id, mapping_status, created_at, updated_at)
                VALUES (?, ?, 'anuncio', 'loja', ?, ?, 'approved', now(), now())
                """, offer, source, seller, product);
    }

    @AfterEach
    void removeFixture() {
        jdbc.update("DELETE FROM notifications WHERE product_id = ?", product);
        jdbc.update("DELETE FROM alerts WHERE product_id = ?", product);
        jdbc.update("UPDATE offers SET latest_snapshot_id = NULL WHERE source_id = ?", source);
        jdbc.update("DELETE FROM price_snapshots WHERE source_id = ?", source);
        jdbc.update("DELETE FROM offers WHERE source_id = ?", source);
        jdbc.update("DELETE FROM sellers WHERE source_id = ?", source);
        jdbc.update("DELETE FROM collector_runs WHERE source_id = ?", source);
        jdbc.update("DELETE FROM sources WHERE id = ?", source);
        jdbc.update("DELETE FROM products WHERE id = ?", product);
        jdbc.update("DELETE FROM categories WHERE id = ?", category);
        jdbc.update("DELETE FROM users WHERE id = ? OR email = ?", admin, email);
    }

    @Test
    void adminEndpointPersistsProvenanceAndRequiresRoleAndValidIdempotentInput() throws Exception {
        try (var http = HttpClient.newHttpClient()) {
            String body = snapshotBody(URL);
            String path = "/admin/offers/" + offer + "/price-snapshots";
            assertThat(post(http, path, null, "support-1", body).statusCode()).isEqualTo(401);

            var registered = post(http, "/auth/register", null, null,
                    """
                    {"name":"Admin de suporte","email":"%s","password":"%s"}
                    """.formatted(email, PASSWORD));
            assertThat(registered.statusCode()).isEqualTo(201);
            UUID user = UUID.fromString(data(registered).path("id").asText());
            assertThat(post(http, path, login(http), "support-1", body).statusCode()).isEqualTo(403);
            jdbc.update("UPDATE users SET role = 'admin' WHERE id = ?", user);
            String token = login(http);

            var created = post(http, path, token, "support-1", body);
            assertThat(created.statusCode()).isEqualTo(201);
            UUID snapshot = UUID.fromString(data(created).path("id").asText());
            assertThat(data(created).path("seller").path("name").asText()).isEqualTo("Loja cadastrada");
            assertThat(data(created).path("source").path("code").asText()).isEqualTo(prefix);
            assertThat(data(created).path("observation").path("shipping").path("totalCents").asInt()).isEqualTo(1000);
            assertThat(jdbc.queryForObject("SELECT admin_user_id FROM price_snapshots WHERE id = ?", UUID.class,
                    snapshot)).isEqualTo(user);

            jdbc.update("UPDATE sellers SET name = 'Novo nome' WHERE id = ?", seller);
            var replay = post(http, path, token, "support-1", body);
            assertThat(replay.statusCode()).isEqualTo(200);
            assertThat(data(replay)).isEqualTo(data(created));
            var conflict = post(http, path, token, "support-1", body.replace("Atendimento de suporte", "Outro motivo"));
            assertThat(conflict.statusCode()).isEqualTo(409);
            assertThat(json.readTree(conflict.body()).path("error").path("code").asText())
                    .isEqualTo("IDEMPOTENCY_CONFLICT");

            assertThat(post(http, path, token, "bad:key", snapshotBody("https://loja.example.evil.test/preco"))
                    .statusCode()).isEqualTo(400);
            assertThat(post(http, path, token, "bad:key", body.replace("\"totalCents\":1000", "\"totalCents\":999"))
                    .statusCode()).isEqualTo(400);
            assertThat(post(http, path, token, "bad:key", body.replace("\"currency\":\"BRL\",", ""))
                    .statusCode()).isEqualTo(400);
            assertThat(post(http, path, token, "bad:key", body.replace("11:55:00Z", "12:05:00Z"))
                    .statusCode()).isEqualTo(400);
            assertThat(post(http, path, token, null, body).statusCode()).isEqualTo(400);
            assertThat(post(http, "/admin/offers/" + UUID.randomUUID() + "/price-snapshots", token, "support-1", body)
                    .statusCode()).isEqualTo(404);
            assertThat(snapshotCount()).isEqualTo(1);
        }
    }

    @Test
    void collectorReplaysStableProviderObservationKeepsHistoryAndFencesExpiredLease() {
        jdbc.update("""
                INSERT INTO collector_leases VALUES (?, ?, 1, now() - interval '1 minute', now(),
                    now() + interval '1 minute')
                """, source, owner);
        jdbc.update("""
                INSERT INTO collector_runs (id, source_id, fencing_token, started_at, status)
                VALUES (?, ?, 1, now(), 'running')
                """, run, source);
        var current = price(1000, NOW.minusSeconds(60));
        assertThat(collect(1, product, "page-a", "fact-a", current)).isEqualTo(CREATED);
        UUID currentId = latest();

        assertThat(collect(1, product, "page-b", "fact-a", price(1000, NOW.minusSeconds(30))))
                .isEqualTo(REPLAYED);
        assertThat(collect(1, product, "page-c", "fact-a", price(900, NOW.minusSeconds(30))))
                .isEqualTo(CONFLICT);
        assertThat(collect(1, product, "page-a", "different-fact", current)).isEqualTo(CONFLICT);
        assertThat(collect(1, product, "page-old", "fact-old", price(600, NOW.minusSeconds(500))))
                .isEqualTo(CREATED);
        assertThat(latest()).isEqualTo(currentId);
        assertThat(jdbc.queryForObject("SELECT seller_name FROM price_snapshots WHERE id = ?", String.class,
                currentId)).isEqualTo("Loja informada pela fonte");
        assertThat(jdbc.queryForObject("SELECT collector_run_id FROM price_snapshots WHERE id = ?", UUID.class,
                currentId)).isEqualTo(run);

        jdbc.update("UPDATE offers SET mapping_status = 'pending_review' WHERE id = ?", offer);
        assertThat(collect(1, product, "page-pending", null, current)).isEqualTo(INVALID_MAPPING);
        jdbc.update("UPDATE offers SET mapping_status = 'approved' WHERE id = ?", offer);
        assertThat(collect(2, product, "page-fenced", null, current)).isEqualTo(LEASE_LOST);
        jdbc.update("UPDATE collector_leases SET expires_at = now() - interval '1 second' WHERE source_id = ?", source);
        assertThat(collect(1, product, "page-expired", null, current)).isEqualTo(LEASE_LOST);
        assertThat(snapshotCount()).isEqualTo(2);
    }

    @Test
    void concurrentReplaysAndAnOlderCaptureProduceExactlyOneNotification() throws Exception {
        addAlert();
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        Callable<PriceCaptureService.AdminOutcome> insert = () -> {
            ready.countDown();
            if (!start.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Os dois envios concorrentes devem iniciar juntos.");
            }
            return captures.captureAdmin(admin, offer, "same-key", "Mesmo motivo", price(1000, NOW.minusSeconds(60)));
        };

        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(insert);
            var second = workers.submit(insert);
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            var a = first.get(15, TimeUnit.SECONDS);
            var b = second.get(15, TimeUnit.SECONDS);
            assertThat(a.snapshot().id()).isEqualTo(b.snapshot().id()).isEqualTo(latest());
            assertThat(List.of(a.created(), b.created())).containsExactlyInAnyOrder(true, false);
        }

        assertThat(jdbc.queryForObject("SELECT armed FROM alerts WHERE product_id = ?", Boolean.class, product))
                .isFalse();
        jdbc.update("UPDATE alerts SET armed = true, last_triggered_at = NULL WHERE product_id = ?", product);
        UUID current = latest();
        assertThat(captures.captureAdmin(admin, offer, "historical", "Importação tardia",
                price(900, NOW.minusSeconds(120))).created()).isTrue();
        assertThat(latest()).isEqualTo(current);
        assertThat(snapshotCount()).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT trigger_snapshot_id FROM notifications WHERE product_id = ?",
                UUID.class, product)).containsExactly(current);
        assertThat(jdbc.queryForObject("SELECT armed FROM alerts WHERE product_id = ?", Boolean.class, product))
                .isTrue();
    }

    @Test
    void notificationDatabaseFailureRollsBackSnapshotPointerAndAlertState() {
        addAlert();
        String constraint = "capture_test_" + product.toString().replace("-", "");
        jdbc.execute("ALTER TABLE notifications ADD CONSTRAINT " + constraint
                + " CHECK (product_id <> '" + product + "'::uuid) NOT VALID");
        try {
            assertThatThrownBy(() -> captures.captureAdmin(admin, offer, "rollback", "Teste de rollback",
                    price(1000, NOW.minusSeconds(60))))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThat(snapshotCount()).isZero();
            assertThat(latest()).isNull();
            assertThat(jdbc.queryForObject("SELECT armed FROM alerts WHERE product_id = ?", Boolean.class, product))
                    .isTrue();
            assertThat(jdbc.queryForList("SELECT id FROM notifications WHERE product_id = ?", UUID.class, product))
                    .isEmpty();
        } finally {
            jdbc.execute("ALTER TABLE notifications DROP CONSTRAINT " + constraint);
        }
    }

    private void addAlert() {
        jdbc.update("INSERT INTO users VALUES (?, 'Admin', ?, 'test', 'admin', now(), now())", admin, email);
        jdbc.update("""
                INSERT INTO alerts (user_id, product_id, target_price_cents, status, armed, created_at, updated_at)
                VALUES (?, ?, 1200, 'active', true, now(), now())
                """, admin, product);
    }

    private int snapshotCount() {
        return jdbc.queryForObject("SELECT count(*) FROM price_snapshots WHERE offer_id = ?", Integer.class, offer);
    }

    private UUID latest() {
        return jdbc.queryForObject("SELECT latest_snapshot_id FROM offers WHERE id = ?", UUID.class, offer);
    }

    private PriceCaptureService.CollectorOutcome collect(long token, UUID mappedProduct, String key, String providerId,
            Observation observation) {
        return captures.captureCollector(source, owner, token, run, mappedProduct, offer, key, providerId,
                "Loja informada pela fonte", observation);
    }

    private static Observation price(int cents, Instant time) {
        return new Observation(OptionalInt.of(cents), Optional.of("BRL"), new Observation.Shipping.Unknown(),
                Observation.Availability.IN_STOCK, URI.create(URL), time, Observation.TimeBasis.FETCHED, time);
    }

    private String login(HttpClient http) throws Exception {
        var response = post(http, "/auth/login", null, null,
                "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, PASSWORD));
        assertThat(response.statusCode()).isEqualTo(200);
        return data(response).path("accessToken").asText();
    }

    private JsonNode data(HttpResponse<String> response) {
        return json.readTree(response.body()).path("data");
    }

    private HttpResponse<String> post(HttpClient http, String path, String token, String key, String body)
            throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path))
                .timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json");
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return http.send(request.POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static String snapshotBody(String url) {
        return """
                {"reason":"Atendimento de suporte","observation":{"priceCents":1000,"currency":"BRL",
                  "shipping":{"status":"quoted","amountCents":0,"totalCents":1000,"deliveryScope":"Fortaleza"},
                  "availability":"in_stock","sourceUrl":"%s","observedAt":"2026-06-01T11:55:00Z",
                  "observedAtBasis":"fetched","fetchedAt":"2026-06-01T11:55:00Z"}}
                """.formatted(url);
    }
}
