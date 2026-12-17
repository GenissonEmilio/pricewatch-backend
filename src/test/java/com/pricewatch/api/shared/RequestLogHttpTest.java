package com.pricewatch.api.shared;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.pricewatch.api.shared.http.RequestLogFilter;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "APP_ENV=test", "DATABASE_URL=jdbc:postgresql://localhost:5432/pricewatch_test",
        "server.address=127.0.0.1", "spring.config.import=", "CORS_ORIGINS=https://app.example"
})
@Import({RequestLogHttpTest.Probe.class, ValidationHttpTest.Fixtures.class})
class RequestLogHttpTest {
    @LocalServerPort
    private int port;

    @Test
    void logsRouteTemplateAndGeneratedIdWithoutClientInput() throws Exception {
        var log = new RecordedEvents(2);
        Logger logger = (Logger) LoggerFactory.getLogger(RequestLogFilter.class);
        log.start();
        logger.addAppender(log);
        try (var client = HttpClient.newHttpClient()) {
            var request = request("/__request-log/private-path?token=private-query")
                    .header("X-Request-Id", "private-client-id")
                    .header("Authorization", "Bearer private-header")
                    .header("Origin", "https://app.example")
                    .header("Content-Type", "text/plain")
                    .POST(HttpRequest.BodyPublishers.ofString("private-body")).build();
            var success = client.send(request, HttpResponse.BodyHandlers.discarding());
            assertThat(success.statusCode()).isEqualTo(204);
            assertThat(success.headers().firstValue("Access-Control-Expose-Headers"))
                    .hasValueSatisfying(value -> assertThat(value.split(",\\s*")).contains("X-Request-Id"));
            var failure = client.send(request("/__validation/dispatch/500").GET().build(),
                    HttpResponse.BodyHandlers.discarding());
            assertThat(failure.statusCode()).isEqualTo(500);
            assertThat(log.recorded.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(log.list).hasSize(2).allSatisfy(event -> {
                assertThat(event.getMessage()).isEqualTo("http_request_completed");
                assertThat(event.getThrowableProxy()).isNull();
                assertThat(event.getKeyValuePairs().toString())
                        .doesNotContain("private-", "SQL SELECT", "fake-password", "fake-token");
            });
            var successFields = fields(log.list.get(0));
            var failureFields = fields(log.list.get(1));
            assertThat(successFields).containsEntry("route", "/__request-log/{item}")
                    .containsEntry("http_method", "POST").containsEntry("http_status", 204);
            assertThat(failureFields).containsEntry("http_status", 500)
                    .containsEntry("http_method", "GET").containsEntry("route", "/__validation/dispatch/{status}");
            String requestId = success.headers().firstValue("X-Request-Id").orElseThrow();
            String failureId = failure.headers().firstValue("X-Request-Id").orElseThrow();
            assertThat(UUID.fromString(requestId).toString()).isEqualTo(requestId).isNotEqualTo(failureId);
            assertThat(successFields).containsEntry("request_id", requestId);
            assertThat(failureFields).containsEntry("request_id", failureId);
            assertThat((Long) successFields.get("duration_ms")).isNotNegative();
        } finally {
            logger.detachAppender(log);
            log.stop();
        }
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path))
                .timeout(Duration.ofSeconds(5));
    }

    private static Map<String, Object> fields(ILoggingEvent event) {
        return event.getKeyValuePairs().stream()
                .collect(Collectors.toMap(entry -> entry.key, entry -> entry.value));
    }

    private static final class RecordedEvents extends ListAppender<ILoggingEvent> {
        private final CountDownLatch recorded;

        private RecordedEvents(int count) {
            recorded = new CountDownLatch(count);
        }

        @Override
        protected void append(ILoggingEvent event) {
            super.append(event);
            recorded.countDown();
        }
    }

    @RestController
    static class Probe {
        @PostMapping("/__request-log/{item}")
        ResponseEntity<Void> record(@RequestBody String body) {
            return ResponseEntity.noContent().build();
        }
    }
}
