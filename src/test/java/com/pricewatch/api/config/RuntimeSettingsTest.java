package com.pricewatch.api.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.mock.env.MockEnvironment;

class RuntimeSettingsTest {
    private MockEnvironment valid() {
        return new MockEnvironment().withProperty("APP_ENV", "development")
                .withProperty("DATABASE_URL", "jdbc:postgresql://localhost:5432/pricewatch");
    }

    @Test
    void acceptsLocalConfigurationWithoutRequiringAnActiveDatabase() {
        assertThat(RuntimeSettings.from(valid()).corsOrigins()).isEmpty();
    }

    @Test
    void acceptsExplicitOriginsAndTestEphemeralPort() {
        var settings = RuntimeSettings.from(valid().withProperty("APP_ENV", "test")
                .withProperty("server.port", "0")
                .withProperty("CORS_ORIGINS", "http://localhost:8081, https://app.example"));
        assertThat(settings.corsOrigins()).containsExactly("http://localhost:8081", "https://app.example");
    }

    @Test
    void canonicalizesHostAndDefaultPortsAsBrowsersDo() {
        var settings = RuntimeSettings.from(valid().withProperty("CORS_ORIGINS",
                "https://APP.example:443,http://LOCALHOST:80,https://app.example"));
        assertThat(settings.corsOrigins()).containsExactly("https://app.example", "http://localhost");
    }

    @ParameterizedTest
    @MethodSource("invalidSettings")
    void rejectsInvalidConfigurationWithoutEchoingValues(String key, String value) {
        assertThatThrownBy(() -> RuntimeSettings.from(valid().withProperty(key, value)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(key.equals("server.port") ? "PORT" : key)
                .hasMessageContaining(".env.example")
                .hasNoCause();
    }

    static Stream<Arguments> invalidSettings() {
        return Stream.of(
                Arguments.of("APP_ENV", ""),
                Arguments.of("APP_ENV", "staging"),
                Arguments.of("DATABASE_URL", ""),
                Arguments.of("DATABASE_URL", "postgresql://localhost/pricewatch"),
                Arguments.of("DATABASE_URL", "jdbc:postgresql://localhost/"),
                Arguments.of("DATABASE_URL", "jdbc:postgresql://localhost:99999/pricewatch"),
                Arguments.of("server.port", "0"),
                Arguments.of("server.port", "-1"),
                Arguments.of("server.port", "65536"),
                Arguments.of("server.port", "3000x"),
                Arguments.of("CORS_ORIGINS", "*"),
                Arguments.of("CORS_ORIGINS", "https://app.example/path"),
                Arguments.of("CORS_ORIGINS", "https://user:password@app.example"),
                Arguments.of("CORS_ORIGINS", "https://app.example,"),
                Arguments.of("CORS_ORIGINS", "https://app.example?x=1"),
                Arguments.of("CORS_ORIGINS", "https://app.example:99999"));
    }

    @Test
    void discardsParserErrorsContainingSecrets() {
        assertThatThrownBy(() -> RuntimeSettings.from(valid()
                .withProperty("DATABASE_URL", "jdbc:postgresql://user:FAKE_SECRET@[bad/pricewatch")))
                .hasMessageNotContaining("FAKE_SECRET")
                .hasNoCause();
    }

    @ParameterizedTest
    @MethodSource("unresolvableSettings")
    void discardsPlaceholderResolutionErrors(String key, String value) {
        assertThatThrownBy(() -> RuntimeSettings.from(valid().withProperty(key, value)))
                .hasMessageContaining(key)
                .hasMessageNotContaining("FAKE_SECRET")
                .hasNoCause();
    }

    static Stream<Arguments> unresolvableSettings() {
        return Stream.of("APP_ENV", "DATABASE_URL", "server.port", "CORS_ORIGINS")
                .map(key -> Arguments.of(key, "FAKE_SECRET${PRICEWATCH_UNDEFINED_FOR_TEST}"));
    }
}
