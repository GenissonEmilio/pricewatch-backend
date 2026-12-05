package com.pricewatch.api.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "APP_ENV=test", "DATABASE_URL=jdbc:postgresql://localhost:5432/pricewatch_test",
        "server.address=127.0.0.1", "spring.config.import=", "spring.web.error.path=/falha"
})
@Import(ValidationHttpTest.Fixtures.class)
class CustomErrorPathHttpTest {
    @LocalServerPort int port;

    private HttpResponse<String> send(String path, String method) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path))
                .timeout(Duration.ofSeconds(5)).header("Accept", "text/html")
                .method(method, HttpRequest.BodyPublishers.noBody()).build();
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    @Test
    void customBootErrorPathPreservesStatusEnvelopeAndSanitization() throws Exception {
        for (String path : new String[]{"/__validation/dispatch/500", "/falha?message=fake-token&trace=true"}) {
            var response = send(path, "GET");
            assertThat(response.statusCode()).isEqualTo(500);
            assertThat(response.headers().firstValue("Content-Type")).get().asString().startsWith("application/json");
            assertThat(response.body()).isEqualTo("{\"error\":{\"code\":\"INTERNAL_ERROR\","
                    + "\"message\":\"Não foi possível concluir a operação.\"}}");
        }
        var notFound = send("/__validation/dispatch/404", "GET");
        assertThat(notFound.statusCode()).isEqualTo(404);
        assertThat(notFound.body()).contains("\"code\":\"NOT_FOUND\"");
        var head = send("/__validation/dispatch/500", "HEAD");
        assertThat(head.statusCode()).isEqualTo(500);
        assertThat(head.body()).isEmpty();
    }
}
