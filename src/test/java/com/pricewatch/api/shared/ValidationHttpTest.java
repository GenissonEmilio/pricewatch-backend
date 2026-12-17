package com.pricewatch.api.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.pricewatch.api.shared.dto.PageRequest;
import com.pricewatch.api.shared.http.DataEnvelope;
import com.pricewatch.api.shared.http.DomainConflictException;
import com.pricewatch.api.shared.validation.PriceCents;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import java.util.Optional;
import java.util.Map;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpHeaders;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "APP_ENV=test", "DATABASE_URL=jdbc:postgresql://localhost:5432/pricewatch_test",
        "server.address=127.0.0.1", "spring.config.import="
})
@Import(ValidationHttpTest.Fixtures.class)
class ValidationHttpTest {
    private static final String ID = "a0000000-0000-4000-8000-000000000001";
    private static final String VALID = "{\"productId\":\"" + ID
            + "\",\"priceCents\":1,\"enabled\":true,\"name\":\"Produto\"}";
    private static final String SECRET = "SQL SELECT password=fake-password token=fake-token";

    @LocalServerPort int port;
    @Autowired JsonMapper mapper;

    private HttpResponse<String> send(String path, String method, String body, String contentType,
            String accept) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path))
                .timeout(Duration.ofSeconds(5)).header("Accept", accept);
        if (contentType != null) request.header("Content-Type", contentType);
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body));
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private HttpResponse<String> get(String path) throws Exception {
        return send(path, "GET", null, null, "application/json");
    }

    private HttpResponse<String> post(String body) throws Exception {
        return send("/__validation/input", "POST", body, "application/json", "application/json");
    }

    private void error(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type")).get().asString().startsWith("application/json");
        var json = mapper.readTree(response.body());
        assertThat(json.size()).isEqualTo(1);
        var error = json.get("error");
        assertThat(error.get("code").stringValue()).isEqualTo(code);
        assertThat(error.get("message").stringValue()).isNotBlank();
        assertThat(error.size()).isBetween(2, 3);
        if (error.has("fields")) {
            assertThat(error.get("fields").isArray()).isTrue();
            assertThat(error.get("fields").size()).isPositive();
            error.get("fields").forEach(field -> {
                assertThat(field.size()).isEqualTo(2);
                assertThat(field.get("field").stringValue()).isNotBlank();
                assertThat(field.get("message").stringValue()).isNotBlank();
            });
        }
        assertThat(response.body()).doesNotContain("SQL", "SELECT", "fake-password", "fake-token",
                "stackTrace", "exception", "java.lang", "timestamp");
    }

    @Test
    void acceptsBoundariesAndMapsTypedDtoExplicitly() throws Exception {
        for (String price : new String[]{"1", "2147483647"}) {
            var response = post(VALID.replace("\"priceCents\":1", "\"priceCents\":" + price));
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(mapper.readTree(response.body()).get("data").get("priceCents").intValue())
                    .isEqualTo(Integer.parseInt(price));
        }
        assertThat(get("/__validation/id/" + ID).body()).isEqualTo("{\"data\":\"" + ID + "\"}");
        assertThat(get("/__validation/page").body()).isEqualTo("{\"data\":{\"page\":1,\"pageSize\":20}}");
        assertThat(get("/__validation/page?page=2147483647&pageSize=50").statusCode()).isEqualTo(200);
        assertThat(get("/__validation/query?id=" + ID + "&enabled=false&limit=50").statusCode()).isEqualTo(200);
    }

    static Stream<String> invalidJson() {
        return Stream.of(
                "", "null", "[]", "{", VALID + " {}", VALID.replace("}", ",\"priceCents\":2}"),
                VALID.replace("}", ",\"unknown\":\"fake-token\"}"),
                VALID.replace("}", ",\"nested\":{\"unknown\":true}}"),
                VALID.replace(ID, "1-1-1-1-1"), VALID.replace(ID, "oAAAAAAAAACAAAAAAAAAAQ=="),
                VALID.replace("\"" + ID + "\"", "123"),
                VALID.replace("\"" + ID + "\"", "null"),
                VALID.replace("\"priceCents\":1", "\"priceCents\":0"),
                VALID.replace("\"priceCents\":1", "\"priceCents\":-1"),
                VALID.replace("\"priceCents\":1", "\"priceCents\":2147483648"),
                VALID.replace("\"priceCents\":1", "\"priceCents\":1.5"),
                VALID.replace("\"priceCents\":1", "\"priceCents\":1.0"),
                VALID.replace("\"priceCents\":1", "\"priceCents\":1e1"),
                VALID.replace("\"priceCents\":1", "\"priceCents\":\"1\""),
                VALID.replace("\"priceCents\":1", "\"priceCents\":null"),
                VALID.replace("\"priceCents\":1,", ""),
                VALID.replace("\"enabled\":true", "\"enabled\":\"true\""),
                VALID.replace("\"enabled\":true", "\"enabled\":\"yes\""),
                VALID.replace("\"enabled\":true", "\"enabled\":1"),
                VALID.replace("\"enabled\":true", "\"enabled\":null"),
                VALID.replace("\"Produto\"", "42"), VALID.replace("\"Produto\"", "\"\""),
                VALID.replace("\"Produto\"", "\"fake-password-fake-token\""));
    }

    @ParameterizedTest
    @MethodSource("invalidJson")
    void rejectsMalformedUnknownOrCoercedBodyUsingSafeEnvelope(String body) throws Exception {
        error(post(body), 400, "VALIDATION_ERROR");
    }

    @ParameterizedTest
    @ValueSource(strings = {"yes", "on", "1", "0", "TRUE", "False", "", "null", "%20true%20"})
    void rejectsNonBooleanQueryText(String value) throws Exception {
        error(get("/__validation/query?id=" + ID + "&limit=1&enabled=" + value), 400, "VALIDATION_ERROR");
    }

    @ParameterizedTest
    @ValueSource(strings = {"page=0", "page=-1", "page=2147483648", "page=1.0", "page=1e1",
            "page=", "page=%20", "pageSize=0", "pageSize=51", "pageSize=1.5", "pageSize=true"})
    void validatesQueryDtoAndDoesNotSilentlyDefaultInvalidInputs(String query) throws Exception {
        error(get("/__validation/page?" + query), 400, "VALIDATION_ERROR");
    }

    @Test
    void validatesPathUuidMissingParameterAndMethodConstraints() throws Exception {
        error(get("/__validation/id/1-1-1-1-1"), 400, "VALIDATION_ERROR");
        error(get("/__validation/query?id=bad&enabled=true&limit=1"), 400, "VALIDATION_ERROR");
        error(get("/__validation/query?id=" + ID + "&enabled=true&limit=0"), 400, "VALIDATION_ERROR");
        error(get("/__validation/query?id=" + ID + "&enabled=true&limit=51"), 400, "VALIDATION_ERROR");
        error(get("/__validation/query?id=" + ID + "&enabled=true&limit=1.5"), 400, "VALIDATION_ERROR");
        error(get("/__validation/query?id=" + ID + "&limit=1"), 400, "VALIDATION_ERROR");
        var invalid = post(VALID.replace("\"priceCents\":1", "\"priceCents\":0"));
        error(invalid, 400, "VALIDATION_ERROR");
        assertThat(mapper.readTree(invalid.body()).get("error").get("fields").get(0)
                .get("field").stringValue()).isEqualTo("priceCents");
    }

    @Test
    void keepsHttpStatusesHeadersAndEnvelopeForMvcFailures() throws Exception {
        error(get("/missing"), 404, "NOT_FOUND");
        error(get("/notifications"), 401, "UNAUTHORIZED");
        var method = send("/health", "POST", null, null, "application/json");
        error(method, 405, "METHOD_NOT_ALLOWED");
        assertThat(method.headers().firstValue("Allow")).get().asString().contains("GET");
        error(send("/__validation/input", "POST", VALID, "text/plain", "application/json"),
                415, "UNSUPPORTED_MEDIA_TYPE");
        error(send("/__validation/input", "POST", VALID, "application/json", "text/plain"),
                406, "NOT_ACCEPTABLE");
    }

    @Test
    void preservesKnownDomainConflictCodesAndSanitizesUnexpectedFailures() throws Exception {
        for (var kind : DomainConflictException.Kind.values()) {
            error(get("/__validation/conflict/" + kind), 409, kind.name());
        }
        error(get("/__validation/internal"), 500, "INTERNAL_ERROR");
        error(get("/__validation/status"), 403, "FORBIDDEN");
    }

    @Test
    void servletErrorFallbackUsesJsonEvenWhenHtmlIsRequestedAndHeadsHaveNoBody() throws Exception {
        error(send("/__validation/dispatch/404", "GET", null, null, "text/html"), 404, "NOT_FOUND");
        error(get("/__validation/dispatch/500"), 500, "INTERNAL_ERROR");
        error(get("/error?message=fake-token&trace=true"), 500, "INTERNAL_ERROR");
        for (String path : new String[]{"/missing", "/__validation/internal", "/__validation/dispatch/404"}) {
            var response = send(path, "HEAD", null, null, "application/json");
            assertThat(response.statusCode()).isIn(404, 500);
            assertThat(response.body()).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"offerId=1-1-1-1-1", "offerId=%20a0000000-0000-4000-8000-000000000001%20",
            "offerId=", "unreadOnly=yes", "unreadOnly=1", "unreadOnly=", "limit=1.5",
            "limit=2147483648", "limit=", "total=1e1", "total=9223372036854775808", "total="})
    void optionalScalarsUseTheSameStrictConversions(String query) throws Exception {
        error(get("/__validation/optional?" + query), 400, "VALIDATION_ERROR");
    }

    @ParameterizedTest
    @ValueSource(strings = {"offerId=" + ID + "&offerId=1-1-1-1-1",
            "offerId=" + ID + "&offerId=" + ID, "unreadOnly=true&unreadOnly=yes",
            "unreadOnly=true&unreadOnly=false", "limit=50&limit=1.5", "limit=50&limit=20",
            "total=100&total=1e1", "total=100&total=200"})
    void repeatedOptionalScalarsNeverDiscardSubsequentValues(String query) throws Exception {
        error(get("/__validation/optional?" + query), 400, "VALIDATION_ERROR");
    }

    @Test
    void wrappedHttpExceptionRetainsStatusAndHeadersWithoutItsReason() throws Exception {
        var notFound = get("/__validation/wrapped-http/404");
        error(notFound, 404, "NOT_FOUND");
        assertThat(notFound.headers().firstValue("Retry-After")).contains("7");
        var conflict = get("/__validation/wrapped-http/409");
        error(conflict, 409, "CONFLICT");
        assertThat(conflict.headers().firstValue("Retry-After")).contains("7");
        var head = send("/__validation/wrapped-http/404", "HEAD", null, null, "application/json");
        assertThat(head.statusCode()).isEqualTo(404);
        assertThat(head.headers().firstValue("Retry-After")).contains("7");
        assertThat(head.body()).isEmpty();
    }

    @Test
    void optionalParametersDistinguishMissingFromInvalidAndAcceptValidValues() throws Exception {
        assertThat(get("/__validation/optional").body()).isEqualTo("{\"data\":\"missing|missing|missing|missing\"}");
        var response = get("/__validation/optional?offerId=" + ID + "&unreadOnly=false&limit=50&total=9223372036854775807");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains(ID + "|false|50|9223372036854775807");
    }

    @Test
    void queryDtoDefaultsOnlyAbsentValuesWhileRequestParamDefaultValueAlsoReplacesEmpty() throws Exception {
        assertThat(get("/__validation/page").body()).contains("\"pageSize\":20");
        error(get("/__validation/page?pageSize="), 400, "VALIDATION_ERROR");
        // Framework limitation: defaultValue replaces empty before either the converter or editor runs.
        assertThat(get("/__validation/framework-default").body()).isEqualTo("{\"data\":20}");
        assertThat(get("/__validation/framework-default?limit=").body()).isEqualTo("{\"data\":20}");
        error(get("/__validation/framework-default?limit=%20"), 400, "VALIDATION_ERROR");
    }

    @ParameterizedTest
    @ValueSource(strings = {"FAKE_SECRET", "fake-token].password", "fake-password].x[fake-token", "]FAKE_SECRET."})
    void redactsEntireDynamicMapKeysIncludingClosingBracketsAndDots(String key) throws Exception {
        var body = mapper.writeValueAsString(Map.of("attributes", Map.of(key, ""), "entries", List.of()));
        var response = send("/__validation/dynamic", "POST", body, "application/json", "application/json");
        error(response, 400, "VALIDATION_ERROR");
        assertThat(response.body()).doesNotContain(key, "FAKE_SECRET");
        assertThat(mapper.readTree(response.body()).get("error").get("fields").get(0)
                .get("field").stringValue()).isEqualTo("attributes");
    }

    @Test
    void reportsOnlyDeclaredRootForNestedLists() throws Exception {
        var response = send("/__validation/dynamic", "POST",
                "{\"attributes\":{},\"entries\":[{\"label\":\"\"}]}", "application/json", "application/json");
        error(response, 400, "VALIDATION_ERROR");
        assertThat(mapper.readTree(response.body()).get("error").get("fields").get(0)
                .get("field").stringValue()).isEqualTo("entries");
    }

    @Test
    void preservesResponseStatusAnnotationsAndAliasesWithoutExposingReasonOrExceptionMessage() throws Exception {
        for (String path : new String[]{"status404", "annotated-value", "annotated-code", "annotated-cause"}) {
            error(get("/__validation/" + path), 404, "NOT_FOUND");
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Fixtures {
        @Bean ProbeController probeController() { return new ProbeController(); }
    }

    record Nested(@NotBlank String label) {}
    record DynamicInput(@NotNull Map<String, @NotBlank String> attributes,
            @NotNull List<@Valid Nested> entries) {}

    @ResponseStatus(value = HttpStatus.NOT_FOUND, reason = SECRET)
    static class MissingByValueException extends RuntimeException {
        MissingByValueException() { super(SECRET); }
    }

    @ResponseStatus(code = HttpStatus.NOT_FOUND, reason = SECRET)
    static class MissingByCodeException extends RuntimeException {
        MissingByCodeException() { super(SECRET); }
    }
    record ProbeInput(@NotNull UUID productId, @NotNull @PriceCents Integer priceCents,
            @NotNull Boolean enabled, @NotBlank @Size(max = 12) String name, @Valid Nested nested) {}

    @TestComponent
    @RestController
    @RequestMapping("/__validation")
    static class ProbeController {
        @PostMapping(value = "/input", consumes = "application/json", produces = "application/json")
        DataEnvelope<ProbeInput> input(@Valid @RequestBody ProbeInput input) {
            return new DataEnvelope<>(input);
        }

        @GetMapping("/id/{id}")
        DataEnvelope<UUID> id(@PathVariable UUID id) { return new DataEnvelope<>(id); }

        @GetMapping("/page")
        DataEnvelope<PageRequest> page(@Valid @ModelAttribute PageRequest page) { return new DataEnvelope<>(page); }

        @GetMapping("/query")
        DataEnvelope<Boolean> query(@RequestParam UUID id, @RequestParam boolean enabled,
                @RequestParam @Min(1) @Max(50) int limit) { return new DataEnvelope<>(enabled); }

        @GetMapping("/optional")
        DataEnvelope<String> optional(@RequestParam Optional<UUID> offerId,
                @RequestParam Optional<Boolean> unreadOnly, @RequestParam Optional<Integer> limit,
                @RequestParam Optional<Long> total) {
            return new DataEnvelope<>(offerId.map(Object::toString).orElse("missing") + "|"
                    + unreadOnly.map(Object::toString).orElse("missing") + "|"
                    + limit.map(Object::toString).orElse("missing") + "|"
                    + total.map(Object::toString).orElse("missing"));
        }

        @GetMapping("/framework-default")
        DataEnvelope<Integer> frameworkDefault(@RequestParam(defaultValue = "20") int limit) {
            return new DataEnvelope<>(limit);
        }

        @PostMapping(value = "/dynamic", consumes = "application/json")
        DataEnvelope<String> dynamic(@Valid @RequestBody DynamicInput input) {
            return new DataEnvelope<>("ok");
        }

        @GetMapping("/wrapped-http/{status}")
        void wrappedHttp(@PathVariable int status) {
            var http = new ResponseStatusException(HttpStatus.valueOf(status), SECRET) {
                @Override
                public HttpHeaders getHeaders() {
                    var headers = new HttpHeaders();
                    headers.set(HttpHeaders.RETRY_AFTER, "7");
                    return headers;
                }
            };
            throw new IllegalStateException(SECRET, http);
        }

        @GetMapping("/status404")
        void status404() { throw new ResponseStatusException(HttpStatus.NOT_FOUND, SECRET); }

        @GetMapping("/annotated-value")
        void annotatedValue() { throw new MissingByValueException(); }

        @GetMapping("/annotated-code")
        void annotatedCode() { throw new MissingByCodeException(); }

        @GetMapping("/annotated-cause")
        void annotatedCause() { throw new IllegalStateException(SECRET, new MissingByValueException()); }

        @GetMapping("/conflict/{kind}")
        void conflict(@PathVariable DomainConflictException.Kind kind) {
            throw new DomainConflictException(kind, new IllegalStateException(SECRET));
        }

        @GetMapping("/internal")
        void internal() { throw new IllegalStateException(SECRET); }

        @GetMapping("/status")
        void status() { throw new ResponseStatusException(HttpStatus.FORBIDDEN, SECRET); }

        @GetMapping("/dispatch/{status}")
        void dispatch(@PathVariable int status, HttpServletResponse response) throws Exception {
            response.sendError(status, SECRET);
        }
    }
}
