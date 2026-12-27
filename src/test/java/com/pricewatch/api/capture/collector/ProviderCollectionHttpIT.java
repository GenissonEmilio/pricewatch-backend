package com.pricewatch.api.capture.collector;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * BE-024 e BE-033: adaptador real, agendador, PostgreSQL e API contra um servidor HTTP controlado com respostas
 * sanitizadas. É uma simulação do provedor: não comprova acesso ao Mercado Livre.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "APP_ENV=test", "DATABASE_URL=jdbc:postgresql://localhost:5432/pricewatch_test",
        "server.address=127.0.0.1", "spring.config.import="
})
class ProviderCollectionHttpIT {
    private static final String OK_PRICE = "{\"amount\":189.90,\"currency_id\":\"BRL\"}";
    private static final CollectorSettings.Source LIMITS = new CollectorSettings.Source(Duration.ofHours(1),
            Duration.ofSeconds(5), Duration.ofMillis(600), Duration.ofMillis(1), Duration.ofMillis(1),
            Duration.ofMillis(5), 5, 5, 2);

    private final UUID category = UUID.randomUUID();
    private final UUID product = UUID.randomUUID();
    private final UUID source = UUID.randomUUID();
    private final UUID seller = UUID.randomUUID();
    private final UUID offer = UUID.randomUUID();
    private final JsonMapper json = JsonMapper.builder().build();
    private final AtomicReference<Reply> price = new AtomicReference<>(new Reply(200, OK_PRICE));
    private final AtomicInteger requests = new AtomicInteger();
    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

    @TempDir Path temp;
    @Autowired CollectorScheduler scheduler;
    @Autowired JdbcTemplate db;
    @LocalServerPort int port;
    private HttpServer provider;

    private record Reply(int status, String body) {}

    @BeforeEach
    void startProviderAndMapOneListing() throws IOException {
        provider = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        provider.createContext("/", exchange -> {
            requests.incrementAndGet();
            String path = exchange.getRequestURI().getPath();
            Reply reply = path.equals("/users/me") ? new Reply(200, "{\"id\":42,\"nickname\":\"LOJA_TESTE\"}")
                    : path.endsWith("/sale_price") ? price.get() : new Reply(200, item(path.substring(7)));
            if (reply.status() == 429) {
                exchange.getResponseHeaders().set("Retry-After", "7200");
            }
            if (reply.status() == 0) {
                return; // Sem resposta: o cliente precisa desistir pelo próprio limite de tempo.
            }
            byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(reply.status(), body.length == 0 ? -1 : body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        provider.start();

        // A suíte compartilha o banco: a fonte precisa do código do adaptador e some no fim de cada teste.
        db.update("INSERT INTO categories VALUES (?, ?, now(), now())", category, source.toString());
        db.update("""
                INSERT INTO products (id, category_id, name, variant_attributes, equivalence_key, status, created_at,
                    updated_at) VALUES (?, ?, 'Telefone', '{"storage":"128 GB"}', ?, 'published', now(), now())
                """, product, category, CollectedItem.digest(source.toString()));
        db.update("""
                INSERT INTO sources (id, code, name, enabled, validity_seconds, allowed_hosts, created_at, updated_at)
                VALUES (?, 'mercado-livre', 'Mercado Livre', true, 3600,
                        ARRAY['api.mercadolibre.com', 'produto.mercadolivre.com.br'], now(), now())
                """, source);
        db.update("INSERT INTO sellers VALUES (?, ?, '42', 'LOJA_TESTE', now(), now())", seller, source);
        db.update("""
                INSERT INTO offers (id, source_id, listing_external_id, seller_external_id, seller_id, product_id,
                    mapping_status, created_at, updated_at) VALUES (?, ?, 'MLB123', '42', ?, ?, 'approved', now(), now())
                """, offer, source, seller, product);
    }

    @AfterEach
    void stopProviderAndRemoveRows() {
        provider.stop(0);
        http.close();
        db.update("UPDATE offers SET latest_snapshot_id = NULL WHERE source_id = ?", source);
        db.update("DELETE FROM price_snapshots WHERE source_id = ?", source);
        db.update("DELETE FROM offer_mapping_events WHERE offer_id IN (SELECT id FROM offers WHERE source_id = ?)", source);
        db.update("DELETE FROM offers WHERE source_id = ?", source);
        db.update("DELETE FROM sellers WHERE source_id = ?", source);
        db.update("DELETE FROM collector_leases WHERE source_id = ?", source);
        db.update("DELETE FROM collector_runs WHERE source_id = ?", source);
        db.update("DELETE FROM sources WHERE id = ?", source);
        db.update("DELETE FROM products WHERE id = ?", product);
        db.update("DELETE FROM categories WHERE id = ?", category);
    }

    @Test
    void collectedPriceReachesTheApiWithOriginValidityAndHistory() throws Exception {
        assertThat(offers().size()).isZero();

        collect("MLB123");

        JsonNode found = offers().get(0);
        assertThat(found.path("latest").path("priceCents").asInt()).isEqualTo(18990);
        assertThat(found.path("latest").path("currency").asString()).isEqualTo("BRL");
        assertThat(found.path("latest").path("sourceUrl").asString())
                .isEqualTo("https://produto.mercadolivre.com.br/MLB-123-telefone");
        assertThat(found.path("latest").path("shipping").path("status").asString()).isEqualTo("unknown");
        assertThat(found.path("source").path("code").asString()).isEqualTo("mercado-livre");
        assertThat(found.path("freshness").asString()).isEqualTo("fresh");
        assertThat(found.path("eligible").asBoolean()).isTrue();
        assertThat(found.path("collection").path("status").asString()).isEqualTo("ok");
        assertThat(found.path("collection").path("lastSuccessAt").asString()).isNotEmpty();
        assertThat(get("/products/" + product).path("data").path("lowestEligiblePrice").path("priceCents").asInt())
                .isEqualTo(18990);
        assertThat(history()).isEqualTo(1);

        price.set(new Reply(200, "{\"amount\":150,\"currency_id\":\"BRL\"}"));
        collect("MLB123");
        assertThat(offers().size()).isEqualTo(1);
        assertThat(offers().get(0).path("latest").path("priceCents").asInt()).isEqualTo(15000);
        assertThat(history()).isEqualTo(2);
    }

    @ParameterizedTest
    @CsvSource(textBlock = """
            401, '',                                      suspended, access_denied
            403, '',                                      suspended, access_denied
            429, '',                                      failed,    transient
            503, '',                                      failed,    transient
            0,   '',                                      failed,    transient
            200, '',                                      failed,    invalid_response
            200, '[]',                                    failed,    invalid_response
            200, '{"amount":0,"currency_id":"BRL"}',      ok,
            200, '{"amount":-10,"currency_id":"BRL"}',    ok,
            200, '{"amount":35,"currency_id":"USD"}',     ok,
            """)
    void failuresKeepTheLastPriceWithItsOriginalDateAndAnExplicitState(int status, String body, String collection,
            String category) throws Exception {
        collect("MLB123");
        JsonNode before = offers().get(0);

        price.set(new Reply(status, body));
        collect("MLB123");

        JsonNode after = offers().get(0);
        assertThat(after.path("latest")).isEqualTo(before.path("latest"));
        assertThat(after.path("validUntil")).isEqualTo(before.path("validUntil"));
        assertThat(after.path("collection").path("status").asString()).isEqualTo(collection);
        assertThat(history()).isEqualTo(1);
        assertThat(db.queryForObject("SELECT failure_category FROM collector_runs WHERE source_id = ? "
                + "ORDER BY started_at DESC LIMIT 1", String.class, source)).isEqualTo(category);
        if (collection.equals("ok")) {
            assertThat(db.queryForObject("SELECT items_invalid FROM collector_runs WHERE source_id = ? "
                    + "ORDER BY started_at DESC LIMIT 1", Integer.class, source)).isEqualTo(1);
        }

        // Sem nova captura, o último preço vence e sai da comparação, mas continua visível com a data dele.
        db.update("UPDATE price_snapshots SET observed_at = observed_at - interval '2 hours', "
                + "fetched_at = fetched_at - interval '2 hours', valid_until = valid_until - interval '2 hours' "
                + "WHERE source_id = ?", source);
        JsonNode expired = offers().get(0);
        assertThat(expired.path("freshness").asString()).isEqualTo("expired");
        assertThat(expired.path("eligible").asBoolean()).isFalse();
        assertThat(expired.path("latest").path("priceCents").asInt()).isEqualTo(18990);
        assertThat(get("/products/" + product).path("data").path("lowestEligiblePrice").isNull()).isTrue();
    }

    @Test
    void aSuspendedSourceIsNotCalledAgainAndResumesAfterTheOperatorReleasesIt() throws Exception {
        price.set(new Reply(403, ""));
        collect("MLB123");
        int denied = requests.get();
        collect("MLB123");
        assertThat(requests).hasValue(denied);

        db.update("UPDATE collector_leases SET suspended_at = NULL WHERE source_id = ?", source);
        price.set(new Reply(200, OK_PRICE));
        collect("MLB123");
        assertThat(offers().get(0).path("collection").path("status").asString()).isEqualTo("ok");
    }

    @Test
    void anUnknownListingWaitsForReviewOnceAndNeverReachesTheCatalog() throws Exception {
        collect("MLB123", "MLB456");
        collect("MLB123", "MLB456");

        var pending = db.queryForMap("SELECT * FROM offers WHERE source_id = ? AND listing_external_id = 'MLB456'", source);
        assertThat(pending).containsEntry("mapping_status", "pending_review").containsEntry("product_id", null)
                .containsEntry("listing_model", "A15").containsEntry("seller_id", seller);
        assertThat(json.readTree(pending.get("listing_attributes").toString()))
                .isEqualTo(json.readTree("{\"storage\":\"128 GB\",\"condition\":\"usado\"}"));
        assertThat(db.queryForObject("SELECT count(*) FROM price_snapshots WHERE offer_id = ?", Integer.class,
                pending.get("id"))).isZero();
        assertThat(db.queryForObject("SELECT count(*) FROM offer_mapping_events WHERE offer_id = ?", Integer.class,
                pending.get("id"))).isEqualTo(1);
        assertThat(offers().size()).isEqualTo(1);

        // Rejeitado, o anúncio não volta para a fila na coleta seguinte.
        db.update("UPDATE offers SET mapping_status = 'rejected' WHERE id = ?", pending.get("id"));
        collect("MLB123", "MLB456");
        assertThat(db.queryForObject("SELECT mapping_status FROM offers WHERE id = ?", String.class, pending.get("id")))
                .isEqualTo("rejected");
    }

    private void collect(String... listings) throws IOException {
        Path token = Files.writeString(temp.resolve("token"), "TEST-credential");
        var real = MercadoLivreAdapter.httpTransport(http);
        MercadoLivreAdapter.Transport local = (request, deadline) -> {
            URI target = request.uri();
            assertThat(target.getHost()).isEqualTo("api.mercadolibre.com");
            String address = "http://127.0.0.1:" + provider.getAddress().getPort() + target.getRawPath()
                    + (target.getRawQuery() == null ? "" : "?" + target.getRawQuery());
            return real.send(HttpRequest.newBuilder(request, (name, value) -> true).uri(URI.create(address)).build(),
                    deadline);
        };
        db.update("UPDATE collector_leases SET next_attempt_at = '-infinity' WHERE source_id = ?", source);
        scheduler.collect(new MercadoLivreAdapter("42", List.of(listings), token, Clock.systemUTC(), local), LIMITS);
    }

    private static String item(String listing) {
        return """
                {"id":"%s","site_id":"MLB","seller_id":42,"status":"active","available_quantity":3,"condition":"used",
                 "permalink":"https://produto.mercadolivre.com.br/MLB-%s-telefone",
                 "attributes":[{"id":"MODEL","value_name":"A15"},{"id":"INTERNAL_MEMORY","value_name":"128 GB"},
                               {"id":"GTIN","value_name":null}]}
                """.formatted(listing, listing.substring(3));
    }

    private JsonNode offers() throws Exception {
        return get("/products/" + product + "/offers").path("data");
    }

    private int history() throws Exception {
        return get("/products/" + product + "/price-history").path("meta").path("total").asInt();
    }

    private JsonNode get(String path) throws Exception {
        var response = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path))
                .timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readTree(response.body());
    }
}
