package com.pricewatch.api.health;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "APP_ENV=test", "DATABASE_URL=jdbc:postgresql://localhost:5432/pricewatch_test",
        "CORS_ORIGINS=https://APP.example:443", "server.address=127.0.0.1", "spring.config.import="
})
class HealthHttpTest {
    @LocalServerPort
    private int port;

    private HttpResponse<String> send(String path, String origin, boolean preflight) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(5));
        if (origin != null) {
            request.header("Origin", origin);
        }
        if (preflight) {
            request.method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                    .header("Access-Control-Request-Method", "GET")
                    .header("Access-Control-Request-Headers", "Authorization");
        }
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    @Test
    void healthIsPublicAndFollowsTheFrontendEnvelope() throws Exception {
        var response = send("/api/v1/health", null, false);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type")).get().asString().contains("application/json");
        assertThat(response.body()).isEqualTo("{\"data\":{\"status\":\"ok\"}}");
    }

    @Test
    void readinessChecksTheRealPostgresConnection() throws Exception {
        var response = send("/api/v1/health/ready", null, false);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("{\"data\":{\"status\":\"ready\"}}");
    }

    @Test
    void routesRequireTheVersionPrefix() throws Exception {
        assertThat(send("/health", null, false).statusCode()).isEqualTo(404);
    }

    @Test
    void unimplementedBusinessRouteRemainsUnavailable() throws Exception {
        assertThat(send("/api/v1/notifications", null, false).statusCode()).isEqualTo(404);
    }

    @Test
    void permitsPreflightFromConfiguredWebOrigin() throws Exception {
        var response = send("/api/v1/health", "https://app.example", true);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Access-Control-Allow-Origin")).contains("https://app.example");
        assertThat(response.headers().firstValue("Access-Control-Allow-Credentials")).isEmpty();
    }

    @Test
    void rejectsPreflightFromOtherOrigins() throws Exception {
        var response = send("/api/v1/health", "https://unexpected.example", true);
        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
    }
}
