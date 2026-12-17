package com.pricewatch.api.auth;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public final class RefreshTokens {
    private static final int RANDOM_BYTES = 32;
    static final String TOKEN_PATTERN = "[A-Za-z0-9_-]{32,512}";
    private static final Pattern FORMAT = Pattern.compile(TOKEN_PATTERN);
    private static final Base64.Encoder BASE64_URL = Base64.getUrlEncoder().withoutPadding();
    private final SecureRandom random = new SecureRandom();

    public IssuedToken issue() {
        var entropy = new byte[RANDOM_BYTES];
        random.nextBytes(entropy);
        try {
            String token = BASE64_URL.encodeToString(entropy);
            return new IssuedToken(token, digest(token));
        } finally {
            Arrays.fill(entropy, (byte) 0);
        }
    }

    /** Returns the database lookup key for a syntactically valid token. */
    public String digest(String token) {
        if (token == null || !FORMAT.matcher(token).matches()) {
            throw new IllegalArgumentException("Token de renovação inválido.");
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("Digest de sessão indisponível.", exception);
        }
    }

    public record IssuedToken(String token, @JsonIgnore String digest) {
        @Override
        public String toString() {
            return "RefreshTokens.IssuedToken[redacted]";
        }
    }
}
