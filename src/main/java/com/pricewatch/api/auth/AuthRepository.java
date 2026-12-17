package com.pricewatch.api.auth;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class AuthRepository {
    private final JdbcClient jdbc;

    AuthRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<AuthUser> register(RegistrationCredentials.Prepared prepared, Instant now) {
        return jdbc.sql("""
                INSERT INTO users (name, email, password_hash, role, created_at, updated_at)
                VALUES (:name, :email, :passwordHash, :role, :now, :now)
                ON CONFLICT (email) DO NOTHING
                RETURNING id, name, email, role
                """)
                .param("name", prepared.name()).param("email", prepared.email())
                .param("passwordHash", prepared.passwordHash()).param("role", prepared.role())
                .param("now", timestamp(now)).query((rows, index) -> user(rows)).optional();
    }

    Optional<Credentials> credentials(String email) {
        return jdbc.sql("SELECT id, password_hash FROM users WHERE email = :email")
                .param("email", email)
                .query((rows, index) -> new Credentials(rows.getObject("id", UUID.class),
                        rows.getString("password_hash"))).optional();
    }

    Optional<AuthUser> user(UUID id) {
        return jdbc.sql("SELECT id, name, email, role FROM users WHERE id = :id").param("id", id)
                .query((rows, index) -> user(rows)).optional();
    }

    UUID createSession(UUID userId, Instant now, Instant expiresAt) {
        return jdbc.sql("""
                INSERT INTO auth_sessions (user_id, created_at, expires_at)
                VALUES (:userId, :now, :expiresAt)
                RETURNING id
                """)
                .param("userId", userId).param("now", timestamp(now)).param("expiresAt", timestamp(expiresAt))
                .query(UUID.class).single();
    }

    UUID insertToken(UUID sessionId, String digest, Instant now) {
        return jdbc.sql("""
                INSERT INTO refresh_tokens (session_id, token_digest, issued_at)
                VALUES (:sessionId, :digest, :now)
                RETURNING id
                """)
                .param("sessionId", sessionId).param("digest", digest).param("now", timestamp(now))
                .query(UUID.class).single();
    }

    Optional<SessionRow> lockSession(String digest) {
        return jdbc.sql("""
                SELECT s.id, s.user_id, s.expires_at, s.revoked_at
                FROM auth_sessions s
                JOIN refresh_tokens t ON t.session_id = s.id
                WHERE t.token_digest = :digest
                FOR UPDATE OF s
                """)
                .param("digest", digest)
                .query((rows, index) -> new SessionRow(rows.getObject("id", UUID.class),
                        rows.getObject("user_id", UUID.class), instant(rows, "expires_at"),
                        instant(rows, "revoked_at"))).optional();
    }

    Optional<TokenRow> token(UUID sessionId, String digest) {
        return jdbc.sql("""
                SELECT id, consumed_at FROM refresh_tokens
                WHERE session_id = :sessionId AND token_digest = :digest
                """)
                .param("sessionId", sessionId).param("digest", digest)
                .query((rows, index) -> new TokenRow(rows.getObject("id", UUID.class),
                        instant(rows, "consumed_at"))).optional();
    }

    void consume(UUID tokenId, Instant now) {
        jdbc.sql("UPDATE refresh_tokens SET consumed_at = :now WHERE id = :id")
                .param("id", tokenId).param("now", timestamp(now)).update();
    }

    void linkReplacement(UUID tokenId, UUID replacementId) {
        jdbc.sql("UPDATE refresh_tokens SET replaced_by_id = :replacementId WHERE id = :id")
                .param("id", tokenId).param("replacementId", replacementId).update();
    }

    void revoke(UUID sessionId, Instant now, String reason) {
        jdbc.sql("""
                UPDATE auth_sessions SET revoked_at = :now, revoke_reason = :reason
                WHERE id = :id AND revoked_at IS NULL
                """)
                .param("id", sessionId).param("now", timestamp(now)).param("reason", reason).update();
    }

    private static AuthUser user(ResultSet rows) throws SQLException {
        return new AuthUser(rows.getObject("id", UUID.class), rows.getString("name"),
                rows.getString("email"), rows.getString("role"));
    }

    private static Instant instant(ResultSet rows, String name) throws SQLException {
        var timestamp = rows.getObject(name, OffsetDateTime.class);
        return timestamp == null ? null : timestamp.toInstant();
    }

    private static OffsetDateTime timestamp(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    record Credentials(UUID id, String passwordHash) {
        @Override
        public String toString() {
            return "AuthRepository.Credentials[redacted]";
        }
    }

    record SessionRow(UUID id, UUID userId, Instant expiresAt, Instant revokedAt) {}

    record TokenRow(UUID id, Instant consumedAt) {}
}
