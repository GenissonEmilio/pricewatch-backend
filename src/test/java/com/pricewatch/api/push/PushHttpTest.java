package com.pricewatch.api.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pricewatch.api.push.ExpoPushGateway.Result;
import com.pricewatch.api.push.ExpoPushGateway.Status;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "APP_ENV=test", "DATABASE_URL=jdbc:postgresql://localhost:5432/pricewatch_test",
        "server.address=127.0.0.1", "spring.config.import=",
        "spring.flyway.locations=classpath:db/migration,classpath:db/fixtures",
        "spring.flyway.placeholders.environment=test", "pricewatch.push.enabled=false"
})
class PushHttpTest {
    private static final UUID PRODUCT = UUID.fromString("00000000-0000-4000-8000-000004000001");
    private static final UUID SNAPSHOT = UUID.fromString("00000000-0000-4000-8000-000008000001");
    private static final String PASSWORD = "Senha-de-teste-9071";
    private final HttpClient http = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private final ArrayList<UUID> testUsers = new ArrayList<>();

    @LocalServerPort
    private int port;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private TransactionTemplate transactions;
    @Autowired
    private PushOutbox outbox;

    @AfterEach
    void clean() {
        testUsers.forEach(user -> jdbc.update("DELETE FROM users WHERE id = ?", user));
        http.close();
    }

    @Test
    void registrationIsPrivateIdempotentAndUnlinkedByLogout() throws Exception {
        var owner = account();
        var other = account();
        String tokenValue = UUID.randomUUID().toString();
        String token = "ExpoPushToken[" + tokenValue + "]";
        String legacyToken = "ExponentPushToken[" + tokenValue + "]";

        assertThat(register(null, token).statusCode()).isEqualTo(401);
        var bad = register(owner.accessToken(), "token-invalido");
        assertThat(bad.statusCode()).isEqualTo(400);
        assertThat(bad.body()).doesNotContain("token-invalido");

        var registration = register(owner.accessToken(), token);
        assertThat(registration.statusCode()).isEqualTo(200);
        assertThat(registration.body()).doesNotContain(tokenValue);
        UUID deviceId = deviceId(registration);
        assertThat(deviceId(register(owner.accessToken(), legacyToken))).isEqualTo(deviceId);
        assertThat(register(other.accessToken(), token).statusCode()).isEqualTo(409);
        assertThat(request("DELETE", "/devices/" + deviceId, other.accessToken(), null).statusCode()).isEqualTo(204);
        assertThat(active(deviceId)).isTrue();

        var logout = request("POST", "/auth/logout", null, Map.of("refreshToken", owner.refreshToken()));
        assertThat(logout.statusCode()).isEqualTo(204);
        assertThat(active(deviceId)).isFalse();
        assertThat(register(owner.accessToken(), token).statusCode()).isEqualTo(401);

        UUID newId = deviceId(register(other.accessToken(), token));
        assertThat(newId).isNotEqualTo(deviceId);
        assertThat(request("DELETE", "/devices/" + newId, other.accessToken(), null).statusCode()).isEqualTo(204);
        assertThat(request("DELETE", "/devices/" + newId, other.accessToken(), null).statusCode()).isEqualTo(204);
        assertThat(active(newId)).isFalse();
    }

    @Test
    void notificationQueuesAtomicallyAndExpoReceiptCanInvalidateTheToken() throws Exception {
        var owner = account();
        UUID deviceId = deviceId(register(owner.accessToken(), "ExpoPushToken[" + UUID.randomUUID() + "]"));
        UUID alert = jdbc.queryForObject("""
                INSERT INTO alerts (user_id, product_id, target_price_cents, status, armed, created_at, updated_at)
                VALUES (?, ?, 200000, 'active', true, now(), now()) RETURNING id
                """, UUID.class, owner.id(), PRODUCT);

        var rolledBack = transactions.execute(transaction -> {
            UUID id = UUID.randomUUID();
            insertNotification(id, owner.id(), alert);
            assertThat(state(id)).isEqualTo("pending");
            transaction.setRollbackOnly();
            return id;
        });
        assertThat(jobCount(rolledBack)).isZero();

        UUID notification = UUID.randomUUID();
        assertThat(insertNotification(notification, owner.id(), alert)).isEqualTo(1);
        assertThat(insertNotification(UUID.randomUUID(), owner.id(), alert)).isZero();
        assertThat(jobCount(notification)).isEqualTo(1);
        var abandoned = outbox.claim(Clock.systemUTC().instant()).orElseThrow();
        assertThat(outbox.claim(Clock.systemUTC().instant())).isEmpty();
        release(notification);

        var expo = mock(ExpoPushGateway.class);
        when(expo.send(any())).thenReturn(Result.of(Status.RETRY), new Result(Status.ACCEPTED, "ticket-ficticio"));
        when(expo.receipt("ticket-ficticio")).thenReturn(Result.of(Status.UNREGISTERED));
        var dispatcher = new PushDispatcher(outbox, expo, Clock.systemUTC());
        dispatcher.dispatch();
        assertThat(state(notification)).isEqualTo("pending");
        assertThat(attempts(notification)).isEqualTo(2);
        outbox.finish(abandoned, PushOutbox.State.failed, Clock.systemUTC().instant(), null);
        assertThat(state(notification)).isEqualTo("pending");

        release(notification);
        dispatcher.dispatch();
        assertThat(state(notification)).isEqualTo("accepted");
        assertThat(attempts(notification)).isEqualTo(3);
        var payload = ArgumentCaptor.forClass(PushOutbox.Target.class);
        verify(expo, org.mockito.Mockito.times(2)).send(payload.capture());
        assertThat(payload.getAllValues()).allSatisfy(target -> {
            assertThat(target.notificationId()).isEqualTo(notification);
            assertThat(target.productId()).isEqualTo(PRODUCT);
        });

        release(notification);
        dispatcher.dispatch();
        assertThat(state(notification)).isEqualTo("failed");
        assertThat(active(deviceId)).isFalse();
        assertThat(jobCount(notification)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE id = ?", Integer.class, notification))
                .isEqualTo(1);
    }

    private Account account() throws Exception {
        String email = "push-" + UUID.randomUUID() + "@example.com";
        var created = request("POST", "/auth/register", null,
                Map.of("name", "Pessoa Push", "email", email, "password", PASSWORD));
        assertThat(created.statusCode()).isEqualTo(201);
        UUID id = UUID.fromString(data(created).path("id").asString());
        testUsers.add(id);

        var loggedIn = request("POST", "/auth/login", null, Map.of("email", email, "password", PASSWORD));
        assertThat(loggedIn.statusCode()).isEqualTo(200);
        var session = data(loggedIn);
        return new Account(id, session.path("accessToken").asString(), session.path("refreshToken").asString());
    }

    private HttpResponse<String> register(String accessToken, String expoToken) throws Exception {
        return request("POST", "/devices", accessToken, Map.of("expoPushToken", expoToken, "platform", "android"));
    }

    private HttpResponse<String> request(String method, String path, String accessToken, Map<String, ?> body)
            throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path));
        if (accessToken != null) {
            builder.header("Authorization", "Bearer " + accessToken);
        }
        if (body != null) {
            builder.header("Content-Type", "application/json");
        }
        var publisher = body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body));
        return http.send(builder.method(method, publisher).build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode data(HttpResponse<String> response) {
        return json.readTree(response.body()).path("data");
    }

    private UUID deviceId(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(200);
        return UUID.fromString(data(response).path("id").asString());
    }

    private boolean active(UUID device) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT expo_token IS NOT NULL FROM push_devices WHERE id = ?",
                Boolean.class, device));
    }

    private int insertNotification(UUID notification, UUID user, UUID alert) {
        return jdbc.update("""
                INSERT INTO notifications (id, user_id, type, alert_id, product_id, offer_id, trigger_snapshot_id,
                    price_cents, target_price_cents, currency, observed_at, created_at)
                SELECT ?, ?, 'price_target_reached', ?, p.product_id, p.offer_id, p.id,
                    p.price_cents, 200000, 'BRL', p.observed_at, now()
                  FROM price_snapshots p WHERE p.id = ?
                ON CONFLICT (alert_id, trigger_snapshot_id) DO NOTHING
                """, notification, user, alert, SNAPSHOT);
    }

    private String state(UUID notification) {
        return jdbc.queryForObject("SELECT state FROM push_outbox WHERE notification_id = ?", String.class, notification);
    }

    private int attempts(UUID notification) {
        return jdbc.queryForObject("SELECT send_attempts FROM push_outbox WHERE notification_id = ?", Integer.class,
                notification);
    }

    private int jobCount(UUID notification) {
        return jdbc.queryForObject("SELECT count(*) FROM push_outbox WHERE notification_id = ?", Integer.class,
                notification);
    }

    private void release(UUID notification) {
        jdbc.update("UPDATE push_outbox SET available_at = now() WHERE notification_id = ?", notification);
    }

    private record Account(UUID id, String accessToken, String refreshToken) {}
}
