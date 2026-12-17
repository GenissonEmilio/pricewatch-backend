package com.pricewatch.api.auth;

import com.pricewatch.api.shared.validation.StrictInputs;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.core.env.Environment;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Component;

@Component
class AccessTokens {
    static final Duration LIFETIME = Duration.ofMinutes(15);
    private static final String ISSUER = "pricewatch";
    private static final String AUDIENCE = "pricewatch-api";
    private static final MacAlgorithm ALGORITHM = MacAlgorithm.HS256;
    private static final OAuth2TokenValidatorResult INVALID = OAuth2TokenValidatorResult.failure(
            new OAuth2Error("invalid_token"));

    private final Clock clock;
    private final JwtEncoder encoder;
    private final JwtDecoder decoder;

    AccessTokens(Environment environment, Clock clock) {
        this.clock = clock;
        SecretKey key = signingKey(environment);
        encoder = NimbusJwtEncoder.withSecretKey(key).algorithm(ALGORITHM).build();
        var verifier = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(ALGORITHM).build();
        verifier.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                new JwtIssuerValidator(ISSUER), this::validate));
        decoder = verifier;
    }

    String issue(AuthUser user, UUID sessionId, Instant now) {
        Instant issuedAt = now.truncatedTo(ChronoUnit.SECONDS);
        var claims = JwtClaimsSet.builder().issuer(ISSUER).audience(List.of(AUDIENCE))
                .subject(user.id().toString()).id(UUID.randomUUID().toString())
                .claim("sid", sessionId.toString()).claim("role", user.role())
                .issuedAt(issuedAt).expiresAt(issuedAt.plus(LIFETIME)).build();
        return encoder.encode(JwtEncoderParameters.from(claims)).getTokenValue();
    }

    JwtDecoder decoder() {
        return decoder;
    }

    private OAuth2TokenValidatorResult validate(Jwt jwt) {
        try {
            StrictInputs.uuid(jwt.getSubject());
            StrictInputs.uuid(jwt.getClaimAsString("sid"));
            String role = jwt.getClaimAsString("role");
            Instant now = clock.instant();
            Instant issuedAt = jwt.getIssuedAt();
            Instant expiresAt = jwt.getExpiresAt();
            Instant notBefore = jwt.getNotBefore();
            if (jwt.getAudience().equals(List.of(AUDIENCE)) && ("consumer".equals(role) || "admin".equals(role))
                    && issuedAt != null && !issuedAt.isAfter(now)
                    && expiresAt != null && expiresAt.isAfter(now)
                    && !expiresAt.isAfter(issuedAt.plus(LIFETIME))
                    && (notBefore == null || !notBefore.isAfter(now))) {
                return OAuth2TokenValidatorResult.success();
            }
        } catch (RuntimeException ignored) {
            // Invalid claim types can carry submitted values. Return a generic validation error.
        }
        return INVALID;
    }

    private static SecretKey signingKey(Environment environment) {
        try {
            String encoded = environment.getProperty("JWT_SIGNING_KEY", "");
            if (encoded.length() >= 44 && encoded.length() <= 88) {
                byte[] bytes = Base64.getDecoder().decode(encoded);
                try {
                    if (bytes.length >= 32 && bytes.length <= 64
                            && Base64.getEncoder().encodeToString(bytes).equals(encoded)) {
                        return new SecretKeySpec(bytes, "HmacSHA256");
                    }
                } finally {
                    Arrays.fill(bytes, (byte) 0);
                }
            }
        } catch (IllegalArgumentException | IllegalStateException ignored) {
            // Discard decoder and placeholder errors because they may include the key.
        }
        throw new IllegalStateException("Configuração inválida: JWT_SIGNING_KEY exige 32 a 64 bytes aleatórios"
                + " em Base64. Consulte .env.example.");
    }
}
