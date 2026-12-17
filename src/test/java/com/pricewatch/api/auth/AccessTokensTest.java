package com.pricewatch.api.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pricewatch.api.persistence.TestDatabaseInitializer;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.oauth2.jwt.JwtException;

class AccessTokensTest {
    private static final Instant NOW = Instant.parse("2026-09-01T12:00:00Z");

    @Test
    void requiresAnExplicitSigningKey() {
        assertThatThrownBy(() -> new AccessTokens(new MockEnvironment(), clock(NOW)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("JWT_SIGNING_KEY").hasNoCause();
    }

    @ParameterizedTest
    @ValueSource(strings = {"FAKE_SECRET", "FAKE_SECRET${PRICEWATCH_UNDEFINED_FOR_TEST}"})
    void reportsMalformedKeysWithoutExposingTheSetting(String key) {
        assertThatThrownBy(() -> new AccessTokens(environment(key), clock(NOW)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("JWT_SIGNING_KEY")
                .hasMessageNotContaining("FAKE_SECRET").hasNoCause();
    }

    @Test
    void tokenRequiresTheSigningKeyAndExpiresAtTheExpectedInstant() {
        var key = environment(TestDatabaseInitializer.JWT_TEST_KEY);
        var tokens = new AccessTokens(key, clock(NOW));
        var user = new AuthUser(UUID.randomUUID(), "Conta", "conta@example.com", "admin");
        UUID sessionId = UUID.randomUUID();
        String value = tokens.issue(user, sessionId, NOW);
        var jwt = tokens.decoder().decode(value);
        assertThat(jwt.getHeaders().get("alg")).isEqualTo("HS256");
        assertThat(jwt.getSubject()).isEqualTo(user.id().toString());
        assertThat(jwt.getClaimAsString("sid")).isEqualTo(sessionId.toString());
        assertThat(jwt.getClaimAsString("role")).isEqualTo("admin");
        assertThat(jwt.getExpiresAt()).isEqualTo(NOW.plusSeconds(900));

        var otherBytes = Base64.getDecoder().decode(TestDatabaseInitializer.JWT_TEST_KEY);
        otherBytes[0] ^= 1;
        var otherKey = environment(Base64.getEncoder().encodeToString(otherBytes));
        assertThatThrownBy(() -> new AccessTokens(otherKey, clock(NOW)).decoder().decode(value))
                .isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> new AccessTokens(key, clock(NOW.plusSeconds(900))).decoder().decode(value))
                .isInstanceOf(JwtException.class);
    }

    private static MockEnvironment environment(String key) {
        return new MockEnvironment().withProperty("JWT_SIGNING_KEY", key);
    }

    private static Clock clock(Instant now) {
        return Clock.fixed(now, ZoneOffset.UTC);
    }
}
