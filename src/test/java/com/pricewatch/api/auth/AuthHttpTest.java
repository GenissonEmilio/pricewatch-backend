package com.pricewatch.api.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.pricewatch.api.shared.http.DataEnvelope;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "APP_ENV=test", "DATABASE_URL=jdbc:postgresql://localhost:5432/pricewatch_test", "spring.config.import=",
        "CORS_ORIGINS=https://app.example"
})
@Import({AuthHttpTest.TestClockConfiguration.class, AuthHttpTest.AdminProbe.class})
class AuthHttpTest {
    private static final Instant NOW = Instant.parse("2026-09-01T12:00:00Z");
    private static final String PASSWORD = " a-bó-bora-🔒-123 ";
    private static final String EMAIL_PREFIX = "auth-http-";
    private static final String UNKNOWN_REFRESH_TOKEN = "0".repeat(43);

    @LocalServerPort int port;
    @Autowired JsonMapper json;
    @Autowired JdbcClient jdbc;
    @Autowired RegistrationCredentials credentials;
    @Autowired AuthRepository repository;
    @Autowired RefreshTokens refreshTokens;
    @Autowired TestClock clock;
    private HttpClient client;

    @BeforeEach
    void resetClockAndClient() {
        clock.now.set(NOW);
        client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    }

    @AfterEach
    void cleanAccounts() {
        client.close();
        jdbc.sql("DELETE FROM users WHERE email LIKE :prefix").param("prefix", EMAIL_PREFIX + "%").update();
    }

    @Test
    void registerNormalizesEmailAndOnlyExposesPublicAccountFields() throws Exception {
        String email = newEmail();
        var payload = Map.of("name", "  Ana Silva ", "email", " " + email.toUpperCase(java.util.Locale.ROOT) + " ",
                "password", PASSWORD);
        var created = post("/auth/register", payload);
        assertThat(created.statusCode()).isEqualTo(201);
        var user = data(created);
        assertThat(user.propertyNames()).containsExactlyInAnyOrder("id", "name", "email", "role");
        assertThat(user.get("name").asString()).isEqualTo("Ana Silva");
        assertThat(user.get("email").asString()).isEqualTo(email);
        assertThat(user.get("role").asString()).isEqualTo("consumer");
        String passwordHash = jdbc.sql("SELECT password_hash FROM users WHERE email = :email")
                .param("email", email).query(String.class).single();
        assertThat(passwordHash).startsWith("$pbkdf2-sha256$v1$600000$").doesNotContain(PASSWORD);
        assertError(post("/auth/register", payload), 409, "EMAIL_ALREADY_REGISTERED");
        assertError(post("/auth/register", Map.of("name", "Ana Silva", "email", newEmail(),
                "password", PASSWORD, "role", "admin")), 400, "VALIDATION_ERROR");

        var wrongPassword = post("/auth/login", Map.of("email", email, "password", PASSWORD.strip()));
        var absentAccount = post("/auth/login", Map.of("email", newEmail(), "password", PASSWORD));
        assertError(wrongPassword, 401, "INVALID_CREDENTIALS");
        assertThat(absentAccount.statusCode()).isEqualTo(wrongPassword.statusCode());
        assertThat(absentAccount.body()).isEqualTo(wrongPassword.body());
        var session = login(email);
        assertThat(session.get("user")).isEqualTo(user);
        assertThat(session.get("expiresIn").asLong()).isEqualTo(900);
        assertThat(session.get("tokenType").asString()).isEqualTo("Bearer");
        assertThat(session.get("refreshExpiresAt").asString()).isEqualTo(NOW.plus(Duration.ofDays(30)).toString());
    }

    @Test
    void validatesPrivateRoutesRoleAndSessionIdentity() throws Exception {
        var user = seed();
        for (String path : List.of("/users/me", "/alerts", "/notifications", "/devices", "/admin/auth-probe")) {
            var response = get(path, null);
            assertError(response, 401, "UNAUTHORIZED");
            assertThat(response.headers().firstValue("WWW-Authenticate")).contains("Bearer");
        }
        var browserRequest = HttpRequest.newBuilder(request("/users/me", null, "invalid"),
                (name, value) -> true).header("Origin", "https://app.example").build();
        var browserResponse = client.send(browserRequest, HttpResponse.BodyHandlers.ofString());
        assertError(browserResponse, 401, "UNAUTHORIZED");
        assertThat(browserResponse.headers().firstValue("Access-Control-Allow-Origin")).contains("https://app.example");
        assertThat(get("/health", "invalid").statusCode()).isEqualTo(200);
        assertThat(get("/no-such-route", null).statusCode()).isEqualTo(404);

        var consumer = login(user.email());
        assertThat(data(get("/users/me", access(consumer))).get("id").asString()).isEqualTo(user.id().toString());
        assertError(get("/admin/auth-probe", access(consumer)), 403, "FORBIDDEN");
        jdbc.sql("UPDATE users SET role = 'admin' WHERE id = :id").param("id", user.id()).update();

        var admin = login(user.email());
        var probe = data(get("/admin/auth-probe", access(admin)));
        assertThat(probe.get("id").asString()).isEqualTo(user.id().toString());
        assertThat(probe.get("sessionId").asString()).isEqualTo(sessionId(refresh(admin)).toString());

        clock.now.set(NOW.plusSeconds(900));
        assertError(get("/users/me", access(admin)), 401, "UNAUTHORIZED");
    }

    @Test
    void concurrentReuseCommitsFamilyRevocationAndLogoutLeavesOnlyAccessUntilExpiry() throws Exception {
        var user = seed();
        var session = login(user.email());
        var independent = login(user.email());
        String original = refresh(session);
        UUID family = sessionId(original);
        var rotation = request("/auth/refresh", Map.of("refreshToken", original), null);
        var first = client.sendAsync(rotation, HttpResponse.BodyHandlers.ofString());
        var second = client.sendAsync(rotation, HttpResponse.BodyHandlers.ofString());
        var responses = List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));

        assertThat(responses).extracting(HttpResponse::statusCode).containsExactlyInAnyOrder(200, 401);
        assertError(responses.stream().filter(response -> response.statusCode() == 401).findFirst().orElseThrow(),
                401, "INVALID_REFRESH_TOKEN");
        var issued = data(responses.stream().filter(response -> response.statusCode() == 200).findFirst().orElseThrow());
        assertThat(issued.get("refreshExpiresAt")).isEqualTo(session.get("refreshExpiresAt"));
        assertThat(jdbc.sql("SELECT revoke_reason FROM auth_sessions WHERE id = :id")
                .param("id", family).query(String.class).single()).isEqualTo("reuse_detected");
        assertThat(jdbc.sql("""
                SELECT t.token_digest FROM refresh_tokens t JOIN refresh_tokens old ON old.replaced_by_id = t.id
                WHERE old.session_id = :id AND old.consumed_at IS NOT NULL AND t.consumed_at IS NULL
                """).param("id", family).query(String.class).single()).isEqualTo(refreshTokens.digest(refresh(issued)));
        assertError(post("/auth/refresh", Map.of("refreshToken", refresh(issued))), 401, "INVALID_REFRESH_TOKEN");

        var stillActive = data(post("/auth/refresh", Map.of("refreshToken", refresh(independent))));
        assertThat(post("/auth/logout", Map.of("refreshToken", refresh(independent))).statusCode()).isEqualTo(204);
        assertThat(post("/auth/logout", Map.of("refreshToken", refresh(stillActive))).statusCode()).isEqualTo(204);
        assertThat(post("/auth/logout", Map.of("refreshToken", UNKNOWN_REFRESH_TOKEN)).statusCode()).isEqualTo(204);
        assertError(post("/auth/refresh", Map.of("refreshToken", refresh(stillActive))), 401, "INVALID_REFRESH_TOKEN");
        assertThat(get("/users/me", access(stillActive)).statusCode()).isEqualTo(200);
    }

    @Test
    void rejectsRefreshAtAbsoluteExpiryAndValidatesRequestShape() throws Exception {
        var session = login(seed().email());
        clock.now.set(NOW.plus(Duration.ofDays(30)));
        var expired = post("/auth/refresh", Map.of("refreshToken", refresh(session)));
        assertError(expired, 401, "INVALID_REFRESH_TOKEN");
        var unknown = post("/auth/refresh", Map.of("refreshToken", UNKNOWN_REFRESH_TOKEN));
        assertThat(unknown.statusCode()).isEqualTo(401);
        assertThat(unknown.body()).isEqualTo(expired.body());
        assertError(post("/auth/logout", Map.of("refreshToken", "short")), 400, "VALIDATION_ERROR");
    }

    private AuthUser seed() {
        return repository.register(credentials.prepare(new RegistrationInput("Ana Silva", newEmail(), PASSWORD)), NOW)
                .orElseThrow();
    }

    private static String newEmail() {
        return EMAIL_PREFIX + UUID.randomUUID() + "@example.com";
    }

    private JsonNode login(String email) throws Exception {
        var response = post("/auth/login", Map.of("email", email, "password", PASSWORD));
        assertThat(response.statusCode()).isEqualTo(200);
        return data(response);
    }

    private UUID sessionId(String token) {
        return jdbc.sql("SELECT session_id FROM refresh_tokens WHERE token_digest = :digest")
                .param("digest", refreshTokens.digest(token)).query(UUID.class).single();
    }

    private HttpResponse<String> get(String path, String access) throws Exception {
        return client.send(request(path, null, access), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, Map<String, String> body) throws Exception {
        return client.send(request(path, body, null), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest request(String path, Map<String, String> body, String access) {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path))
                .timeout(Duration.ofSeconds(8));
        if (body != null) {
            request.header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        }
        if (access != null) {
            request.header("Authorization", "Bearer " + access);
        }
        return request.build();
    }

    private JsonNode data(HttpResponse<String> response) {
        assertThat(response.statusCode()).isBetween(200, 299);
        return json.readTree(response.body()).get("data");
    }

    private void assertError(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(json.readTree(response.body()).get("error").get("code").asString()).isEqualTo(code);
    }

    private static String access(JsonNode session) {
        return session.get("accessToken").asString();
    }

    private static String refresh(JsonNode session) {
        return session.get("refreshToken").asString();
    }

    @RestController
    static class AdminProbe {
        @GetMapping("/admin/auth-probe")
        DataEnvelope<Map<String, UUID>> probe(@AuthenticationPrincipal UUID id, Authentication authentication) {
            return new DataEnvelope<>(Map.of("id", id, "sessionId", (UUID) authentication.getDetails()));
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestClockConfiguration {
        @Bean
        @Primary
        TestClock authClock() {
            return new TestClock();
        }
    }

    static class TestClock extends Clock {
        final AtomicReference<Instant> now = new AtomicReference<>(NOW);

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(instant(), zone);
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    }
}
