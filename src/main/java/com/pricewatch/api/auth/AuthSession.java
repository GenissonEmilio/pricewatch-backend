package com.pricewatch.api.auth;

import java.time.Instant;

record AuthSession(AuthUser user, String accessToken, String refreshToken, String tokenType,
                   long expiresIn, Instant refreshExpiresAt) {
    @Override
    public String toString() {
        return "AuthSession[redacted]";
    }
}
